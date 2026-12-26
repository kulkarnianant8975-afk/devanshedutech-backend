package com.devanshedutech.portal.service;

import com.devanshedutech.portal.model.Assessment;
import com.devanshedutech.portal.model.Kinds;
import com.devanshedutech.portal.model.Paper;
import com.devanshedutech.portal.model.Question;
import com.devanshedutech.portal.model.QuestionVersion;
import com.devanshedutech.portal.model.TestSeries;
import com.devanshedutech.portal.repo.AssessmentRepository;
import com.devanshedutech.portal.repo.AttemptRepository;
import com.devanshedutech.portal.repo.QuestionRepository;
import com.devanshedutech.portal.repo.QuestionVersionRepository;
import com.devanshedutech.portal.repo.TestSeriesRepository;
import com.devanshedutech.portal.runner.Runner;
import com.devanshedutech.repository.BatchRepository;
import com.devanshedutech.repository.CourseRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Everything an instructor does before a student sees a test: the question bank, series, the
 * test itself, and the checks that stand between a draft and a published paper.
 */
@Service
public class TestBuilder {

    private final QuestionRepository questions;
    private final QuestionVersionRepository versions;
    private final TestSeriesRepository seriesRepo;
    private final AssessmentRepository tests;
    private final AttemptRepository attempts;
    private final CourseRepository courses;
    private final BatchRepository batches;
    private final Runner runner;
    private final LabGrading grading;
    private final DataScience dataScience;

    public TestBuilder(QuestionRepository questions, QuestionVersionRepository versions,
                       TestSeriesRepository seriesRepo, AssessmentRepository tests, AttemptRepository attempts,
                       CourseRepository courses, BatchRepository batches, Runner runner, LabGrading grading,
                       DataScience dataScience) {
        this.runner = runner;
        this.grading = grading;
        this.dataScience = dataScience;
        this.questions = questions;
        this.versions = versions;
        this.seriesRepo = seriesRepo;
        this.tests = tests;
        this.attempts = attempts;
        this.courses = courses;
        this.batches = batches;
    }

    // ------------------------------------------------------------------ questions

    public record QuestionInput(String courseId, String type, String title, String module, String topic,
                                String tags, String difficulty, String status, Paper.Body body, Paper.Key key,
                                Double defaultMarks) {}

    @Transactional
    public Question saveQuestion(String id, QuestionInput in, String actorId) {
        String type = upper(in.type());
        if (!Kinds.QUESTION_TYPES.contains(type)) throw bad("Choose a question type.");
        if (in.courseId() == null || courses.findById(in.courseId()).isEmpty()) throw bad("Choose a course from the catalogue.");
        String status = in.status() == null ? "ACTIVE" : upper(in.status());
        if (!Set.of("DRAFT", "ACTIVE", "ARCHIVED").contains(status)) throw bad("Unknown question status.");
        String difficulty = in.difficulty() == null || in.difficulty().isBlank() ? "MEDIUM" : upper(in.difficulty());
        if (!Kinds.DIFFICULTIES.contains(difficulty)) throw bad("Difficulty is EASY, MEDIUM or HARD.");
        // A draft may be half-written. Anything students could be given must be complete.
        if (!"DRAFT".equals(status)) {
            List<String> problems = questionProblems(type, in.body(), in.key());
            if (!problems.isEmpty()) throw bad(String.join(" ", problems));
        }
        if (in.body() == null) throw bad("Write the question.");
        double marks = in.defaultMarks() == null ? 1 : in.defaultMarks();
        if (marks <= 0 || marks > 1000) throw bad("Marks must be more than 0.");

        String body = Json.write(in.body());
        String key = Json.write(in.key());
        Instant now = Instant.now();
        Question q;
        if (id == null) {
            q = Question.builder().id(UUID.randomUUID().toString()).courseId(in.courseId())
                    .version(1).createdById(actorId).createdAt(now).build();
        } else {
            q = requireQuestion(id);
            if (!q.getCourseId().equals(in.courseId())) throw bad("A question cannot move to another course. Duplicate it instead.");
            // Only a change to what is asked or how it is marked makes a new version.
            if (!Objects.equals(q.getBody(), body) || !Objects.equals(q.getAnswerKey(), key) || !Objects.equals(q.getType(), type)) {
                q.setVersion(q.getVersion() + 1);
            }
        }
        boolean newVersion = id == null || !Objects.equals(q.getBody(), body)
                || !Objects.equals(q.getAnswerKey(), key) || !Objects.equals(q.getType(), type);
        q.setType(type);
        q.setTitle(trim(in.title(), 200));
        q.setModule(trim(in.module(), 120));
        q.setTopic(trim(in.topic(), 120));
        q.setTags(in.tags() == null ? null : trim(in.tags().toLowerCase(Locale.ROOT), 250));
        q.setDifficulty(difficulty);
        q.setStatus(status);
        q.setBody(body);
        q.setAnswerKey(key);
        q.setDefaultMarks(marks);
        q.setUpdatedAt(now);
        questions.save(q);
        if (newVersion) {
            versions.save(QuestionVersion.builder().id(UUID.randomUUID().toString()).questionId(q.getId())
                    .version(q.getVersion()).body(body).answerKey(key).savedById(actorId).savedAt(now).build());
        }
        return q;
    }

