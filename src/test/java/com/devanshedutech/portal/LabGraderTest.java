package com.devanshedutech.portal;

import com.devanshedutech.portal.model.Paper;
import com.devanshedutech.portal.runner.Runner;
import com.devanshedutech.portal.service.CodeGrader;
import com.devanshedutech.portal.service.SqlGrader;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** How code and SQL are marked, as worked examples with no runner involved. */
class LabGraderTest {

    // ------------------------------------------------------------------ code

    private static Paper.CodeKey key(String compare, Double tolerance, Paper.TestCase... tests) {
        return new Paper.CodeKey(List.of(tests), compare, tolerance, null, null);
    }

    private static Runner.CodeResult ran(Runner.CaseResult... cases) {
        return new Runner.CodeResult("OK", null, null, List.of(cases), 1200L);
    }

    private static Runner.CaseResult ok(String id, String stdout) {
        return new Runner.CaseResult(id, "OK", stdout, "", 0, 12);
    }

    @Test
    @DisplayName("code: marks follow the weight of the cases passed; private cases reveal nothing")
    void weightedCases() {
        var key = key("EXACT", null,
                new Paper.TestCase("s1", "2 3", "5", 1.0, true, null),
                new Paper.TestCase("h1", "10 20", "30", 1.0, false, "Large numbers"),
                new Paper.TestCase("h2", "-1 1", "0", 2.0, false, "Large numbers"));
        var report = CodeGrader.grade(key, ran(ok("s1", "5\n"), ok("h1", "30"), ok("h2", "1")));
        assertEquals(0.5, report.fraction(), "2 of 4 weight");
        assertEquals(2, report.passed());
        var sample = report.cases().get(0);
        assertEquals("2 3", sample.input());
        assertEquals("5\n", sample.actual());
        var hidden = report.cases().get(2);
        assertEquals("WRONG", hidden.outcome());
        assertNull(hidden.input(), "a private input is never reported");
        assertNull(hidden.expected());
        assertNull(hidden.actual());
        assertEquals(List.of(new CodeGrader.GroupReport("Sample tests", 1, 1), new CodeGrader.GroupReport("Large numbers", 1, 2)), report.groups());
    }

    @Test
    @DisplayName("code: a timeout, a crash and a missing result each fail only their own case")
    void failures() {
        var key = key("EXACT", null,
                new Paper.TestCase("a", "1", "1", null, true, null),
                new Paper.TestCase("b", "2", "2", null, false, null),
                new Paper.TestCase("c", "3", "3", null, false, null),
                new Paper.TestCase("d", "4", "4", null, false, null));
        var report = CodeGrader.grade(key, ran(ok("a", "1"),
                new Runner.CaseResult("b", "TIMEOUT", "", "", 137, 2000),
                new Runner.CaseResult("c", "RUNTIME_ERROR", "3", "ZeroDivisionError", 1, 10)));
        assertEquals(List.of("PASSED", "TIMEOUT", "RUNTIME_ERROR", "NOT_RUN"), report.cases().stream().map(CodeGrader.CaseReport::outcome).toList());
        assertEquals(0.25, report.fraction());
        // Printing the right answer and then crashing is not a pass.
        assertEquals("RUNTIME_ERROR", report.cases().get(2).outcome());
    }

    @Test
    @DisplayName("code: a program that does not compile scores nothing and says why")
    void compileError() {
        var key = key("EXACT", null, new Paper.TestCase("a", "1", "1", null, true, null));
        var report = CodeGrader.grade(key, new Runner.CodeResult("COMPILE_ERROR", null, new Runner.Compile("main.c:3: error: expected ';'"), List.of(), null));
        assertEquals(0, report.fraction());
        assertTrue(report.compileError().contains("expected ';'"));
        assertEquals("NOT_RUN", report.cases().get(0).outcome());
    }

