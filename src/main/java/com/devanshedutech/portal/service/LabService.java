package com.devanshedutech.portal.service;

import com.devanshedutech.model.User;
import com.devanshedutech.portal.model.Assessment;
import com.devanshedutech.portal.model.Attempt;
import com.devanshedutech.portal.model.AttemptAnswer;
import com.devanshedutech.portal.model.Dataset;
import com.devanshedutech.portal.model.Paper;
import com.devanshedutech.portal.repo.AssessmentRepository;
import com.devanshedutech.portal.repo.AttemptAnswerRepository;
import com.devanshedutech.portal.runner.Runner;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * What a student does in a lab while the test is open: run code, run a query, submit one
 * question for grading.
 *
 * <p>These are optional extras as far as the exam is concerned. They take a limited number of
 * places, and when none is free the student is told to try again; saving and submitting the
 * test itself never wait behind them.</p>
 */
@Service
public class LabService {

    private final AttemptService attemptService;
    private final AttemptAnswerRepository answers;
    private final AssessmentRepository tests;
    private final LabGrading grading;
    private final Runner runner;
    private final PortalAccess access;
    private final Semaphore places;
    @org.springframework.beans.factory.annotation.Autowired private Datasets datasets;
    @org.springframework.beans.factory.annotation.Autowired private DataScience dataScience;

    public LabService(AttemptService attemptService, AttemptAnswerRepository answers, AssessmentRepository tests,
                      LabGrading grading, Runner runner, PortalAccess access,
                      @Value("${app.portal.runner.interactive:3}") int interactive) {
        this.attemptService = attemptService;
        this.answers = answers;
        this.tests = tests;
        this.grading = grading;
        this.runner = runner;
        this.access = access;
        this.places = new Semaphore(Math.max(1, interactive), true);
    }

