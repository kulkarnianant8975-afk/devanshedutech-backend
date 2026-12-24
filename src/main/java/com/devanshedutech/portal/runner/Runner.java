package com.devanshedutech.portal.runner;

import com.devanshedutech.portal.model.Paper;

import java.util.List;
import java.util.Map;

/**
 * The isolated service that executes students' code, SQL and notebooks.
 *
 * <p>An interface so the rest of the portal can be tested without Docker, and so that "the
 * runner is not set up" is an ordinary, visible state rather than an exception from deep in
 * a grading job. Nothing behind this interface ever receives an expected output, a hidden
 * answer or a private label.</p>
 */
public interface Runner {

    /** Thrown when the runner cannot be reached or refuses a job. Never means "the student was wrong". */
    class Unavailable extends RuntimeException {
        public Unavailable(String message) { super(message); }
    }

    record Health(boolean configured, boolean reachable, List<String> languages, boolean sql, boolean ds,
                  List<String> problems) {

        public static Health off(String why) {
            return new Health(false, false, List.of(), false, false, List.of(why));
        }
    }

    record CaseInput(String id, String stdin) {}

    /** @param status OK, RUNTIME_ERROR, TIMEOUT, MEMORY or OUTPUT_LIMIT */
    record CaseResult(String id, String status, String stdout, String stderr, Integer exitCode, Integer timeMs) {}

    record Compile(String stderr) {}

    /** @param status OK, COMPILE_ERROR, UNSUPPORTED or ERROR */
    record CodeResult(String status, String message, Compile compile, List<CaseResult> cases, Long memoryKb) {}

    record SqlColumn(String name, String type) {}

    record SqlError(String message, String detail, String hint, Integer position, String sqlstate) {}

    /** {@code state} is set only for a graded write exercise: the result of the check query. */
    record SqlResult(boolean ok, List<SqlColumn> columns, List<List<String>> rows, Integer rowCount, Boolean truncated,
                     String command, Integer timeMs, SqlError error, SqlResult state) {}

    record SqlGradeEntry(String fixtureId, SqlResult student, SqlResult reference) {}

    record Describe(boolean ok, List<Paper.TableInfo> tables, SqlError error) {}

    /** One thing a notebook cell produced: text, a table or a chart. */
    record DsOutput(String type, String text, Boolean stderr, List<String> columns, List<List<Object>> rows,
                    List<Integer> shape, Boolean truncated, String png) {}

    record DsReply(boolean ok, String error, Boolean gone, List<DsOutput> outputs) {}

    record DsCell(Boolean ok, String error) {}

    record DsCollected(boolean ok, String error, List<List<Object>> rows) {}

    record DsRerun(boolean ok, String error, List<DsCell> cells, DsCollected collected) {}

    Health health();

    CodeResult code(String language, String source, List<CaseInput> cases, int timeMs, int memoryMb);

    SqlResult sqlRun(String env, String setup, String sql, String mode, int maxRows, boolean reset);

    void sqlReset(String env);

    List<SqlGradeEntry> sqlGrade(List<Paper.Fixture> fixtures, String mode, String student, String reference,
                                 String check, int maxRows);

    Describe sqlDescribe(String setup);

    DsReply dsOpen(String session, Map<String, String> files, String preload);

    DsReply dsExec(String session, String code, int timeoutSeconds);

    void dsInterrupt(String session);

    void dsClose(String session);

    DsRerun dsRerun(Map<String, String> files, String preload, List<String> cells, String collect, int timeoutSeconds);
}
