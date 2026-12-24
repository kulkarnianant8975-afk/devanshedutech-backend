package com.devanshedutech.portal.service;

import com.devanshedutech.portal.model.Kinds;
import com.devanshedutech.portal.model.Paper;
import com.devanshedutech.portal.runner.Runner;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Grades one code or SQL answer by running it. Knows nothing of attempts or the database:
 * it takes the frozen question, its key and the answer, and returns marks with feedback.
 *
 * <p>Throws {@link Runner.Unavailable} when the runner cannot do the work. Callers treat that
 * as "try again later", never as a wrong answer.</p>
 */
@Service
public class LabGrading {

    private final Runner runner;
    private final DataScience dataScience;

    public LabGrading(Runner runner, DataScience dataScience) {
        this.runner = runner;
        this.dataScience = dataScience;
    }

    /** @param grading AUTO or NEEDS_REVIEW */
    public record Graded(double awarded, String grading, String feedback) {}

    public static String fingerprint(Paper.Response r) {
        try {
            String body = r == null ? "" : String.valueOf(r.language()) + "\u0000" + r.text() + "\u0000" + (r.cells() == null ? "" : String.join("\u0001", r.cells()));
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public Graded grade(Paper.FrozenQuestion q, Paper.Key key, Paper.Response response) {
        if (response == null || response.isBlank()) return new Graded(0, Scoring.AUTO, null);
        switch (q.type()) {
            case "CODING": return gradeCode(q, key, response);
            case "SQL": return gradeSql(q, key, response);
            case "DATA_SCIENCE": return dataScience.grade(q, key, response);
            default: return new Graded(0, Scoring.NEEDS_REVIEW, null);
        }
    }

    // ------------------------------------------------------------------ code

    public CodeGrader.Report runTests(Paper.FrozenQuestion q, Paper.Key key, String language, String source, boolean visibleOnly) {
        Paper.CodeKey code = key == null ? null : key.code();
        List<Paper.TestCase> tests = code == null || code.tests() == null ? List.of() : code.tests();
        if (visibleOnly) tests = tests.stream().filter(t -> Boolean.TRUE.equals(t.visible())).toList();
        Paper.CodeSpec spec = q.body().code();
        List<Runner.CaseInput> inputs = tests.stream().map(t -> new Runner.CaseInput(t.id(), t.input() == null ? "" : t.input())).toList();
        Runner.CodeResult result = runner.code(language, source, inputs, timeLimit(spec), memory(spec));
        if ("UNSUPPORTED".equals(result.status()) || "ERROR".equals(result.status())) {
            throw new Runner.Unavailable(result.message() == null ? "That language cannot run right now." : result.message());
        }
        Paper.CodeKey scoped = new Paper.CodeKey(tests, code == null ? null : code.compare(), code == null ? null : code.tolerance(), null, null);
        return CodeGrader.grade(scoped, result);
    }

    private Graded gradeCode(Paper.FrozenQuestion q, Paper.Key key, Paper.Response r) {
        if (key == null || key.code() == null || key.code().tests() == null || key.code().tests().isEmpty()) {
            return new Graded(0, Scoring.NEEDS_REVIEW, null);
        }
        Paper.CodeSpec spec = q.body().code();
        String language = r.language();
        if (language == null || spec == null || spec.languages() == null || !spec.languages().contains(language)) {
            return new Graded(0, Scoring.AUTO, Json.write(Map.of("kind", "CODE", "status", "COMPILE_ERROR",
                    "compileError", "Choose one of the languages allowed for this question.")));
        }
        CodeGrader.Report report = runTests(q, key, language, r.text(), false);
        Map<String, Object> feedback = new LinkedHashMap<>();
        feedback.put("kind", "CODE");
        feedback.put("language", language);
        feedback.put("status", report.status());
        feedback.put("compileError", report.compileError());
        feedback.put("passed", report.passed());
        feedback.put("total", report.total());
        feedback.put("groups", report.groups());
        feedback.put("cases", report.cases());
        feedback.put("memoryKb", report.memoryKb());
        return new Graded(Scoring.round(q.marks() * report.fraction()), Scoring.AUTO, Json.write(feedback));
    }

    public static int timeLimit(Paper.CodeSpec spec) {
        return spec == null || spec.timeLimitMs() == null ? 2000 : Math.max(200, Math.min(spec.timeLimitMs(), 10_000));
    }

    public static int memory(Paper.CodeSpec spec) {
        return spec == null || spec.memoryMb() == null ? 256 : Math.max(64, Math.min(spec.memoryMb(), 512));
    }

    // ------------------------------------------------------------------ sql

    public record FixtureVerdict(String fixture, boolean sample, String outcome, String reason) {}

    public List<FixtureVerdict> judgeSql(Paper.FrozenQuestion q, Paper.SqlKey sql, String studentSql) {
        String mode = q.body().sql() == null || q.body().sql().mode() == null ? "read" : q.body().sql().mode();
        List<Runner.SqlGradeEntry> entries = runner.sqlGrade(sql.fixtures(), mode, studentSql, sql.reference(), sql.check(), 5000);
        List<FixtureVerdict> out = new ArrayList<>();
        for (int i = 0; i < sql.fixtures().size(); i++) {
            Paper.Fixture f = sql.fixtures().get(i);
            Runner.SqlGradeEntry e = entries.stream().filter(x -> f.id().equals(x.fixtureId())).findFirst().orElse(null);
            SqlGrader.Verdict v = e == null ? new SqlGrader.Verdict("UNDECIDED", "This data set was not run.")
                    : SqlGrader.compare(e.student(), e.reference(), sql);
            boolean sample = i == 0;
            // On hidden data the student learns only whether it held up, never what the data was.
            String reason = sample || "ERROR".equals(v.outcome()) ? v.reason()
                    : v.match() ? null : "The query gives a different answer on other data.";
            out.add(new FixtureVerdict(sample ? "Sample data" : "Hidden data " + i, sample, v.outcome(), reason));
        }
        return out;
    }

    private Graded gradeSql(Paper.FrozenQuestion q, Paper.Key key, Paper.Response r) {
        Paper.SqlKey sql = key == null ? null : key.sql();
        if (sql == null || sql.fixtures() == null || sql.fixtures().isEmpty() || sql.reference() == null) {
            return new Graded(0, Scoring.NEEDS_REVIEW, null);
        }
        List<FixtureVerdict> verdicts = judgeSql(q, sql, r.text());
        boolean wrong = verdicts.stream().anyMatch(v -> "DIFFERENT".equals(v.outcome()) || "ERROR".equals(v.outcome()));
        boolean undecided = verdicts.stream().anyMatch(v -> "UNDECIDED".equals(v.outcome()));
        long matched = verdicts.stream().filter(v -> "MATCH".equals(v.outcome())).count();
        String feedback = Json.write(Map.of("kind", "SQL", "passed", matched, "total", verdicts.size(), "fixtures", verdicts));
        // Right on the sample but wrong elsewhere is wrong: the query has to be correct, not lucky.
        if (wrong) return new Graded(0, Scoring.AUTO, feedback);
        if (undecided) return new Graded(0, Scoring.NEEDS_REVIEW, feedback);
        return new Graded(q.marks(), Scoring.AUTO, feedback);
    }

    public boolean isLab(String type) {
        return Kinds.LAB_TYPES.contains(type);
    }
}
