package com.devanshedutech.portal.service;

import com.devanshedutech.portal.model.Dataset;
import com.devanshedutech.portal.model.Paper;
import com.devanshedutech.portal.runner.Runner;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Grading for data science questions.
 *
 * <p>A student's notebook is run again from a clean start in a fresh sandbox, so what is
 * marked is what the notebook really does and not what happened to be left in memory. The
 * notebook must leave a table called {@code predictions}: the row id and the predicted value
 * for every test row. Those are scored here, on the server, against answers that never enter
 * the sandbox.</p>
 */
@Service
public class DataScience {

    /** Run before the student's first cell, in the studio and again when grading. Fixed seeds make a run repeatable. */
    public static final String PRELOAD = """
            import random
            import numpy as np
            import pandas as pd
            random.seed(42)
            np.random.seed(42)
            df = pd.read_csv('/work/data/train.csv')
            test = pd.read_csv('/work/data/test.csv')
            _original = df.copy()
            def reset_data():
                \"\"\"Put df back to the training data as it was given.\"\"\"
                global df
                df = _original.copy()
                return df
            """;

    private final Runner runner;
    private final Datasets datasets;

    public DataScience(Runner runner, Datasets datasets) {
        this.runner = runner;
        this.datasets = datasets;
    }

    /** What is missing from a data science question. */
    public static List<String> problems(Paper.Body body, Paper.Key key) {
        List<String> out = new ArrayList<>();
        Paper.DsSpec spec = body.ds();
        if (spec == null || spec.datasetId() == null || spec.datasetId().isBlank()) {
            out.add("Choose a dataset.");
            return out;
        }
        if ("clustering".equals(spec.task())) return out;   // marked by hand against the rubric
        if (spec.metric() == null || !(Metrics.CLASSIFICATION.contains(spec.metric()) || Metrics.REGRESSION.contains(spec.metric()))) {
            out.add("Choose the metric the model is judged by.");
        } else if ("regression".equals(spec.task()) != Metrics.REGRESSION.contains(spec.metric())) {
            out.add("That metric does not fit a " + spec.task() + " task.");
        }
        Paper.DsKey ds = key == null ? null : key.ds();
        if (ds == null || ds.zeroAt() == null || ds.fullAt() == null || ds.zeroAt().equals(ds.fullAt())) {
            out.add("Set the score that earns no marks and the score that earns full marks.");
        } else if (spec.metric() != null && (ds.fullAt() > ds.zeroAt()) != Metrics.higherIsBetter(spec.metric())) {
            out.add("For this metric the full-marks score should be " + (Metrics.higherIsBetter(spec.metric()) ? "higher" : "lower") + " than the no-marks score.");
        }
        return out;
    }

    /** Checks the dataset is there and the starter notebook runs cleanly in the sandbox. */
    public List<String> verify(Paper.Body body, Paper.Key key) {
        List<String> out = new ArrayList<>();
        Dataset d = datasets.require(body.ds().datasetId());
        if (!runner.health().ds()) throw new Runner.Unavailable("The data science studio is not available.");
        List<String> cells = body.ds().starterCells() == null ? List.of() : body.ds().starterCells();
        Runner.DsRerun rerun = runner.dsRerun(files(d), PRELOAD, cells, "predictions", 120);
        if (rerun.cells() == null && !rerun.ok()) throw new Runner.Unavailable(rerun.error());
        for (int i = 0; rerun.cells() != null && i < rerun.cells().size(); i++) {
            if (!Boolean.TRUE.equals(rerun.cells().get(i).ok())) {
                out.add("Starter cell " + (i + 1) + " fails: " + lastLine(rerun.cells().get(i).error()));
            }
        }
        if (!rerun.ok() && out.isEmpty()) out.add(rerun.error());
        return out;
    }

    public Map<String, String> files(Dataset d) {
        Map<String, String> files = new LinkedHashMap<>();
        files.put("train.csv", d.getTrainCsv());
        files.put("test.csv", d.getTestCsv());
        return files;
    }

    public record Scored(boolean valid, Double score, int rows, List<String> problems) {}

