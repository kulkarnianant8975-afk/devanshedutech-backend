package com.devanshedutech.portal.service;

import com.devanshedutech.portal.model.Assessment;
import com.devanshedutech.portal.model.Dataset;
import com.devanshedutech.portal.model.Paper;
import com.devanshedutech.portal.model.Question;
import com.devanshedutech.portal.model.TestSeries;
import com.devanshedutech.portal.repo.AssessmentRepository;
import com.devanshedutech.portal.repo.QuestionRepository;
import com.devanshedutech.portal.repo.TestSeriesRepository;
import com.devanshedutech.portal.runner.Runner;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Turns a dataset into a project students can open, in one step.
 *
 * <p>Doing it by hand takes a question in the question bank (dataset, metric, two scores,
 * a starter notebook) and then a test that holds the question. An instructor should not need
 * to know any of that to hand out a dataset, so this writes all of it:
 * <ul>
 *   <li>no marks for the score of a plain guess (the most common answer, or the average),
 *       worked out here against the held-back answers;</li>
 *   <li>full marks for the score of a standard model with default settings, found by running
 *       that model once in the sandbox. If the sandbox cannot be reached nothing is made:
 *       the scores are never guessed.</li>
 * </ul>
 */
@Service
public class ProjectMaker {

    public static final String SERIES_TITLE = "Data science projects";

    private final Datasets datasets;
    private final DataScience dataScience;
    private final Runner runner;
    private final TestBuilder builder;
    private final TestSeriesRepository seriesRepo;
    private final QuestionRepository questions;
    private final AssessmentRepository tests;
    private final TransactionTemplate tx;

    public ProjectMaker(Datasets datasets, DataScience dataScience, Runner runner, TestBuilder builder,
                        TestSeriesRepository seriesRepo, QuestionRepository questions, AssessmentRepository tests,
                        PlatformTransactionManager txManager) {
        this.datasets = datasets;
        this.dataScience = dataScience;
        this.runner = runner;
        this.builder = builder;
        this.seriesRepo = seriesRepo;
        this.questions = questions;
        this.tests = tests;
        this.tx = new TransactionTemplate(txManager);
    }

    public record Input(String title, Double marks, Integer minutes, String batchId) {}

    public record Made(String testId, String title, String metric, double guessScore, double modelScore, double marks, int minutes) {}

    private static ResponseStatusException refuse(HttpStatus status, String message) {
        return new ResponseStatusException(status, message);
    }

    public static String metricFor(Dataset d) {
        return "regression".equals(d.getTask()) ? "r2" : "accuracy";
    }

    // ------------------------------------------------------------------ the two scores

    /** The score of always giving the most common answer (or the average), on the held-back rows. */
    double guessScore(Dataset d) {
        List<List<String>> rows = Csv.parse(d.getTrainCsv());
        int target = rows.get(0).indexOf(d.getTargetColumn());
        Object guess;
        if ("regression".equals(d.getTask())) {
            double sum = 0;
            int n = 0;
            for (List<String> r : rows.subList(1, rows.size())) {
                Double v = Csv.isMissing(r.get(target)) ? null : Scoring.parseNumber(r.get(target));
                if (v != null) { sum += v; n++; }
            }
            if (n == 0) throw refuse(HttpStatus.CONFLICT, "The answer column \"" + d.getTargetColumn() + "\" has no numbers in it. A \"number\" dataset needs a number column as the answer.");
            guess = sum / n;
        } else {
            Map<String, Integer> counts = new LinkedHashMap<>();
            for (List<String> r : rows.subList(1, rows.size())) if (!Csv.isMissing(r.get(target))) counts.merge(r.get(target), 1, Integer::sum);
            if (counts.size() < 2) throw refuse(HttpStatus.CONFLICT, "The answer column \"" + d.getTargetColumn() + "\" has only one value, so there is nothing to predict.");
            guess = counts.entrySet().stream().max(Map.Entry.comparingByValue()).orElseThrow().getKey();
        }
        List<List<Object>> predictions = new ArrayList<>();
        for (String id : datasets.labelsOf(d).keySet()) predictions.add(List.of(id, guess));
        DataScience.Scored scored = dataScience.score(d, metricFor(d), predictions);
        if (!scored.valid() || scored.score() == null) throw refuse(HttpStatus.CONFLICT, "The held-back rows of this dataset could not be scored.");
        return scored.score();
    }

