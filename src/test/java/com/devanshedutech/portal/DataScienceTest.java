package com.devanshedutech.portal;

import com.devanshedutech.portal.model.Dataset;
import com.devanshedutech.portal.model.Paper;
import com.devanshedutech.portal.repo.DatasetRepository;
import com.devanshedutech.portal.runner.Runner;
import com.devanshedutech.portal.service.Csv;
import com.devanshedutech.portal.service.DataScience;
import com.devanshedutech.portal.service.Datasets;
import com.devanshedutech.portal.service.Json;
import com.devanshedutech.portal.service.Metrics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Datasets, metrics and the scoring of predictions, with no runner involved. */
class DataScienceTest {

    private Datasets datasets;
    private DataScience science;
    private Dataset saved;

    @BeforeEach
    void setUp() {
        DatasetRepository repo = mock(DatasetRepository.class);
        when(repo.save(any())).thenAnswer(inv -> { saved = inv.getArgument(0); return saved; });
        when(repo.findByCourseIdAndName(any(), any())).thenReturn(List.of());
        datasets = new Datasets(repo);
        science = new DataScience(mock(Runner.class), datasets);
    }

    private static String studyCsv() {
        StringBuilder csv = new StringBuilder("student,hours,attendance,city,passed\n");
        for (int i = 1; i <= 40; i++) {
            csv.append("S").append(i).append(',').append(i % 10).append(',').append(i % 7 == 0 ? "" : String.valueOf(50 + i)).append(',')
                    .append(i % 3 == 0 ? "\"Nanded, MH\"" : "Parbhani").append(',').append(i % 10 >= 5 ? 1 : 0).append('\n');
        }
        return csv.toString();
    }

    private Dataset create() {
        return datasets.create(new Datasets.Input("c1", "Study hours", "Who passes?", "classification", "passed", "student",
                List.of(new Datasets.Field("hours", "Hours studied per day", "hours")), studyCsv(), 0.25, 42), "staff");
    }

    // ------------------------------------------------------------------ csv

    @Test
    @DisplayName("csv: quoted commas, doubled quotes and newlines inside a field survive a round trip")
    void csvRoundTrip() {
        List<List<String>> rows = List.of(List.of("name", "note"), List.of("Asha", "said \"hi\", left"), List.of("Bala", "line one\nline two"), List.of("", ""));
        assertEquals(rows, Csv.parse(Csv.write(rows)));
        assertEquals(List.of(List.of("a", "b"), List.of("1", "2")), Csv.parse("a,b\r\n1,2\r\n"));
    }

    @Test
    @DisplayName("csv: a cell that would run as a spreadsheet formula is written as text; numbers are left alone")
    void formulaInjection() {
        assertEquals("'=HYPERLINK(\"http://x\")", Csv.safeForSpreadsheet("=HYPERLINK(\"http://x\")"));
        assertEquals("'@SUM(A1)", Csv.safeForSpreadsheet("@SUM(A1)"));
        assertEquals("'+cmd|' /C calc'!A0", Csv.safeForSpreadsheet("+cmd|' /C calc'!A0"));
        assertEquals("'-2+3", Csv.safeForSpreadsheet("-2+3"));
        assertEquals("-12.5", Csv.safeForSpreadsheet("-12.5"));
        assertEquals("Asha", Csv.safeForSpreadsheet("Asha"));
    }

    // ------------------------------------------------------------------ datasets

    @Test
    @DisplayName("a dataset is split with a fixed seed, and the held-back answers are in neither file students get")
    void split() {
        Dataset d = create();
        List<List<String>> train = Csv.parse(d.getTrainCsv()), test = Csv.parse(d.getTestCsv());
        Map<String, String> labels = datasets.labelsOf(d);
        assertEquals(10, labels.size());
        assertEquals(31, train.size(), "header + 30 rows");
        assertEquals(11, test.size(), "header + 10 rows");
        assertEquals(List.of("student", "hours", "attendance", "city"), test.get(0), "the test file has no target column");
        assertTrue(train.get(0).contains("passed"));
        // No test row id appears in the training file, and no label appears in the test file's columns.
        for (List<String> row : test.subList(1, test.size())) {
            assertTrue(labels.containsKey(row.get(0)));
            assertTrue(train.stream().noneMatch(t -> t.get(0).equals(row.get(0))));
        }
        // The same upload always splits the same way.
        Dataset again = create();
        assertEquals(d.getTestCsv(), again.getTestCsv());
        assertFalse(Json.write(Json.read(d.getStats(), Map.class)).contains("\"S1\""), "the summary lists counts, not a row dump");
    }