    /** Scores predictions against the held-back answers. Says exactly what is wrong when they cannot be scored. */
    public Scored score(Dataset d, String metric, List<List<Object>> predictions) {
        Map<String, String> truth = datasets.labelsOf(d);
        Map<String, Object> given = new LinkedHashMap<>();
        int duplicates = 0, unexpected = 0;
        for (List<Object> row : predictions == null ? List.<List<Object>>of() : predictions) {
            if (row == null || row.size() < 2) continue;
            String id = Metrics.label(row.get(0));
            if (!truth.containsKey(id) && truth.keySet().stream().noneMatch(k -> Metrics.label(k).equals(id))) { unexpected++; continue; }
            if (given.containsKey(id)) { duplicates++; continue; }
            given.put(id, row.get(1));
        }
        List<String> problems = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        List<Object> values = new ArrayList<>();
        int missing = 0;
        for (Map.Entry<String, String> e : truth.entrySet()) {
            Object v = given.get(Metrics.label(e.getKey()));
            if (v == null) { missing++; continue; }
            labels.add(e.getValue());
            values.add(v);
        }
        if (duplicates > 0) problems.add(duplicates + " row id" + (duplicates == 1 ? " appears" : "s appear") + " more than once in predictions.");
        if (missing > 0) problems.add(missing + " of " + truth.size() + " test rows have no prediction.");
        if (unexpected > 0) problems.add(unexpected + " prediction" + (unexpected == 1 ? " was" : "s were") + " for rows that are not in the test set and " + (unexpected == 1 ? "was" : "were") + " ignored.");
        if (duplicates > 0 || missing > 0) return new Scored(false, null, labels.size(), problems);

        boolean numeric = Metrics.REGRESSION.contains(metric) || "roc_auc".equals(metric);
        List<Double> numbers = new ArrayList<>();
        if (numeric) {
            for (Object v : values) {
                Double n = Scoring.parseNumber(String.valueOf(v));
                if (n == null) {
                    problems.add("Predictions must be numbers for this metric; found \"" + v + "\".");
                    return new Scored(false, null, labels.size(), problems);
                }
                numbers.add(n);
            }
        }
        double score;
        switch (metric) {
            case "accuracy": score = Metrics.accuracy(labels.stream().map(Metrics::label).toList(), values.stream().map(Metrics::label).toList()); break;
            case "f1": score = Metrics.f1(labels.stream().map(Metrics::label).toList(), values.stream().map(Metrics::label).toList()); break;
            case "roc_auc": score = Metrics.rocAuc(labels.stream().map(Metrics::label).toList(), numbers); break;
            case "mae": score = Metrics.mae(doubles(labels), numbers); break;
            case "rmse": score = Metrics.rmse(doubles(labels), numbers); break;
            case "r2": score = Metrics.r2(doubles(labels), numbers); break;
            default: return new Scored(false, null, labels.size(), List.of("This question has no metric."));
        }
        if (Double.isNaN(score)) return new Scored(false, null, labels.size(), List.of("The score could not be worked out for these predictions."));
        return new Scored(true, Math.round(score * 10000.0) / 10000.0, labels.size(), problems);
    }

    private static List<Double> doubles(List<String> labels) {
        return labels.stream().map(l -> { Double d = Scoring.parseNumber(l); return d == null ? 0.0 : d; }).toList();
    }

    public LabGrading.Graded grade(Paper.FrozenQuestion q, Paper.Key key, Paper.Response response) {
        Paper.DsSpec spec = q.body().ds();
        if (spec == null) return new LabGrading.Graded(0, Scoring.NEEDS_REVIEW, null);
        Dataset d = datasets.require(spec.datasetId());
        List<String> cells = response.cells() == null ? List.of() : response.cells().stream().filter(c -> c != null && !c.isBlank()).toList();
        Runner.DsRerun rerun = runner.dsRerun(files(d), PRELOAD, cells, "predictions", 150);
        if (rerun.cells() == null && !rerun.ok()) throw new Runner.Unavailable(rerun.error());

        Map<String, Object> feedback = new LinkedHashMap<>();
        feedback.put("kind", "DS");
        feedback.put("metric", spec.metric());
        List<String> problems = new ArrayList<>();
        for (int i = 0; i < rerun.cells().size(); i++) {
            if (!Boolean.TRUE.equals(rerun.cells().get(i).ok())) {
                problems.add("Cell " + (i + 1) + " failed when the notebook was run from the start: " + lastLine(rerun.cells().get(i).error()));
                break;
            }
        }
        if (problems.isEmpty() && !rerun.ok()) problems.add(rerun.error());
        if (!problems.isEmpty()) {
            feedback.put("problems", problems);
            return new LabGrading.Graded(0, Scoring.AUTO, Json.write(feedback));
        }
        if ("clustering".equals(spec.task()) || spec.metric() == null) {
            feedback.put("problems", List.of("The notebook ran cleanly from the start. Your instructor marks the work."));
            return new LabGrading.Graded(0, Scoring.NEEDS_REVIEW, Json.write(feedback));
        }
        Runner.DsCollected collected = rerun.collected();
        if (collected == null || !collected.ok()) {
            feedback.put("problems", List.of(collected == null ? "No predictions were found." : collected.error()));
            return new LabGrading.Graded(0, Scoring.AUTO, Json.write(feedback));
        }
        Scored scored = score(d, spec.metric(), collected.rows());
        feedback.put("score", scored.score());
        feedback.put("rows", scored.rows());
        feedback.put("problems", scored.problems());
        if (!scored.valid()) return new LabGrading.Graded(0, Scoring.AUTO, Json.write(feedback));
        Paper.DsKey ds = key == null ? null : key.ds();
        if (ds == null || ds.zeroAt() == null || ds.fullAt() == null) return new LabGrading.Graded(0, Scoring.NEEDS_REVIEW, Json.write(feedback));
        double fraction = Math.max(0, Math.min(1, (scored.score() - ds.zeroAt()) / (ds.fullAt() - ds.zeroAt())));
        return new LabGrading.Graded(Scoring.round(q.marks() * fraction), Scoring.AUTO, Json.write(feedback));
    }

    private static String lastLine(String error) {
        if (error == null || error.isBlank()) return "an error";
        String[] lines = error.strip().split("\n");
        String last = lines[lines.length - 1].strip();
        return last.length() > 300 ? last.substring(0, 300) : last;
    }
}