    /** One cell: a standard model with default settings on every usable column. */
    static String referenceCell(Dataset d) {
        boolean regression = "regression".equals(d.getTask());
        String id = Json.write(d.getIdColumn()), target = Json.write(d.getTargetColumn());
        return String.join("\n",
                "from sklearn.compose import ColumnTransformer",
                "from sklearn.pipeline import Pipeline",
                "from sklearn.impute import SimpleImputer",
                "from sklearn.preprocessing import OneHotEncoder, StandardScaler",
                regression ? "from sklearn.linear_model import LinearRegression" : "from sklearn.linear_model import LogisticRegression",
                "_train = df.dropna(subset=[" + target + "])",
                "_features = [c for c in _train.columns if c not in (" + id + ", " + target + ")]",
                "_numeric = [c for c in _features if pd.api.types.is_numeric_dtype(_train[c])]",
                "_words = [c for c in _features if c not in _numeric and 1 < _train[c].nunique() <= 30]",
                "_steps = []",
                "if _numeric: _steps.append(('numbers', Pipeline([('fill', SimpleImputer(strategy='median')), ('scale', StandardScaler())]), _numeric))",
                "if _words: _steps.append(('words', Pipeline([('fill', SimpleImputer(strategy='most_frequent')), ('encode', OneHotEncoder(handle_unknown='ignore'))]), _words))",
                "if not _steps: raise ValueError('no usable columns')",
                "_model = Pipeline([('prepare', ColumnTransformer(_steps)), ('model', "
                        + (regression ? "LinearRegression()" : "LogisticRegression(max_iter=1000, random_state=42)") + ")])",
                "_model.fit(_train[_numeric + _words], _train[" + target + "])",
                "predictions = pd.DataFrame({" + id + ": test[" + id + "], " + target + ": _model.predict(test[_numeric + _words])})");
    }

    /** The score of that standard model on the held-back rows, from one run in the sandbox. */
    double modelScore(Dataset d) {
        Runner.DsRerun run;
        try {
            if (!runner.health().ds()) throw new Runner.Unavailable("not available");
            run = runner.dsRerun(dataScience.files(d), DataScience.PRELOAD, List.of(referenceCell(d)), "predictions", 150);
            if (run.cells() == null && !run.ok()) throw new Runner.Unavailable(run.error());
        } catch (Runner.Unavailable e) {
            throw refuse(HttpStatus.SERVICE_UNAVAILABLE, "The data science studio is not answering just now, so the project was not made. Try again in a minute.");
        }
        boolean cellFailed = run.cells() != null && run.cells().stream().anyMatch(c -> !Boolean.TRUE.equals(c.ok()));
        if (cellFailed || !run.ok() || run.collected() == null || !run.collected().ok()) {
            throw refuse(HttpStatus.CONFLICT, "A standard model could not be trained on this data. Check that the answer column is \""
                    + d.getTargetColumn() + "\" and that the other columns hold the facts to predict it from.");
        }
        DataScience.Scored scored = dataScience.score(d, metricFor(d), run.collected().rows());
        if (!scored.valid() || scored.score() == null) throw refuse(HttpStatus.CONFLICT, "A standard model could not be scored on this data.");
        return scored.score();
    }

    // ------------------------------------------------------------------ what is written for the student

    static String prompt(Dataset d) {
        boolean regression = "regression".equals(d.getTask());
        return "Build a model that predicts \"" + d.getTargetColumn() + "\" from the other columns. "
                + "The training data is in df, and the rows you must predict are in test.\n"
                + "Finish with a table called predictions that has two columns: " + d.getIdColumn() + " and " + d.getTargetColumn() + ".\n"
                + (regression ? "You are scored on R\u00B2 (1 is perfect, 0 is no better than always saying the average)"
                              : "You are scored on accuracy (the share of rows you get right)")
                + " on rows whose answers are hidden. The starter notebook only guesses: beat it. "
                + "The Guided builder button writes a first model for you.";
    }

    static List<String> starterCells(Dataset d) {
        boolean regression = "regression".equals(d.getTask());
        String id = Json.write(d.getIdColumn()), target = Json.write(d.getTargetColumn());
        return List.of(
                "# The training data is already loaded as df, and the rows to predict as test.\ndf.head()",
                regression ? "# What does the answer column look like?\ndf[" + target + "].describe()"
                           : "# How many rows of each answer are there?\ndf[" + target + "].value_counts()",
                regression ? "# A starting point to beat: always say the average.\npredictions = pd.DataFrame({" + id + ": test[" + id + "], " + target + ": df[" + target + "].mean()})\npredictions.head()"
                           : "# A starting point to beat: always give the most common answer.\npredictions = pd.DataFrame({" + id + ": test[" + id + "], " + target + ": df[" + target + "].mode()[0]})\npredictions.head()");
    }

    // ------------------------------------------------------------------ making it

