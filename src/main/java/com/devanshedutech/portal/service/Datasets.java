package com.devanshedutech.portal.service;

import com.devanshedutech.portal.model.Dataset;
import com.devanshedutech.portal.repo.DatasetRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

/** Datasets for the data science studio: making a version, describing it, and paging through it. */
@Service
public class Datasets {

    static final int MAX_BYTES = 3_000_000;
    static final int MAX_COLUMNS = 60;

    private final DatasetRepository repo;

    public Datasets(DatasetRepository repo) {
        this.repo = repo;
    }

    public record Field(String column, String meaning, String unit) {}

    public record Bin(String label, int count) {}

    /** What the Summary tab shows for one column. Numeric fields are null for a text column. */
    public record ColumnStats(String name, String type, int missing, int unique, Double min, Double max, Double mean,
                              Double std, Double median, List<Bin> bins) {}

    public record Stats(int rows, int columns, List<ColumnStats> fields) {}

    public record Input(String courseId, String name, String description, String task, String targetColumn,
                        String idColumn, List<Field> dictionary, String csv, Double testFraction, Integer seed) {}

    /**
     * Splits an uploaded table into training rows and held-back test rows, with a fixed seed so
     * the same upload always splits the same way. The test rows' answers are stored apart.
     */
    @Transactional
    public Dataset create(Input in, String actorId) {
        if (in.name() == null || in.name().isBlank()) throw bad("Give the dataset a name.");
        if (in.csv() == null || in.csv().isBlank()) throw bad("Paste or upload the CSV.");
        if (in.csv().length() > MAX_BYTES) throw bad("The CSV is larger than 3 MB. Use a sample of the data.");
        String task = in.task() == null ? "classification" : in.task().toLowerCase(Locale.ROOT);
        if (!List.of("classification", "regression", "clustering").contains(task)) throw bad("The task is classification, regression or clustering.");

        List<List<String>> rows = Csv.parse(in.csv());
        if (rows.size() < 9) throw bad("The CSV needs a header row and at least 8 rows of data.");
        List<String> header = new ArrayList<>(rows.get(0).stream().map(String::trim).toList());
        if (header.size() > MAX_COLUMNS) throw bad("The CSV has more than " + MAX_COLUMNS + " columns.");
        if (header.stream().anyMatch(String::isBlank) || header.stream().distinct().count() != header.size()) {
            throw bad("Every column needs its own name in the first row.");
        }
        List<List<String>> data = new ArrayList<>();
        for (int i = 1; i < rows.size(); i++) {
            if (rows.get(i).size() != header.size()) throw bad("Row " + (i + 1) + " has " + rows.get(i).size() + " values; the header has " + header.size() + ".");
            data.add(new ArrayList<>(rows.get(i)));
        }

        String target = in.targetColumn() == null || in.targetColumn().isBlank() ? null : in.targetColumn().trim();
        if (!"clustering".equals(task)) {
            if (target == null || !header.contains(target)) throw bad("Choose the target column: the one students predict.");
        } else target = null;
        String idColumn = in.idColumn() == null || in.idColumn().isBlank() ? null : in.idColumn().trim();
        if (idColumn != null && !header.contains(idColumn)) throw bad("The id column is not in the CSV.");
        if (idColumn == null) {
            // Predictions are matched to answers by row id, so every row gets one.
            idColumn = header.contains("row_id") ? "row_id_" : "row_id";
            header.add(0, idColumn);
            for (int i = 0; i < data.size(); i++) data.get(i).add(0, String.valueOf(i + 1));
        }
        int idIndex = header.indexOf(idColumn);
        if (data.stream().map(r -> r.get(idIndex)).distinct().count() != data.size()) throw bad("The id column has repeated values.");

        int seed = in.seed() == null ? 42 : in.seed();
        double fraction = in.testFraction() == null ? 0.25 : Math.max(0.1, Math.min(0.5, in.testFraction()));
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < data.size(); i++) order.add(i);
        Collections.shuffle(order, new Random(seed));
        int testSize = target == null ? 0 : Math.max(2, (int) Math.round(data.size() * fraction));
        java.util.Set<Integer> testRows = new java.util.HashSet<>(order.subList(0, testSize));

        int targetIndex = target == null ? -1 : header.indexOf(target);
        List<List<String>> train = new ArrayList<>(), test = new ArrayList<>();
        train.add(header);
        List<String> testHeader = new ArrayList<>(header);
        if (targetIndex >= 0) testHeader.remove(targetIndex);
        test.add(testHeader);
        Map<String, String> labels = new LinkedHashMap<>();
        for (int i = 0; i < data.size(); i++) {
            List<String> row = data.get(i);
            if (!testRows.contains(i)) { train.add(row); continue; }
            if (Csv.isMissing(row.get(targetIndex))) { train.add(row); continue; }   // nothing to score it against
            labels.put(row.get(idIndex), row.get(targetIndex));
            List<String> features = new ArrayList<>(row);
            features.remove(targetIndex);
            test.add(features);
        }