    @Transactional
    public Question duplicateQuestion(String id, String actorId) {
        Question source = requireQuestion(id);
        Instant now = Instant.now();
        Question copy = Question.builder().id(UUID.randomUUID().toString()).courseId(source.getCourseId())
                .type(source.getType()).title(trim("Copy of " + (source.getTitle() == null ? "question" : source.getTitle()), 200))
                .module(source.getModule()).topic(source.getTopic()).tags(source.getTags())
                .difficulty(source.getDifficulty()).status("DRAFT").version(1)
                .body(source.getBody()).answerKey(source.getAnswerKey()).defaultMarks(source.getDefaultMarks())
                .createdById(actorId).createdAt(now).updatedAt(now).build();
        questions.save(copy);
        versions.save(QuestionVersion.builder().id(UUID.randomUUID().toString()).questionId(copy.getId())
                .version(1).body(copy.getBody()).answerKey(copy.getAnswerKey()).savedById(actorId).savedAt(now).build());
        return copy;
    }

    public Question requireQuestion(String id) {
        return questions.findById(id).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "That question no longer exists."));
    }

    /** What is wrong with a question, in words an instructor can act on. Empty means usable. */
    public static List<String> questionProblems(String type, Paper.Body body, Paper.Key key) {
        List<String> out = new ArrayList<>();
        if (body == null || body.prompt() == null || body.prompt().isBlank()) {
            out.add("Write the question text.");
            return out;
        }
        if (Kinds.CHOICE_TYPES.contains(type)) {
            List<Paper.Option> options = body.options() == null ? List.of() : body.options();
            if (options.size() < 2) out.add("Add at least two options.");
            Set<String> ids = new HashSet<>();
            for (Paper.Option o : options) {
                if (o.id() == null || o.id().isBlank() || !ids.add(o.id())) out.add("Every option needs its own id.");
                if (o.text() == null || o.text().isBlank()) out.add("An option is empty.");
            }
            List<String> correct = key == null || key.correct() == null ? List.of() : key.correct();
            if (correct.isEmpty()) out.add("Mark the correct option.");
            if ("SINGLE_CHOICE".equals(type) && correct.size() > 1) out.add("A single-choice question has exactly one correct option.");
            if (!ids.containsAll(correct)) out.add("The correct answer is not one of the options.");
        } else if ("NUMERIC".equals(type)) {
            if (key == null || key.value() == null) out.add("Enter the correct number.");
            if (key != null && key.tolerance() != null && key.tolerance() < 0) out.add("Tolerance cannot be negative.");
        } else if ("OUTPUT_PREDICTION".equals(type)) {
            if (key == null || key.accepted() == null || key.accepted().stream().allMatch(a -> a == null || a.isBlank())) {
                out.add("Enter the expected output.");
            }
        } else if ("CODING".equals(type)) {
            Paper.CodeSpec spec = body.code();
            Paper.CodeKey code = key == null ? null : key.code();
            if (spec == null || spec.languages() == null || spec.languages().isEmpty()) out.add("Choose at least one language.");
            List<Paper.TestCase> cases = code == null || code.tests() == null ? List.of() : code.tests();
            if (cases.isEmpty()) out.add("Add at least one test case.");
            Set<String> ids = new HashSet<>();
            for (Paper.TestCase t : cases) {
                if (t.id() == null || t.id().isBlank() || !ids.add(t.id())) out.add("Every test case needs its own id.");
                if (t.expected() == null) out.add("A test case has no expected output.");
            }
            if (!cases.isEmpty() && cases.stream().noneMatch(t -> Boolean.TRUE.equals(t.visible()))) {
                out.add("Mark at least one test as a sample, so students can see an example.");
            }
            if (code == null || code.reference() == null || code.reference().values().stream().allMatch(v -> v == null || v.isBlank())) {
                out.add("Add a reference solution, so the tests can be checked before students see them.");
            }
        } else if ("SQL".equals(type)) {
            Paper.SqlKey sql = key == null ? null : key.sql();
            List<Paper.Fixture> fixtures = sql == null || sql.fixtures() == null ? List.of() : sql.fixtures();
            if (fixtures.isEmpty()) out.add("Add the lab's tables and data.");
            Set<String> ids = new HashSet<>();
            for (Paper.Fixture f : fixtures) {
                if (f.id() == null || f.id().isBlank() || !ids.add(f.id())) out.add("Every data set needs its own id.");
                if (f.setup() == null || f.setup().isBlank()) out.add("A data set has no SQL.");
            }
            if (sql == null || sql.reference() == null || sql.reference().isBlank()) out.add("Write the reference query.");
            boolean write = body.sql() != null && "write".equalsIgnoreCase(body.sql().mode());
            if (write && (sql == null || sql.check() == null || sql.check().isBlank())) {
                out.add("For a create or update exercise, add the check query that reads the result.");
            }
        } else if ("DATA_SCIENCE".equals(type)) {
            out.addAll(DataScience.problems(body, key));
        }
        return out.stream().distinct().toList();
    }

    /**
     * Runs a lab question's own reference solution through the runner, exactly as a student's
     * answer would be run. A question passes only if its reference passes every test, so a
     * wrong expected output is caught here and not by thirty students in an exam.
     */
    @Transactional
    public Question verify(String id) {
        Question q = requireQuestion(id);
        if (!Kinds.LAB_TYPES.contains(q.getType())) return q;
        Paper.Body body = Json.read(q.getBody(), Paper.Body.class);
        Paper.Key key = Json.read(q.getAnswerKey(), Paper.Key.class);
        List<String> problems = new ArrayList<>(questionProblems(q.getType(), body, key));
        if (problems.isEmpty()) {
            try {
                Paper.FrozenQuestion frozen = new Paper.FrozenQuestion(q.getId(), q.getVersion(), q.getType(), q.getTitle(),
                        q.getTopic(), body, q.getDefaultMarks() == null ? 1 : q.getDefaultMarks(), 0, null);
                if ("CODING".equals(q.getType())) {
                    Runner.Health health = runner.health();
                    for (var entry : key.code().reference().entrySet()) {
                        if (entry.getValue() == null || entry.getValue().isBlank()) continue;
                        if (!health.languages().contains(entry.getKey())) {
                            problems.add(entry.getKey() + " cannot run on this server.");
                            continue;
                        }
                        CodeGrader.Report report = grading.runTests(frozen, key, entry.getKey(), entry.getValue(), false);
                        if (!"OK".equals(report.status())) {
                            problems.add("The " + entry.getKey() + " reference solution does not compile: " + shorten(report.compileError(), 300));
                        } else if (report.passed() != report.total()) {
                            CodeGrader.CaseReport first = report.cases().stream().filter(c -> !"PASSED".equals(c.outcome())).findFirst().orElseThrow();
                            problems.add("The " + entry.getKey() + " reference solution fails " + (report.total() - report.passed()) + " of "
                                    + report.total() + " tests (test " + first.id() + ": " + first.outcome().toLowerCase(Locale.ROOT).replace('_', ' ') + ").");
                        }
                    }
                    for (String language : body.code().languages()) {
                        if (!health.languages().contains(language)) problems.add(language + " cannot run on this server.");
                    }
                } else if ("SQL".equals(q.getType())) {
                    Runner.Describe described = runner.sqlDescribe(key.sql().fixtures().get(0).setup());
                    if (!described.ok()) {
                        problems.add("The lab's SQL has an error: " + (described.error() == null ? "unknown" : described.error().message()));
                    } else {
                        String mode = body.sql() == null || body.sql().mode() == null ? "read" : body.sql().mode().toLowerCase(Locale.ROOT);
                        body = body.withSql(new Paper.SqlSpec(mode, described.tables()));
                        q.setBody(Json.write(body));
                        frozen = new Paper.FrozenQuestion(q.getId(), q.getVersion(), q.getType(), q.getTitle(), q.getTopic(), body, 1, 0, null);
                        for (LabGrading.FixtureVerdict v : grading.judgeSql(frozen, key.sql(), key.sql().reference())) {
                            if (!"MATCH".equals(v.outcome())) {
                                problems.add("The reference query does not work on " + v.fixture().toLowerCase(Locale.ROOT)
                                        + (v.reason() == null ? "." : ": " + v.reason()));
                            }
                        }
                    }
                } else {
                    problems.addAll(dataScience.verify(body, key));
                }
            } catch (Runner.Unavailable e) {
                q.setVerifyNote("The code runner is not available, so this question could not be checked. Press Check again later.");
                return questions.save(q);
            }
        }
        if (problems.isEmpty()) {
            q.setVerifiedVersion(q.getVersion());
            q.setVerifyNote(null);
        } else {
            q.setVerifiedVersion(null);
            q.setVerifyNote(String.join(" ", problems.stream().distinct().toList()));
        }
        return questions.save(q);
    }

    private static String shorten(String s, int max) {
        return s == null ? "" : s.length() > max ? s.substring(0, max) + "…" : s;
    }

    // ------------------------------------------------------------------ series

    public record SeriesInput(String courseId, String batchId, String title, String description,
                              String module, String topic, String difficulty, String status) {}

    @Transactional
    public TestSeries saveSeries(String id, SeriesInput in, String actorId) {
        if (in.title() == null || in.title().isBlank()) throw bad("Give the series a name.");
        if (in.courseId() == null || courses.findById(in.courseId()).isEmpty()) throw bad("Choose a course from the catalogue.");
        String batchId = in.batchId() == null || in.batchId().isBlank() ? null : in.batchId();
        if (batchId != null) {
            var batch = batches.findById(batchId).orElseThrow(() -> bad("That batch does not exist."));
            if (!in.courseId().equals(batch.getCourseId())) throw bad("That batch belongs to a different course.");
        }
        String status = in.status() == null ? "DRAFT" : upper(in.status());
        if (!Set.of("DRAFT", "PUBLISHED", "ARCHIVED").contains(status)) throw bad("Unknown series status.");
        TestSeries s = id == null
                ? TestSeries.builder().id(UUID.randomUUID().toString()).courseId(in.courseId())
                        .createdById(actorId).createdAt(Instant.now()).build()
                : requireSeries(id);
        if (id != null && !s.getCourseId().equals(in.courseId())) throw bad("A series cannot move to another course.");
        s.setBatchId(batchId);
        s.setTitle(trim(in.title(), 160));
        s.setDescription(in.description());
        s.setModule(trim(in.module(), 120));
        s.setTopic(trim(in.topic(), 120));
        s.setDifficulty(in.difficulty() == null || in.difficulty().isBlank() ? null : upper(in.difficulty()));
        s.setStatus(status);
        return seriesRepo.save(s);
    }

    public TestSeries requireSeries(String id) {
        return seriesRepo.findById(id).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "That series no longer exists."));
    }

    // ------------------------------------------------------------------ tests

    public record TestInput(String seriesId, String title, String kind, String policy,
                            Instant opensAt, Instant closesAt, Integer durationSeconds, Integer maxAttempts,
                            Instant releaseAt, Double weight, Boolean required, Boolean freeAccess,
                            Paper.Config config) {}

    @Transactional
    public Assessment saveTest(String id, TestInput in, String actorId) {
        TestSeries series = requireSeries(in.seriesId());
        if (in.title() == null || in.title().isBlank()) throw bad("Give the test a name.");
        String kind = in.kind() == null ? "TOPIC_QUIZ" : upper(in.kind());
        String policy = in.policy() == null ? "STANDARD" : upper(in.policy());
        if (!Kinds.TEST_KINDS.contains(kind)) throw bad("Unknown kind of test.");
        if (!Kinds.POLICIES.contains(policy)) throw bad("Policy is PRACTICE, STANDARD or STRICT.");
        Paper.Config config = in.config() == null ? Paper.Config.empty() : in.config();
        String configJson = Json.write(config);

        Assessment t;
        if (id == null) {
            t = Assessment.builder().id(UUID.randomUUID().toString()).seriesId(series.getId())
                    .courseId(series.getCourseId()).status("DRAFT").version(1)
                    .createdById(actorId).createdAt(Instant.now()).build();
        } else {
            t = requireTest(id);
            if (!t.getSeriesId().equals(series.getId())) throw bad("A test cannot move to another series.");
            boolean paperChanged = !Objects.equals(t.getConfig(), configJson)
                    || !Objects.equals(t.getDurationSeconds(), in.durationSeconds())
                    || !Objects.equals(t.getPolicy(), policy);
            // Once somebody has sat it, the paper is evidence. The schedule may still move.
            if (paperChanged && !attempts.findByTestId(id).isEmpty()) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "Students have already started this test, so its questions, marks, time limit and "
                        + "policy are fixed. Change the dates, or duplicate it as a new test.");
            }
            if (paperChanged) t.setVersion(t.getVersion() + 1);
        }
        t.setTitle(trim(in.title(), 160));
        t.setKind(kind);
        t.setPolicy(policy);
        t.setOpensAt(in.opensAt());
        t.setClosesAt(in.closesAt());
        t.setDurationSeconds(in.durationSeconds() == null ? 1800 : in.durationSeconds());
        t.setMaxAttempts(in.maxAttempts() == null ? 1 : in.maxAttempts());
        t.setReleaseAt(in.releaseAt());
        t.setWeight(in.weight() == null ? 1.0 : in.weight());
        t.setRequired(in.required() == null ? !"PRACTICE".equals(policy) : in.required());
        t.setFreeAccess(in.freeAccess() != null && in.freeAccess());
        t.setConfig(configJson);
        return tests.save(t);
    }

    public Assessment requireTest(String id) {
        return tests.findById(id).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "That test no longer exists."));
    }

    public Paper.Config configOf(Assessment t) {
        Paper.Config c = Json.read(t.getConfig(), Paper.Config.class);
        return c == null ? Paper.Config.empty() : c;
    }

    /** Every reason this test cannot be published. Empty means it is ready. */
    public List<String> validate(Assessment t, Instant now) {
        List<String> out = new ArrayList<>();
        Paper.Config config = configOf(t);
        if (t.getDurationSeconds() == null || t.getDurationSeconds() < 60) out.add("Set a time limit of at least one minute.");
        if (t.getMaxAttempts() == null || t.getMaxAttempts() < 1) out.add("Allow at least one attempt.");
        if (t.getWeight() == null || t.getWeight() <= 0) out.add("The series weight must be more than 0.");
        if (t.getOpensAt() != null && t.getClosesAt() != null && !t.getClosesAt().isAfter(t.getOpensAt())) {
            out.add("The closing time must be after the opening time.");
        }
        if (t.getClosesAt() != null && !t.getClosesAt().isAfter(now)) out.add("The closing time has already passed.");
        if (!t.isPractice() && t.getClosesAt() == null) out.add("A scored test needs a closing time, so it can be ranked.");
        double pass = config.passPercentOr(40);
        if (pass < 0 || pass > 100) out.add("The pass mark must be between 0 and 100 percent.");
        if (config.strikeThresholdOr(3) < 1) out.add("The integrity threshold must be at least 1.");
        if (config.autoSubmitAfter() != null && (config.autoSubmitAfter() < 0 || config.autoSubmitAfter() > 50)) {
            out.add("Automatic submission is set between 1 and 50 times, or 0 for never.");
        }

        int count = 0;
        Set<String> seen = new HashSet<>();
        for (Paper.Section section : config.sectionsOrEmpty()) {
            List<Paper.Item> items = section.items() == null ? List.of() : section.items();
            if (items.isEmpty()) out.add("Section \"" + label(section) + "\" has no questions.");
            if (section.countBest() != null && section.countBest() != 0) {
                if (section.countBest() < 1 || section.countBest() > items.size()) {
                    out.add("Section \"" + label(section) + "\": the number of answers that count must be between 1 and its " + items.size() + " questions.");
                } else if (items.stream().map(x -> x.marks() == null ? -1.0 : x.marks()).distinct().count() > 1) {
                    out.add("Section \"" + label(section) + "\": when only the best answers count, every question in it needs the same marks.");
                }
            }
            for (Paper.Item item : items) {
                count++;
                if (!seen.add(item.questionId())) out.add("A question is in the test twice.");
                Question q = questions.findById(item.questionId() == null ? "" : item.questionId()).orElse(null);
                if (q == null) { out.add("A question in the test has been deleted."); continue; }
                String name = q.getTitle() == null || q.getTitle().isBlank() ? "A question" : "\"" + q.getTitle() + "\"";
                if (!q.getCourseId().equals(t.getCourseId())) out.add(name + " belongs to another course.");
                if (!"ACTIVE".equals(q.getStatus())) out.add(name + " is not active.");
                for (String p : questionProblems(q.getType(), Json.read(q.getBody(), Paper.Body.class),
                        Json.read(q.getAnswerKey(), Paper.Key.class))) {
                    out.add(name + ": " + p);
                }
                if (Kinds.LAB_TYPES.contains(q.getType())) {
                    // A lab question is only as good as the runner behind it, and its own check.
                    Runner.Health health = runner.health();
                    if (!health.configured() || !health.reachable()) {
                        out.add("This test has coding, SQL or data questions, and the code runner is not available. "
                                + String.join(" ", health.problems()));
                    } else if (!java.util.Objects.equals(q.getVerifiedVersion(), q.getVersion())) {
                        out.add(name + " has not passed its check. " + (q.getVerifyNote() == null ? "Open it and press Check." : q.getVerifyNote()));
                    }
                }
                double marks = item.marks() == null ? (q.getDefaultMarks() == null ? 0 : q.getDefaultMarks()) : item.marks();
                if (marks <= 0) out.add(name + " has no marks.");
                double negative = item.negative() == null ? 0 : item.negative();
                if (negative < 0 || negative > marks) out.add(name + ": the negative mark must be between 0 and its marks.");
            }
        }
        if (count == 0) out.add("Add at least one question.");
        return out.stream().distinct().toList();
    }

    @Transactional
    public Assessment publish(String id) {
        Assessment t = requireTest(id);
        List<String> problems = validate(t, Instant.now());
        if (!problems.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Not published. " + String.join(" ", problems));
        }
        t.setStatus("PUBLISHED");
        if (t.getPublishedAt() == null) t.setPublishedAt(Instant.now());
        TestSeries series = requireSeries(t.getSeriesId());
        if ("DRAFT".equals(series.getStatus())) {
            series.setStatus("PUBLISHED");
            seriesRepo.save(series);
        }
        return tests.save(t);
    }

    /** Back to draft, allowed only while nobody has started it. */
    @Transactional
    public Assessment unpublish(String id) {
        Assessment t = requireTest(id);
        if (!attempts.findByTestId(id).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Students have started this test. Close it instead.");
        }
        t.setStatus("DRAFT");
        return tests.save(t);
    }

    private static ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    private static String label(Paper.Section s) {
        return s.title() == null || s.title().isBlank() ? "Untitled" : s.title();
    }

    private static String upper(String s) { return s == null ? null : s.trim().toUpperCase(Locale.ROOT); }

    private static String trim(String s, int max) {
        if (s == null) return null;
        String t = s.trim();
        return t.isEmpty() ? null : (t.length() > max ? t.substring(0, max) : t);
    }
}