    public Made make(String datasetId, Input in, String by) {
        Dataset d = datasets.require(datasetId);
        if ("clustering".equals(d.getTask()) || d.getTargetColumn() == null) {
            throw refuse(HttpStatus.CONFLICT, "This dataset has no answer column, so it cannot be marked by the portal. Make it a question in the Question bank and mark it by hand.");
        }
        String title = in.title() == null || in.title().isBlank() ? "Project: " + d.getName() : in.title().trim();
        if (title.length() > 150) throw refuse(HttpStatus.BAD_REQUEST, "Keep the project name under 150 letters.");
        double marks = in.marks() == null ? 20 : in.marks();
        if (marks < 1 || marks > 1000) throw refuse(HttpStatus.BAD_REQUEST, "Marks must be between 1 and 1000.");
        int minutes = in.minutes() == null ? 90 : in.minutes();
        if (minutes < 10 || minutes > 600) throw refuse(HttpStatus.BAD_REQUEST, "The time must be between 10 and 600 minutes.");
        String batchId = in.batchId() == null || in.batchId().isBlank() ? null : in.batchId();
        if (tests.findByCourseId(d.getCourseId()).stream().anyMatch(t -> title.equalsIgnoreCase(t.getTitle()) && !"ARCHIVED".equals(t.getStatus()))) {
            throw refuse(HttpStatus.CONFLICT, "This course already has a test called \"" + title + "\". Give this one another name.");
        }

        String metric = metricFor(d);
        double guess = guessScore(d);
        double model = modelScore(d);
        double gap = "r2".equals(metric) ? 0.05 : 0.03;
        if (model - guess < gap) {
            throw refuse(HttpStatus.CONFLICT, "A standard model predicts \"" + d.getTargetColumn() + "\" no better than guessing (" + model + " against " + guess
                    + "), so students could not earn marks. Check that the right answer column was chosen when the dataset was added.");
        }
        // No marks at the guess, full marks at the standard model; both to two places, in the student's favour.
        double zeroAt = Math.max(0, Math.round(guess * 100.0) / 100.0);
        double fullAt = Math.max(zeroAt + 0.01, Math.floor(model * 100.0) / 100.0);

        String testId = tx.execute(status -> {
            Question q = builder.saveQuestion(null, new TestBuilder.QuestionInput(d.getCourseId(), "DATA_SCIENCE", title, null,
                    "regression".equals(d.getTask()) ? "Regression" : "Classification", "project", "MEDIUM", "ACTIVE",
                    new Paper.Body(prompt(d), null, null, null, null, null, null, null,
                            new Paper.DsSpec(d.getId(), d.getTargetColumn(), d.getIdColumn(), d.getTask(), metric, true, true, starterCells(d), 10)),
                    new Paper.Key(null, null, null, null, null,
                            "The starter only guesses. A standard model on all the columns, as the Guided builder writes it, scores about " + model + ".",
                            "Press Guided builder, keep every column ticked, and run the cell it adds.", null, null, null,
                            new Paper.DsKey(zeroAt, fullAt, true)), marks), by);
            Question checked = builder.verify(q.getId());
            if (checked.getVerifiedVersion() == null) {
                throw refuse(HttpStatus.CONFLICT, "The project was not made: " + checked.getVerifyNote());
            }
            TestSeries series = seriesRepo.findByCourseIdOrderByCreatedAtAsc(d.getCourseId()).stream()
                    .filter(s -> SERIES_TITLE.equals(s.getTitle()) && Objects.equals(s.getBatchId(), batchId) && !"ARCHIVED".equals(s.getStatus()))
                    .findFirst()
                    .orElseGet(() -> builder.saveSeries(null, new TestBuilder.SeriesInput(d.getCourseId(), batchId, SERIES_TITLE,
                            "Explore a dataset, train a model, and hand in your predictions.", null, null, "MEDIUM", "PUBLISHED"), by));
            Paper.Config config = new Paper.Config("Explore the data, train a model with scikit-learn, and predict the hidden rows.",
                    "Your notes and the internet. This is practice.", null, 40.0, "BEST", false, false, 3, false, true, true,
                    List.of(new Paper.Section("s1", "Project", null, true, List.of(new Paper.Item(q.getId(), marks, 0.0, null)))));
            Assessment t = builder.saveTest(null, new TestBuilder.TestInput(series.getId(), title, "DATA_SCIENCE_PROJECT", "PRACTICE",
                    null, null, minutes * 60, 5, null, 1.0, false, false, config), by);
            builder.publish(t.getId());
            return t.getId();
        });
        return new Made(testId, title, metric, zeroAt, fullAt, marks, minutes);
    }

    // ------------------------------------------------------------------ where a dataset is in use

    public record Use(String testId, String title, String status) {}

    /** For each dataset of a course, the tests that hold a question built on it. */
    public Map<String, List<Use>> uses(String courseId) {
        Map<String, String> datasetOfQuestion = new LinkedHashMap<>();
        for (Question q : questions.findByCourseIdOrderByUpdatedAtDesc(courseId)) {
            if (!"DATA_SCIENCE".equals(q.getType())) continue;
            Paper.Body body = Json.read(q.getBody(), Paper.Body.class);
            if (body != null && body.ds() != null && body.ds().datasetId() != null) datasetOfQuestion.put(q.getId(), body.ds().datasetId());
        }
        Map<String, List<Use>> out = new LinkedHashMap<>();
        if (datasetOfQuestion.isEmpty()) return out;
        for (Assessment t : tests.findByCourseId(courseId)) {
            if ("ARCHIVED".equals(t.getStatus())) continue;
            Paper.Config config = builder.configOf(t);
            if (config == null || config.sections() == null) continue;
            config.sections().stream().filter(s -> s.items() != null).flatMap(s -> s.items().stream())
                    .map(i -> datasetOfQuestion.get(i.questionId())).filter(Objects::nonNull).distinct()
                    .forEach(id -> out.computeIfAbsent(id, k -> new ArrayList<>()).add(new Use(t.getId(), t.getTitle(), t.getStatus())));
        }
        return out;
    }
}