    private static Map<String, Object> obj(Object... pairs) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) out.put((String) pairs[i], pairs[i + 1]);
        return out;
    }

    private Paper.FrozenQuestion question(Attempt a, String questionId, String type) {
        return attemptService.frozenOf(a).allQuestions().stream()
                .filter(q -> q.id().equals(questionId) && q.type().equals(type)).findFirst()
                .orElseThrow(() -> new PortalProblem(HttpStatus.NOT_FOUND, "NOT_FOUND", "That question is not on this paper."));
    }

    private <T> T withPlace(java.util.function.Supplier<T> work) {
        boolean got;
        try {
            got = places.tryAcquire(20, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            got = false;
        }
        if (!got) {
            throw new PortalProblem(HttpStatus.SERVICE_UNAVAILABLE, "BUSY",
                    "Many students are running code right now. Your work is saved; try again in a few seconds.");
        }
        try {
            return work.get();
        } catch (Runner.Unavailable e) {
            throw new PortalProblem(HttpStatus.SERVICE_UNAVAILABLE, "RUNNER_DOWN",
                    "Running code is not available at the moment. Your answer is saved and will be graded. "
                    + "Keep writing; you can still submit the test.");
        } finally {
            places.release();
        }
    }

    private boolean practice(Attempt a) {
        return tests.findById(a.getTestId()).map(Assessment::isPractice).orElse(false);
    }

    // ------------------------------------------------------------------ code

    /** Run with the student's own input, or against the sample tests. Never touches a private test. */
    public Map<String, Object> runCode(User student, String attemptId, String lease, String questionId,
                                       String language, String source, String stdin, boolean samples) {
        Attempt a = attemptService.requireWritable(student, attemptId, lease);
        Paper.FrozenQuestion q = question(a, questionId, "CODING");
        requireLanguage(q, language);
        if (samples) {
            CodeGrader.Report report = withPlace(() -> grading.runTests(q, attemptService.keysOf(a).get(q.id()), language, source, true));
            return obj("mode", "samples", "status", report.status(), "compileError", report.compileError(),
                    "passed", report.passed(), "total", report.total(), "cases", report.cases(), "memoryKb", report.memoryKb());
        }
        Runner.CodeResult result = withPlace(() -> runner.code(language, source,
                List.of(new Runner.CaseInput("custom", stdin == null ? "" : stdin)),
                LabGrading.timeLimit(q.body().code()), LabGrading.memory(q.body().code())));
        Runner.CaseResult c = result.cases() == null || result.cases().isEmpty() ? null : result.cases().get(0);
        return obj("mode", "custom", "status", c == null ? result.status() : c.status(),
                "compileError", result.compile() == null ? null : result.compile().stderr(),
                "stdout", c == null ? null : c.stdout(), "stderr", c == null ? result.message() : c.stderr(),
                "exitCode", c == null ? null : c.exitCode(), "timeMs", c == null ? null : c.timeMs(), "memoryKb", result.memoryKb());
    }

    private void requireLanguage(Paper.FrozenQuestion q, String language) {
        List<String> allowed = q.body().code() == null || q.body().code().languages() == null ? List.of() : q.body().code().languages();
        if (language == null || !allowed.contains(language)) {
            throw new PortalProblem(HttpStatus.BAD_REQUEST, "LANGUAGE", "Choose one of the languages allowed for this question.");
        }
    }

    /**
     * Records this version as the one to be marked and runs every test on it now. Distinct from
     * finishing the exam: the student carries on, and may submit this question again.
     */
    @Transactional(noRollbackFor = PortalProblem.class)
    public Map<String, Object> submitForGrading(User student, String attemptId, String lease, String questionId,
                                                Paper.Response given) {
        Attempt a = attemptService.requireWritable(student, attemptId, lease);
        Paper.FrozenQuestion q = attemptService.frozenOf(a).allQuestions().stream().filter(x -> x.id().equals(questionId)).findFirst()
                .orElseThrow(() -> new PortalProblem(HttpStatus.NOT_FOUND, "NOT_FOUND", "That question is not on this paper."));
        if (!grading.isLab(q.type())) throw new PortalProblem(HttpStatus.BAD_REQUEST, "NOT_A_LAB", "This question is marked when you submit the test.");
        Paper.Response clean = AttemptService.clean(q, given);
        if (clean == null || clean.isBlank()) throw new PortalProblem(HttpStatus.BAD_REQUEST, "EMPTY", "Write an answer first.");
        Paper.Key key = attemptService.keysOf(a).get(q.id());
        int limit = key != null && key.code() != null && key.code().maxSubmissions() != null ? key.code().maxSubmissions()
                : q.body().ds() != null && q.body().ds().maxGraded() != null ? q.body().ds().maxGraded() : 20;

        AttemptAnswer row = answers.findByAttemptIdAndQuestionId(attemptId, questionId).orElseGet(() ->
                AttemptAnswer.builder().id(UUID.randomUUID().toString()).attemptId(attemptId).questionId(questionId)
                        .revision(0).flagged(false).visited(true).build());
        int used = row.getSubmissions() == null ? 0 : row.getSubmissions();
        if (used >= limit) {
            throw new PortalProblem(HttpStatus.CONFLICT, "LIMIT", "You have used all " + limit + " graded submissions for this question. "
                    + "Your last one stands.");
        }
        // Recorded first, so it counts even if grading cannot run this minute.
        row.setSubmittedResponse(Json.write(clean));
        row.setSubmittedAt(access.clock().instant());
        row.setSubmissions(used + 1);
        row.setGrading(null);
        row.setAwarded(null);
        row.setGradedHash(null);
        row.setAutoFeedback(null);
        answers.save(row);

        boolean practice = practice(a);
        Map<String, Object> out = obj("recorded", true, "submittedAt", row.getSubmittedAt(), "submissions", used + 1, "limit", limit,
                "rule", "This submission is the one that will be marked. Submit again to replace it.");
        try {
            LabGrading.Graded graded = withPlace(() -> grading.grade(q, key, clean));
            row.setAwarded(graded.awarded());
            row.setGrading(graded.grading());
            row.setAutoFeedback(graded.feedback());
            row.setGradedHash(LabGrading.fingerprint(clean));
            row.setMaxMarks(q.marks());
            answers.save(row);
            out.put("graded", true);
            out.put("feedback", studentFeedback(graded.feedback(), practice));
            if (practice) {
                out.put("awarded", graded.awarded());
                out.put("marks", q.marks());
            }
        } catch (PortalProblem busy) {
            // Not graded now. It is on record and is graded when the test is submitted.
            out.put("graded", false);
            out.put("message", busy.getMessage());
        }
        return out;
    }

    /**
     * What a student may see of a grading report before results are released. In practice,
     * everything. In an exam, the sample tests in full and nothing about the private ones:
     * otherwise Submit for Grading would be a way to probe the hidden tests.
     */
    @SuppressWarnings("unchecked")
    public static Map<String, Object> studentFeedback(String feedbackJson, boolean full) {
        Map<String, Object> f = Json.read(feedbackJson, Map.class);
        if (f == null || full) return f;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("kind", f.get("kind"));
        out.put("heldBack", true);
        if ("CODE".equals(f.get("kind"))) {
            out.put("status", f.get("status"));
            out.put("compileError", f.get("compileError"));
            out.put("language", f.get("language"));
            Object cases = f.get("cases");
            if (cases instanceof List<?> list) {
                out.put("cases", list.stream().filter(c -> c instanceof Map<?, ?> m && Boolean.TRUE.equals(m.get("visible"))).toList());
            }
        } else if ("SQL".equals(f.get("kind"))) {
            Object fixtures = f.get("fixtures");
            if (fixtures instanceof List<?> list) {
                // Whether it ran on the sample data, and the error if it did not. Not whether it was right.
                out.put("fixtures", list.stream().filter(x -> x instanceof Map<?, ?> m && Boolean.TRUE.equals(m.get("sample")))
                        .map(x -> {
                            Map<String, Object> m = (Map<String, Object>) x;
                            boolean error = "ERROR".equals(m.get("outcome"));
                            return obj("fixture", m.get("fixture"), "sample", true, "outcome", error ? "ERROR" : "RAN",
                                    "reason", error ? m.get("reason") : null);
                        }).toList());
            }
        } else if ("DS".equals(f.get("kind"))) {
            // Whether the notebook ran and the predictions were usable. The hidden score waits for release.
            out.put("metric", f.get("metric"));
            out.put("problems", f.get("problems"));
            out.put("rows", f.get("rows"));
        } else {
            out.putAll(f);
        }
        return out;
    }

    // ------------------------------------------------------------------ data science

    private Dataset datasetOf(Paper.FrozenQuestion q) {
        if (q.body().ds() == null) throw new PortalProblem(HttpStatus.CONFLICT, "NO_DATA", "This question has no dataset. Tell your instructor.");
        return datasets.require(q.body().ds().datasetId());
    }

    /** What the data tabs show: description, dictionary and summary. Never the held-back answers. */
    public Map<String, Object> dataset(User student, String attemptId, String questionId) {
        Attempt a = attemptService.requireOwn(student, attemptId);
        Paper.FrozenQuestion q = question(a, questionId, "DATA_SCIENCE");
        Dataset d = datasetOf(q);
        Paper.DsSpec spec = q.body().ds();
        return obj("name", d.getName(), "version", d.getVersion(), "description", d.getDescription(), "task", d.getTask(),
                "target", d.getTargetColumn(), "idColumn", d.getIdColumn(),
                "dictionary", Json.read(d.getDictionary(), List.class), "stats", Json.read(d.getStats(), Map.class),
                "testRows", datasets.labelsOf(d).size(), "metric", spec.metric(),
                "higherIsBetter", spec.metric() == null ? null : Metrics.higherIsBetter(spec.metric()),
                "guided", !Boolean.FALSE.equals(spec.guided()));
    }

    public Datasets.Page datasetRows(User student, String attemptId, String questionId, String part, int page, int size,
                                     String sort, boolean descending, String search, String filterColumn, String filterValue) {
        Attempt a = attemptService.requireOwn(student, attemptId);
        Paper.FrozenQuestion q = question(a, questionId, "DATA_SCIENCE");
        return datasets.rows(datasetOf(q), part, page, size, sort, descending, search, filterColumn, filterValue);
    }

    /** Starts, or restarts, the student's Python environment for this question with the data loaded. */
    public Map<String, Object> dsOpen(User student, String attemptId, String lease, String questionId) {
        Attempt a = attemptService.requireWritable(student, attemptId, lease);
        Paper.FrozenQuestion q = question(a, questionId, "DATA_SCIENCE");
        Dataset d = datasetOf(q);
        Runner.DsReply r = withPlace(() -> runner.dsOpen(envId(attemptId, questionId), dataScience.files(d), DataScience.PRELOAD));
        return obj("ok", r.ok(), "error", r.error());
    }

    public Map<String, Object> dsExec(User student, String attemptId, String lease, String questionId, String code) {
        Attempt a = attemptService.requireWritable(student, attemptId, lease);
        question(a, questionId, "DATA_SCIENCE");
        if (code == null || code.length() > 20_000) throw new PortalProblem(HttpStatus.BAD_REQUEST, "TOO_LONG", "A cell can hold up to 20,000 characters.");
        try {
            Runner.DsReply r = runner.dsExec(envId(attemptId, questionId), code, 45);
            return obj("ok", r.ok(), "error", r.error(), "gone", Boolean.TRUE.equals(r.gone()), "outputs", r.outputs() == null ? List.of() : r.outputs());
        } catch (Runner.Unavailable e) {
            throw new PortalProblem(HttpStatus.SERVICE_UNAVAILABLE, "RUNNER_DOWN",
                    "Running code is not available at the moment. Your notebook is saved and will be graded.");
        }
    }

    public void dsInterrupt(User student, String attemptId, String lease, String questionId) {
        attemptService.requireWritable(student, attemptId, lease);
        try {
            runner.dsInterrupt(envId(attemptId, questionId));
        } catch (Runner.Unavailable ignored) {
            // Nothing to interrupt if the runner is away.
        }
    }

    // ------------------------------------------------------------------ sql

    /** A lab database belongs to one student's one question in one attempt. */
    static String envId(String attemptId, String questionId) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest((attemptId + ":" + questionId).getBytes(StandardCharsets.UTF_8));
            return "e" + HexFormat.of().formatHex(d).substring(0, 40);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Which lab database a question uses. Questions that only read, and share the same data,
     * share one database for that student's attempt: a test with ten questions on one dataset
     * then needs one copy per student, not ten. A question that may change data keeps its own.
     */
    static String sqlEnv(String attemptId, String questionId, String mode, String setup) {
        return "write".equals(mode) ? envId(attemptId, questionId) : envId(attemptId, "data:" + (setup == null ? 0 : setup.hashCode()) + ":" + (setup == null ? 0 : setup.length()));
    }

    public Map<String, Object> runSql(User student, String attemptId, String lease, String questionId, String sql, boolean reset) {
        Attempt a = attemptService.requireWritable(student, attemptId, lease);
        Paper.FrozenQuestion q = question(a, questionId, "SQL");
        Paper.Key key = attemptService.keysOf(a).get(q.id());
        if (key == null || key.sql() == null || key.sql().fixtures() == null || key.sql().fixtures().isEmpty()) {
            throw new PortalProblem(HttpStatus.CONFLICT, "NO_LAB", "This question has no lab database. Tell your instructor.");
        }
        String mode = q.body().sql() == null || q.body().sql().mode() == null ? "read" : q.body().sql().mode();
        String setup = key.sql().fixtures().get(0).setup();
        String env = sqlEnv(attemptId, questionId, mode, setup);
        if (reset && (sql == null || sql.isBlank())) {
            withPlace(() -> { runner.sqlReset(env); return null; });
            return obj("ok", true, "reset", true);
        }
        Runner.SqlResult r = withPlace(() -> runner.sqlRun(env, setup, sql, mode, 200, reset));
        Map<String, Object> out = obj("ok", r.ok(), "columns", r.columns(), "rows", r.rows(), "rowCount", r.rowCount(),
                "truncated", Boolean.TRUE.equals(r.truncated()), "command", r.command(), "timeMs", r.timeMs(), "mode", mode);
        if (r.error() != null) {
            int[] where = lineAndColumn(sql, r.error().position());
            out.put("error", obj("message", r.error().message(), "detail", r.error().detail(), "hint", r.error().hint(),
                    "line", where == null ? null : where[0], "column", where == null ? null : where[1]));
        }
        return out;
    }

    /** PostgreSQL reports a character position; a student needs a line and a column. */
    static int[] lineAndColumn(String sql, Integer position) {
        if (sql == null || position == null || position < 1) return null;
        int line = 1, column = 1;
        for (int i = 0; i < Math.min(position - 1, sql.length()); i++) {
            if (sql.charAt(i) == '\n') { line++; column = 1; } else column++;
        }
        return new int[]{line, column};
    }

    /** Closes whatever labs an attempt left open. Best effort: the runner also clears idle ones itself. */
    public void cleanUp(Attempt a) {
        Map<String, Paper.Key> keys = attemptService.keysOf(a);
        java.util.Set<String> closed = new java.util.HashSet<>();
        for (Paper.FrozenQuestion q : attemptService.frozenOf(a).allQuestions()) {
            try {
                if ("SQL".equals(q.type())) {
                    Paper.Key key = keys.get(q.id());
                    String mode = q.body().sql() == null || q.body().sql().mode() == null ? "read" : q.body().sql().mode();
                    String setup = key == null || key.sql() == null || key.sql().fixtures() == null || key.sql().fixtures().isEmpty()
                            ? null : key.sql().fixtures().get(0).setup();
                    String env = sqlEnv(a.getId(), q.id(), mode, setup);
                    if (closed.add(env)) runner.sqlReset(env);
                }
                if ("DATA_SCIENCE".equals(q.type())) runner.dsClose(envId(a.getId(), q.id()));
            } catch (RuntimeException ignored) {
                // The runner sweeps idle labs after twenty minutes.
            }
        }
    }
}