        int version = repo.findByCourseIdAndName(in.courseId(), in.name().trim()).stream().mapToInt(Dataset::getVersion).max().orElse(0) + 1;
        return repo.save(Dataset.builder().id(UUID.randomUUID().toString()).courseId(in.courseId()).name(in.name().trim())
                .version(version).description(in.description()).task(task).targetColumn(target).idColumn(idColumn)
                .dictionary(Json.write(in.dictionary() == null ? List.of() : in.dictionary()))
                .trainCsv(Csv.write(train)).testCsv(Csv.write(test)).labels(Json.write(labels))
                .stats(Json.write(stats(train))).seed(seed).createdById(actorId).createdAt(Instant.now()).build());
    }

    public Dataset require(String id) {
        return repo.findById(id == null ? "" : id).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "That dataset no longer exists."));
    }

    @SuppressWarnings("unchecked")
    public Map<String, String> labelsOf(Dataset d) {
        Map<String, String> labels = Json.read(d.getLabels(), LinkedHashMap.class);
        return labels == null ? Map.of() : labels;
    }

    // ------------------------------------------------------------------ describing

    static Stats stats(List<List<String>> table) {
        List<String> header = table.get(0);
        int n = table.size() - 1;
        List<ColumnStats> out = new ArrayList<>();
        for (int c = 0; c < header.size(); c++) {
            List<String> present = new ArrayList<>();
            int missing = 0;
            for (int r = 1; r < table.size(); r++) {
                String v = table.get(r).get(c);
                if (Csv.isMissing(v)) missing++; else present.add(v.trim());
            }
            List<Double> numbers = present.stream().map(Scoring::parseNumber).filter(java.util.Objects::nonNull).toList();
            int unique = (int) present.stream().distinct().count();
            boolean numeric = !present.isEmpty() && numbers.size() == present.size();
            if (!numeric) {
                Map<String, Integer> counts = new LinkedHashMap<>();
                for (String v : present) counts.merge(v, 1, Integer::sum);
                // A column where nearly every value is different (a name, an id) has no "most common values".
                List<Bin> top = unique > Math.max(12, present.size() / 2) ? List.of()
                        : counts.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed())
                        .limit(8).map(e -> new Bin(e.getKey(), e.getValue())).toList();
                out.add(new ColumnStats(header.get(c), "text", missing, unique, null, null, null, null, null, top));
                continue;
            }
            List<Double> sorted = numbers.stream().sorted().toList();
            double min = sorted.get(0), max = sorted.get(sorted.size() - 1);
            double mean = numbers.stream().mapToDouble(d -> d).average().orElse(0);
            double var = numbers.size() < 2 ? 0 : numbers.stream().mapToDouble(d -> Math.pow(d - mean, 2)).sum() / (numbers.size() - 1);
            double median = sorted.size() % 2 == 1 ? sorted.get(sorted.size() / 2) : (sorted.get(sorted.size() / 2 - 1) + sorted.get(sorted.size() / 2)) / 2;
            List<Bin> bins = new ArrayList<>();
            if (unique <= 10) {
                Map<Double, Integer> counts = new java.util.TreeMap<>();
                for (Double v : numbers) counts.merge(v, 1, Integer::sum);
                counts.forEach((k, v) -> bins.add(new Bin(plain(k), v)));
            } else {
                int[] counts = new int[10];
                double width = (max - min) / 10;
                for (Double v : numbers) counts[(int) Math.min(9, Math.floor((v - min) / (width == 0 ? 1 : width)))]++;
                for (int b = 0; b < 10; b++) bins.add(new Bin(plain(round3(min + b * width)) + " to " + plain(round3(min + (b + 1) * width)), counts[b]));
            }
            out.add(new ColumnStats(header.get(c), "number", missing, unique, min, max, round3(mean), round3(Math.sqrt(var)), median, bins));
        }
        return new Stats(n, header.size(), out);
    }

    private static double round3(double v) { return Math.round(v * 1000.0) / 1000.0; }
    private static String plain(double v) { return v == Math.rint(v) && Math.abs(v) < 1e15 ? String.valueOf((long) v) : String.valueOf(v); }

    // ------------------------------------------------------------------ paging

    public record Page(List<String> columns, List<List<String>> rows, int total, int matching, int page, int size, String part) {}

    /** One page of the table, searched, filtered and sorted on the server so a large table stays light. */
    public Page rows(Dataset d, String part, int page, int size, String sort, boolean descending, String search,
                     String filterColumn, String filterValue) {
        boolean test = "test".equalsIgnoreCase(part);
        List<List<String>> table = Csv.parse(test ? d.getTestCsv() : d.getTrainCsv());
        List<String> header = table.get(0);
        List<List<String>> rows = new ArrayList<>(table.subList(1, table.size()));
        int total = rows.size();
        if (search != null && !search.isBlank()) {
            String needle = search.trim().toLowerCase(Locale.ROOT);
            rows.removeIf(r -> r.stream().noneMatch(v -> v != null && v.toLowerCase(Locale.ROOT).contains(needle)));
        }
        int filterIndex = filterColumn == null ? -1 : header.indexOf(filterColumn);
        if (filterIndex >= 0 && filterValue != null) {
            boolean wantMissing = "(missing)".equals(filterValue);
            rows.removeIf(r -> wantMissing ? !Csv.isMissing(r.get(filterIndex)) : !filterValue.equals(r.get(filterIndex).trim()));
        }
        int sortIndex = sort == null ? -1 : header.indexOf(sort);
        if (sortIndex >= 0) {
            Comparator<List<String>> by = (a, b) -> {
                String x = a.get(sortIndex), y = b.get(sortIndex);
                boolean mx = Csv.isMissing(x), my = Csv.isMissing(y);
                if (mx || my) return mx && my ? 0 : mx ? 1 : -1;       // missing values last, whichever way
                Double p = Scoring.parseNumber(x), q = Scoring.parseNumber(y);
                int c = p != null && q != null ? Double.compare(p, q) : x.compareToIgnoreCase(y);
                return descending ? -c : c;
            };
            rows.sort(by);
        }
        int pageSize = Math.max(5, Math.min(size, 100));
        int from = Math.max(0, Math.min(page, Math.max(0, (rows.size() - 1) / pageSize))) * pageSize;
        return new Page(header, rows.subList(from, Math.min(rows.size(), from + pageSize)), total, rows.size(),
                from / pageSize, pageSize, test ? "test" : "train");
    }

    private static ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