    @Test
    @DisplayName("code: exact, token and numeric comparison")
    void comparison() {
        assertTrue(CodeGrader.matches("1 2\n3", "1 2  \n3\n\n", "EXACT", null), "trailing spaces and blank lines are ignored");
        assertFalse(CodeGrader.matches("1 2\n3", "1 2 3", "EXACT", null));
        assertTrue(CodeGrader.matches("1 2\n3", "1  2 3", "TOKENS", null));
        assertFalse(CodeGrader.matches("3.14159", "3.1416", "TOKENS", null));
        assertTrue(CodeGrader.matches("3.14159", "3.1416", "NUMERIC", 0.001));
        assertFalse(CodeGrader.matches("3.14159", "3.15", "NUMERIC", 0.001));
        assertFalse(CodeGrader.matches("yes 1", "no 1", "NUMERIC", 0.5), "words must still match");
        assertFalse(CodeGrader.matches("1 2", "1", "TOKENS", null));
    }

    // ------------------------------------------------------------------ sql

    private static Runner.SqlResult result(List<Runner.SqlColumn> columns, List<List<String>> rows) {
        return new Runner.SqlResult(true, columns, rows, rows.size(), false, "SELECT", 3, null, null);
    }

    private static Runner.SqlColumn col(String name, String type) { return new Runner.SqlColumn(name, type); }

    private static final Paper.SqlKey DEFAULT = new Paper.SqlKey(null, "select", false, false, null, null);
    private static final Paper.SqlKey ORDERED = new Paper.SqlKey(null, "select", true, false, null, null);
    private static final Paper.SqlKey NAMED = new Paper.SqlKey(null, "select", false, true, null, null);

    @Test
    @DisplayName("sql: the same rows in another order match, unless the question says order matters")
    void order() {
        var cols = List.of(col("name", "text"), col("total", "numeric"));
        var reference = result(cols, List.of(List.of("Asha", "120.50"), List.of("Bala", "80.00")));
        var shuffled = result(cols, List.of(List.of("Bala", "80.00"), List.of("Asha", "120.50")));
        assertTrue(SqlGrader.compare(shuffled, reference, DEFAULT).match());
        var strict = SqlGrader.compare(shuffled, reference, ORDERED);
        assertEquals("DIFFERENT", strict.outcome());
        assertTrue(strict.reason().contains("order"));
    }

    @Test
    @DisplayName("sql: duplicate rows must appear the same number of times")
    void duplicates() {
        var cols = List.of(col("amount", "integer"));
        var reference = result(cols, List.of(List.of("100"), List.of("100"), List.of("250")));
        assertTrue(SqlGrader.compare(result(cols, List.of(List.of("250"), List.of("100"), List.of("100"))), reference, DEFAULT).match());
        assertFalse(SqlGrader.compare(result(cols, List.of(List.of("100"), List.of("250"), List.of("250"))), reference, DEFAULT).match(),
                "same count of rows, wrong multiset");
        assertFalse(SqlGrader.compare(result(cols, List.of(List.of("100"), List.of("250"))), reference, DEFAULT).match(), "DISTINCT where it was not asked for");
    }

    @Test
    @DisplayName("sql: NULL equals NULL and is not an empty string")
    void nulls() {
        var cols = List.of(col("name", "text"), col("total", "numeric"));
        var reference = result(cols, List.of(Arrays.asList("Chitra", null)));
        assertTrue(SqlGrader.compare(result(cols, List.of(Arrays.asList("Chitra", null))), reference, DEFAULT).match());
        assertFalse(SqlGrader.compare(result(cols, List.of(List.of("Chitra", "0"))), reference, DEFAULT).match(), "COALESCE to 0 is a different answer");
        var textCols = List.of(col("note", "text"));
        assertFalse(SqlGrader.compare(result(textCols, List.of(List.of(""))), result(textCols, List.of(Arrays.asList((String) null))), DEFAULT).match());
    }

