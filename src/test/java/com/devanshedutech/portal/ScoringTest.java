package com.devanshedutech.portal;

import com.devanshedutech.portal.model.Paper;
import com.devanshedutech.portal.service.Scoring;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** The scoring policy as worked examples. If a rule changes, one of these must change with it. */
class ScoringTest {

    private static Paper.FrozenQuestion q(String type, double marks, double negative, String partial) {
        return new Paper.FrozenQuestion("q", 1, type, "t", "topic", new Paper.Body("p", null, null, null, null, null),
                marks, negative, partial);
    }

    private static Paper.Key choice(String... correct) {
        return new Paper.Key(List.of(correct), null, null, null, null, null, null, null);
    }

    private static Paper.Response pick(String... ids) { return new Paper.Response(List.of(ids), null, null); }
    private static Paper.Response num(String v) { return new Paper.Response(null, v, null); }
    private static Paper.Response text(String v) { return new Paper.Response(null, null, v); }

    @Test
    @DisplayName("single choice: +4 right, -1 wrong, 0 blank")
    void singleChoice() {
        var question = q("SINGLE_CHOICE", 4, 1, null);
        assertEquals(4, Scoring.mark(question, choice("b"), pick("b")).awarded());
        assertEquals(-1, Scoring.mark(question, choice("b"), pick("a")).awarded());
        var blank = Scoring.mark(question, choice("b"), new Paper.Response(List.of(), null, null));
        assertEquals(0, blank.awarded());
        assertFalse(blank.attempted());
    }

    @Test
    @DisplayName("multiple choice without partial credit is all or nothing")
    void multipleAllOrNothing() {
        var question = q("MULTIPLE_CHOICE", 4, 1, "NONE");
        assertEquals(4, Scoring.mark(question, choice("a", "c"), pick("c", "a")).awarded());
        assertEquals(-1, Scoring.mark(question, choice("a", "c"), pick("a")).awarded());
        assertEquals(-1, Scoring.mark(question, choice("a", "c"), pick("a", "b", "c")).awarded());
    }

    @Test
    @DisplayName("multiple choice with partial credit: marks x (right - wrong) / number right")
    void multipleProportional() {
        var question = q("MULTIPLE_CHOICE", 6, 2, "PROPORTIONAL");
        var key = choice("a", "b", "c");
        assertEquals(6, Scoring.mark(question, key, pick("a", "b", "c")).awarded());
        assertEquals(4, Scoring.mark(question, key, pick("a", "b")).awarded(), "2 of 3 right");
        assertEquals(2, Scoring.mark(question, key, pick("a", "b", "d")).awarded(), "2 right, 1 wrong");
        assertEquals(-2, Scoring.mark(question, key, pick("a", "d")).awarded(), "cancels out, so the penalty applies");
        assertEquals(-2, Scoring.mark(question, key, pick("d")).awarded());
    }

    @Test
    @DisplayName("numeric answers are right within the tolerance, inclusive")
    void numeric() {
        var question = q("NUMERIC", 2, 0.5, null);
        var key = new Paper.Key(null, 3.14, 0.01, null, null, null, null, null);
        assertEquals(2, Scoring.mark(question, key, num("3.15")).awarded());
        assertEquals(2, Scoring.mark(question, key, num(" 3.13 ")).awarded());
        assertEquals(-0.5, Scoring.mark(question, key, num("3.16")).awarded());
        assertEquals(-0.5, Scoring.mark(question, key, num("pi")).awarded());
        var thousands = new Paper.Key(null, 12500.0, 0.0, null, null, null, null, null);
        assertEquals(2, Scoring.mark(question, thousands, num("12,500")).awarded());
    }

    @Test
    @DisplayName("output prediction ignores trailing spaces and line endings, not case")
    void outputPrediction() {
        var question = q("OUTPUT_PREDICTION", 3, 1, null);
        var key = new Paper.Key(null, null, null, List.of("Hello\nWorld"), null, null, null, null);
        assertEquals(3, Scoring.mark(question, key, text("Hello  \r\nWorld\n")).awarded());
        assertEquals(-1, Scoring.mark(question, key, text("hello\nworld")).awarded());
    }

    @Test
    @DisplayName("short answer ignores case and spacing; a miss costs nothing")
    void shortAnswer() {
        var question = q("SHORT_ANSWER", 2, 1, null);
        var key = new Paper.Key(null, null, null, List.of("Primary Key", "PK"), null, null, null, null);
        assertEquals(2, Scoring.mark(question, key, text("  primary   key ")).awarded());
        assertEquals(2, Scoring.mark(question, key, text("pk")).awarded());
        var miss = Scoring.mark(question, key, text("unique key"));
        assertEquals(0, miss.awarded());
        assertEquals(Scoring.AUTO, miss.grading());
    }

    @Test
    @DisplayName("manual questions and questions with no key wait for a person, never an automatic zero")
    void manual() {
        var debugging = Scoring.mark(q("DEBUGGING", 5, 0, null), null, text("the loop is off by one"));
        assertEquals(Scoring.NEEDS_REVIEW, debugging.grading());
        assertNull(debugging.correct());
        var noKey = Scoring.mark(q("SINGLE_CHOICE", 4, 1, null), null, pick("a"));
        assertEquals(Scoring.NEEDS_REVIEW, noKey.grading());
        var shortNoKey = Scoring.mark(q("SHORT_ANSWER", 2, 0, null),
                new Paper.Key(null, null, null, List.of(), null, null, null, null), text("anything"));
        assertEquals(Scoring.NEEDS_REVIEW, shortNoKey.grading());
        // A blank manual answer has nothing to review.
        assertEquals(Scoring.AUTO, Scoring.mark(q("MANUAL", 5, 0, null), null, text("  ")).grading());
    }

    @Test
    @DisplayName("worked total: 4 - 1 + 2.67 of 14 is 5.67, 40.5 percent, pass at 40")
    void total() {
        var marks = List.of(
                new Scoring.Mark(4, 4, Scoring.AUTO, true, true),
                new Scoring.Mark(-1, 4, Scoring.AUTO, false, true),
                new Scoring.Mark(Scoring.round(4 * 2.0 / 3), 4, Scoring.AUTO, false, true),
                new Scoring.Mark(0, 2, Scoring.AUTO, false, false));
        var total = Scoring.total(marks, 40, true);
        assertEquals(5.67, total.score());
        assertEquals(14, total.max());
        assertEquals(40.5, total.percent());
        assertEquals(Boolean.TRUE, total.passed());
    }

    @Test
    @DisplayName("a total below zero becomes zero unless the test says otherwise, and pass waits for review")
    void floorAndPending() {
        var negative = List.of(new Scoring.Mark(-1, 4, Scoring.AUTO, false, true),
                new Scoring.Mark(-1, 4, Scoring.AUTO, false, true));
        assertEquals(0, Scoring.total(negative, 40, true).score());
        assertEquals(-2, Scoring.total(negative, 40, false).score());
        var pending = List.of(new Scoring.Mark(4, 4, Scoring.AUTO, true, true),
                new Scoring.Mark(0, 6, Scoring.NEEDS_REVIEW, null, true));
        var total = Scoring.total(pending, 40, true);
        assertTrue(total.pendingReview());
        assertNull(total.passed());
    }

    @Test
    @DisplayName("rounding is half-up to two decimals")
    void rounding() {
        assertEquals(1.34, Scoring.round(1.335));
        assertEquals(2.67, Scoring.round(8.0 / 3));
        assertEquals(-0.33, Scoring.round(-1.0 / 3));
    }
}