    @Test
    @DisplayName("a dataset's summary knows numbers from text, counts missing values, and builds chart bins")
    void summary() {
        Dataset d = create();
        Datasets.Stats stats = Json.read(d.getStats(), Datasets.Stats.class);
        assertEquals(30, stats.rows());
        var attendance = stats.fields().stream().filter(f -> f.name().equals("attendance")).findFirst().orElseThrow();
        assertEquals("number", attendance.type());
        assertTrue(attendance.missing() > 0);
        assertEquals(10, attendance.bins().size());
        var city = stats.fields().stream().filter(f -> f.name().equals("city")).findFirst().orElseThrow();
        assertEquals("text", city.type());
        assertEquals(2, city.unique());
        assertTrue(city.bins().stream().anyMatch(b -> b.label().equals("Nanded, MH")));
    }

    @Test
    @DisplayName("the data viewer searches, filters, sorts and pages on the server")
    void paging() {
        Dataset d = create();
        Datasets.Page first = datasets.rows(d, "train", 0, 10, "hours", true, null, null, null);
        assertEquals(10, first.rows().size());
        assertEquals(30, first.total());
        assertEquals("9", first.rows().get(0).get(1), "sorted as numbers, largest first");
        Datasets.Page nanded = datasets.rows(d, "train", 0, 50, null, false, "nanded", null, null);
        assertTrue(nanded.matching() > 0 && nanded.matching() < 30);
        assertTrue(nanded.rows().stream().allMatch(r -> r.get(3).equals("Nanded, MH")));
        Datasets.Page missing = datasets.rows(d, "train", 0, 50, null, false, null, "attendance", "(missing)");
        assertTrue(missing.matching() > 0);
        assertTrue(missing.rows().stream().allMatch(r -> r.get(2).isEmpty()));
        assertEquals("test", datasets.rows(d, "test", 0, 5, null, false, null, null, null).part());
    }

    @Test
    @DisplayName("a bad upload is refused with the reason")
    void badUploads() {
        var noTarget = new Datasets.Input("c1", "X", null, "classification", "grade", null, null, studyCsv(), null, null);
        assertTrue(assertThrows(ResponseStatusException.class, () -> datasets.create(noTarget, "s")).getReason().contains("target column"));
        var ragged = new Datasets.Input("c1", "X", null, "classification", "b", null, null, "a,b\n1,2\n3\n1,2\n1,2\n1,2\n1,2\n1,2\n1,2\n1,2\n", null, null);
        assertTrue(assertThrows(ResponseStatusException.class, () -> datasets.create(ragged, "s")).getReason().contains("Row 3"));
        // With no id column, every row is given one.
        Dataset d = datasets.create(new Datasets.Input("c1", "Y", null, "regression", "y", null, null,
                "x,y\n1,2\n2,4\n3,6\n4,8\n5,10\n6,12\n7,14\n8,16\n9,18\n10,20\n", 0.3, 7), "s");
        assertEquals("row_id", d.getIdColumn());
        assertEquals(List.of("row_id", "x"), Csv.parse(d.getTestCsv()).get(0));
    }

    // ------------------------------------------------------------------ metrics

    @Test
    @DisplayName("metrics match hand-worked values")
    void metrics() {
        List<String> truth = List.of("1", "0", "1", "1", "0", "0");
        List<String> predicted = List.of("1", "0", "0", "1", "1", "0");
        assertEquals(4.0 / 6, Metrics.accuracy(truth, predicted), 1e-9);
        // Positive class 1: TP 2, FP 1, FN 1 -> F1 = 4 / (4 + 1 + 1)
        assertEquals(4.0 / 6, Metrics.f1(truth, predicted), 1e-9);
        // Scores rank every positive above every negative except one pair, with one tie.
        assertEquals(1.0, Metrics.rocAuc(List.of("0", "0", "1", "1"), List.of(0.1, 0.4, 0.6, 0.9)), 1e-9);
        assertEquals(0.75, Metrics.rocAuc(List.of("0", "0", "1", "1"), List.of(0.1, 0.4, 0.35, 0.8)), 1e-9);
        assertEquals(0.875, Metrics.rocAuc(List.of("0", "0", "1", "1"), List.of(0.1, 0.4, 0.4, 0.8)), 1e-9, "a tie counts half");
        List<Double> y = List.of(3.0, -0.5, 2.0, 7.0), p = List.of(2.5, 0.0, 2.0, 8.0);
        assertEquals(0.5, Metrics.mae(y, p), 1e-9);
        assertEquals(Math.sqrt(0.375), Metrics.rmse(y, p), 1e-9);
        assertEquals(0.9486081370449679, Metrics.r2(y, p), 1e-9, "scikit-learn's documented example");
        // Three classes: macro average of per-class F1.
        // a: 1.0 (one right, none wrong). b: 1 right, 1 extra, 1 missed = 0.5. c: none right = 0.
        assertEquals((1.0 + 0.5 + 0.0) / 3, Metrics.f1(List.of("a", "b", "c", "b"), List.of("a", "b", "b", "c")), 1e-9);
        assertEquals("1", Metrics.label(1.0));
        assertEquals("1", Metrics.label(" 1 "));
        assertEquals("1", Metrics.label(true));
    }