    @Test
    @DisplayName("sql: numbers compare as numbers across integer and numeric types")
    void numericPrecision() {
        var reference = result(List.of(col("total", "numeric")), List.of(List.of("120.50"), List.of("80.00")));
        var asDouble = result(List.of(col("total", "double precision")), List.of(List.of("120.5"), List.of("80")));
        assertTrue(SqlGrader.compare(asDouble, reference, DEFAULT).match());
        var asInt = result(List.of(col("total", "bigint")), List.of(List.of("120"), List.of("80")));
        assertFalse(SqlGrader.compare(asInt, reference, DEFAULT).match(), "120 is not 120.5");
        var twoPlaces = new Paper.SqlKey(null, "select", false, false, 2, null);
        var avg = result(List.of(col("avg", "numeric")), List.of(List.of("33.3333333333333333")));
        assertTrue(SqlGrader.compare(result(List.of(col("avg", "numeric")), List.of(List.of("33.33"))), avg, twoPlaces).match());
        // A number written in a text column is text, not a number.
        var text = result(List.of(col("code", "text")), List.of(List.of("010")));
        assertFalse(SqlGrader.compare(result(List.of(col("code", "text")), List.of(List.of("10"))), text, DEFAULT).match());
    }

    @Test
    @DisplayName("sql: column names are checked only when the question asks; column count always is")
    void columns() {
        var reference = result(List.of(col("customer", "text"), col("orders", "bigint")), List.of(List.of("Asha", "2")));
        var renamed = result(List.of(col("name", "text"), col("count", "bigint")), List.of(List.of("Asha", "2")));
        assertTrue(SqlGrader.compare(renamed, reference, DEFAULT).match());
        assertEquals("DIFFERENT", SqlGrader.compare(renamed, reference, NAMED).outcome());
        var extra = result(List.of(col("customer", "text"), col("orders", "bigint"), col("id", "integer")), List.of(List.of("Asha", "2", "1")));
        assertTrue(SqlGrader.compare(extra, reference, DEFAULT).reason().contains("2 columns"));
    }

    @Test
    @DisplayName("sql: an error is the student's; a failed reference or a cut-off result is nobody's and goes to a person")
    void undecided() {
        var good = result(List.of(col("n", "integer")), List.of(List.of("1")));
        var failed = new Runner.SqlResult(false, null, null, null, null, null, 2,
                new Runner.SqlError("column \"nme\" does not exist", null, null, 8, "42703"), null);
        assertEquals("ERROR", SqlGrader.compare(failed, good, DEFAULT).outcome());
        assertEquals("UNDECIDED", SqlGrader.compare(good, failed, DEFAULT).outcome());
        var cut = new Runner.SqlResult(true, List.of(col("n", "integer")), List.of(List.of("1")), 1, true, "SELECT", 3, null, null);
        assertEquals("UNDECIDED", SqlGrader.compare(cut, good, DEFAULT).outcome(), "a preview limit must never decide a grade");
    }

    @Test
    @DisplayName("sql: a write exercise is judged on the state it leaves, not on what it printed")
    void writeExercise() {
        var state = result(List.of(col("id", "integer"), col("status", "text")), List.of(List.of("1", "shipped"), List.of("2", "pending")));
        var same = result(List.of(col("id", "integer"), col("status", "text")), List.of(List.of("2", "pending"), List.of("1", "shipped")));
        var other = result(List.of(col("id", "integer"), col("status", "text")), List.of(List.of("1", "shipped"), List.of("2", "shipped")));
        var reference = new Runner.SqlResult(true, null, null, null, null, "UPDATE 1", 1, null, state);
        assertTrue(SqlGrader.compare(new Runner.SqlResult(true, null, null, null, null, "UPDATE 1", 1, null, same), reference, DEFAULT).match());
        assertFalse(SqlGrader.compare(new Runner.SqlResult(true, null, null, null, null, "UPDATE 2", 1, null, other), reference, DEFAULT).match());
    }
}
