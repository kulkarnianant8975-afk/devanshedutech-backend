package com.devanshedutech.portal.service;

import com.devanshedutech.portal.model.Paper;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Bulk import of theory questions from a spreadsheet saved as CSV.
 *
 * <p>Columns: {@code type, title, topic, difficulty, marks, prompt, option_a … option_f, correct,
 * tolerance, accepted, explanation}. {@code correct} is the option letter (or letters, like
 * {@code a,c}) for choice questions and the number for a numeric one. {@code accepted} holds
 * the accepted answers for a short answer, separated by {@code |}. The whole file is checked
 * first and shown as a preview; nothing is saved unless asked, and a row with a problem is
 * never saved.</p>
 */
@Service
public class QuestionImport {

    public static final List<String> COLUMNS = List.of("type", "title", "topic", "difficulty", "marks", "prompt",
            "option_a", "option_b", "option_c", "option_d", "option_e", "option_f", "correct", "tolerance", "accepted", "explanation");
    private static final List<String> TYPES = List.of("SINGLE_CHOICE", "MULTIPLE_CHOICE", "NUMERIC", "SHORT_ANSWER", "OUTPUT_PREDICTION", "DEBUGGING", "CASE_STUDY", "MANUAL");

    private final TestBuilder builder;

    public QuestionImport(TestBuilder builder) {
        this.builder = builder;
    }

    public record Row(int line, String type, String title, String topic, List<String> problems, boolean saved) {}

    public record Result(int total, int ready, int saved, List<Row> rows) {}

    public Result run(String courseId, String csv, boolean commit, String actorId) {
        List<List<String>> table = Csv.parse(csv);
        if (table.size() < 2) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The file needs a header row and at least one question.");
        if (table.size() > 501) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Import up to 500 questions at a time.");
        List<String> header = table.get(0).stream().map(h -> h.trim().toLowerCase(Locale.ROOT).replace(' ', '_')).toList();
        for (String needed : List.of("type", "prompt")) {
            if (!header.contains(needed)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The file has no \"" + needed + "\" column.");
        }
        List<Row> rows = new ArrayList<>();
        int ready = 0, saved = 0;
        for (int i = 1; i < table.size(); i++) {
            Map<String, String> cells = new LinkedHashMap<>();
            for (int c = 0; c < header.size() && c < table.get(i).size(); c++) cells.put(header.get(c), table.get(i).get(c).trim());
            if (cells.values().stream().allMatch(String::isEmpty)) continue;
            List<String> problems = new ArrayList<>();
            TestBuilder.QuestionInput input = toInput(courseId, cells, problems);
            boolean ok = problems.isEmpty();
            boolean stored = false;
            if (ok) {
                ready++;
                if (commit) {
                    try {
                        builder.saveQuestion(null, input, actorId);
                        stored = true;
                        saved++;
                    } catch (ResponseStatusException e) {
                        problems.add(e.getReason());
                    }
                }
            }
            rows.add(new Row(i + 1, cells.getOrDefault("type", ""), cells.getOrDefault("title", ""), cells.getOrDefault("topic", ""), problems, stored));
        }
        return new Result(rows.size(), ready, saved, rows);
    }

    private TestBuilder.QuestionInput toInput(String courseId, Map<String, String> c, List<String> problems) {
        String type = c.getOrDefault("type", "").toUpperCase(Locale.ROOT).replace(' ', '_').replace('-', '_');
        if (!TYPES.contains(type)) {
            problems.add("Unknown type \"" + c.getOrDefault("type", "") + "\". Use one of: " + String.join(", ", TYPES).toLowerCase(Locale.ROOT) + ".");
            return null;
        }
        List<Paper.Option> options = new ArrayList<>();
        for (char letter = 'a'; letter <= 'f'; letter++) {
            String text = c.getOrDefault("option_" + letter, "");
            if (!text.isEmpty()) options.add(new Paper.Option(String.valueOf(letter), text));
        }
        boolean choice = type.endsWith("_CHOICE");
        String correct = c.getOrDefault("correct", "");
        List<String> correctIds = choice ? Arrays.stream(correct.toLowerCase(Locale.ROOT).split("[,;\\s]+")).filter(s -> !s.isEmpty()).toList() : null;
        Double value = null, tolerance = null, marks = 1.0;
        if ("NUMERIC".equals(type)) {
            value = Scoring.parseNumber(correct);
            if (value == null) problems.add("\"correct\" must be a number for a numeric question.");
            tolerance = c.getOrDefault("tolerance", "").isEmpty() ? 0.0 : Scoring.parseNumber(c.get("tolerance"));
            if (tolerance == null) problems.add("\"tolerance\" must be a number.");
        }
        if (!c.getOrDefault("marks", "").isEmpty()) {
            marks = Scoring.parseNumber(c.get("marks"));
            if (marks == null || marks <= 0) { problems.add("\"marks\" must be a number above 0."); marks = 1.0; }
        }
        List<String> accepted = null;
        if ("SHORT_ANSWER".equals(type) || "OUTPUT_PREDICTION".equals(type)) {
            String raw = c.getOrDefault("accepted", "").isEmpty() ? correct : c.get("accepted");
            accepted = "OUTPUT_PREDICTION".equals(type) ? (raw.isEmpty() ? List.of() : List.of(raw.replace("\\n", "\n")))
                    : Arrays.stream(raw.split("\\|")).map(String::trim).filter(s -> !s.isEmpty()).toList();
        }
        String difficulty = c.getOrDefault("difficulty", "").isEmpty() ? "MEDIUM" : c.get("difficulty").toUpperCase(Locale.ROOT);
        if (!List.of("EASY", "MEDIUM", "HARD").contains(difficulty)) { problems.add("\"difficulty\" is easy, medium or hard."); difficulty = "MEDIUM"; }
        Paper.Body body = new Paper.Body(c.getOrDefault("prompt", ""), choice ? options : null, null, null, null, null);
        Paper.Key key = new Paper.Key(correctIds, value, tolerance, accepted, null,
                c.getOrDefault("explanation", "").isEmpty() ? null : c.get("explanation"), null, null);
        problems.addAll(TestBuilder.questionProblems(type, body, key));
        return new TestBuilder.QuestionInput(courseId, type, c.getOrDefault("title", ""), null, c.getOrDefault("topic", ""), null,
                difficulty, "ACTIVE", body, key, marks);
    }
}