    // ------------------------------------------------------------------ scoring predictions

    private List<List<Object>> predictAll(Dataset d, java.util.function.Function<String, Object> guess) {
        List<List<Object>> rows = new ArrayList<>();
        for (String id : datasets.labelsOf(d).keySet()) rows.add(java.util.Arrays.asList(id, guess.apply(id)));
        return rows;
    }

    @Test
    @DisplayName("predictions are scored against the private answers by row id")
    void scoring() {
        Dataset d = create();
        Map<String, String> truth = datasets.labelsOf(d);
        var perfect = science.score(d, "accuracy", predictAll(d, truth::get));
        assertTrue(perfect.valid());
        assertEquals(1.0, perfect.score());
        assertEquals(10, perfect.rows());
        // 1.0 and "1" are the same class; row order does not matter.
        List<List<Object>> floats = new ArrayList<>(predictAll(d, id -> Double.parseDouble(truth.get(id))));
        java.util.Collections.reverse(floats);
        assertEquals(1.0, science.score(d, "accuracy", floats).score());
        var allZero = science.score(d, "accuracy", predictAll(d, id -> 0));
        assertEquals(truth.values().stream().filter("0"::equals).count() / 10.0, allZero.score());
    }

    @Test
    @DisplayName("missing, duplicate and unexpected predictions are named, and missing or duplicate ones are not scored")
    void invalidPredictions() {
        Dataset d = create();
        Map<String, String> truth = datasets.labelsOf(d);
        List<List<Object>> all = predictAll(d, truth::get);

        var missing = science.score(d, "accuracy", all.subList(0, 7));
        assertFalse(missing.valid());
        assertNull(missing.score());
        assertTrue(missing.problems().get(0).contains("3 of 10 test rows have no prediction"));

        List<List<Object>> doubled = new ArrayList<>(all);
        doubled.add(all.get(0));
        assertTrue(science.score(d, "accuracy", doubled).problems().get(0).contains("more than once"));
        assertFalse(science.score(d, "accuracy", doubled).valid());

        List<List<Object>> extra = new ArrayList<>(all);
        extra.add(List.of("S1", 1));   // a training row
        extra.add(List.of("nobody", 1));
        var withExtra = science.score(d, "accuracy", extra);
        assertTrue(withExtra.valid(), "extra rows are ignored, not punished");
        assertEquals(1.0, withExtra.score());
        assertTrue(withExtra.problems().stream().anyMatch(p -> p.contains("ignored")));

        var nulls = science.score(d, "accuracy", predictAll(d, id -> id.equals(all.get(0).get(0)) ? null : truth.get(id)));
        assertFalse(nulls.valid(), "a blank prediction is a missing one");
        assertFalse(science.score(d, "roc_auc", predictAll(d, id -> "yes")).valid(), "a score metric needs numbers");
    }

    @Test
    @DisplayName("a data science question says what it lacks")
    void questionProblems() {
        Paper.Body noData = new Paper.Body("p", null, null, null, null, null, null, null, new Paper.DsSpec(null, null, null, null, null, null, null, null, null));
        assertTrue(DataScience.problems(noData, null).get(0).contains("dataset"));
        Paper.Body body = new Paper.Body("p", null, null, null, null, null, null, null,
                new Paper.DsSpec("d1", "passed", "student", "classification", "accuracy", true, true, List.of(), 5));
        assertTrue(DataScience.problems(body, null).stream().anyMatch(p -> p.contains("no marks")));
        Paper.Key upsideDown = new Paper.Key(null, null, null, null, null, null, null, null, null, null, new Paper.DsKey(0.9, 0.5, true));
        assertTrue(DataScience.problems(body, upsideDown).stream().anyMatch(p -> p.contains("higher")));
        assertTrue(DataScience.problems(body, new Paper.Key(null, null, null, null, null, null, null, null, null, null, new Paper.DsKey(0.5, 0.9, true))).isEmpty());
        Paper.Body mismatch = new Paper.Body("p", null, null, null, null, null, null, null,
                new Paper.DsSpec("d1", "y", "id", "regression", "accuracy", true, true, List.of(), 5));
        assertTrue(DataScience.problems(mismatch, null).stream().anyMatch(p -> p.contains("does not fit")));
    }
}
