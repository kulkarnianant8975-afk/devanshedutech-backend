package com.devanshedutech.portal.model;

import java.util.List;
import java.util.Map;

/**
 * The JSON shapes stored inside questions, tests and attempts.
 *
 * <p>Three audiences, kept apart on purpose: {@link Body} is what a student may read,
 * {@link Key} is what only the server and staff may read, and {@link Config} is how an
 * instructor assembled a test. At the start of an attempt the bodies are copied into
 * {@link Frozen} and the keys into {@link FrozenKeys}, so a later edit to the bank cannot
 * change a paper that somebody is sitting or has sat.</p>
 */
public final class Paper {

    private Paper() {}

    public record Option(String id, String text) {}

    // ---- coding questions

    public record Sample(String input, String output, String explanation) {}

    /** What a student sees of a coding question. */
    public record CodeSpec(List<String> languages, Map<String, String> starter, List<Sample> samples,
                           String constraints, Integer timeLimitMs, Integer memoryMb) {}

    /** One grading input. {@code visible} cases are shown with their detail; the rest only pass or fail. */
    public record TestCase(String id, String input, String expected, Double weight, Boolean visible, String group) {}

    /** @param compare EXACT (trailing spaces ignored), TOKENS (any whitespace) or NUMERIC (tokens, numbers within tolerance) */
    public record CodeKey(List<TestCase> tests, String compare, Double tolerance, Map<String, String> reference,
                          Integer maxSubmissions) {}

    // ---- SQL questions

    public record Column(String name, String type, Boolean nullable, Boolean primaryKey) {}

    public record ForeignKey(String column, String refTable, String refColumn) {}

    public record TableInfo(String name, Long rowCount, List<Column> columns, List<ForeignKey> foreignKeys,
                            List<String> sampleColumns, List<List<String>> sampleRows) {}

    /** What a student sees of an SQL question: the schema explorer's content. {@code mode} is read or write. */
    public record SqlSpec(String mode, List<TableInfo> tables) {}

    /** A database state to run against. The first fixture is the one the student explores. */
    public record Fixture(String id, String name, String setup) {}

    /** @param check for write exercises: a SELECT that reads the resulting state */
    public record SqlKey(List<Fixture> fixtures, String reference, Boolean orderMatters, Boolean checkColumnNames,
                         Integer numericScale, String check) {}

    // ---- data science questions

    /** What a student sees of a data science question. The dataset itself is fetched by id. */
    public record DsSpec(String datasetId, String target, String idColumn, String task, String metric,
                         Boolean higherIsBetter, Boolean guided, List<String> starterCells, Integer maxGraded) {}

    /** Marks run linearly from {@code zeroAt} (no marks) to {@code fullAt} (full marks) on the metric. */
    public record DsKey(Double zeroAt, Double fullAt, Boolean rerun) {}

    /** Student-visible content of a question. */
    public record Body(String prompt, List<Option> options, String snippet, String snippetLanguage,
                       String unit, String passage, CodeSpec code, SqlSpec sql, DsSpec ds) {

        public Body(String prompt, List<Option> options, String snippet, String snippetLanguage, String unit, String passage) {
            this(prompt, options, snippet, snippetLanguage, unit, passage, null, null, null);
        }

        public Body withSql(SqlSpec spec) {
            return new Body(prompt, options, snippet, snippetLanguage, unit, passage, code, spec, ds);
        }
    }

    /** Server-only grading material. */
    public record Key(List<String> correct, Double value, Double tolerance, List<String> accepted,
                      Boolean caseSensitive, String explanation, String hint, String rubric,
                      CodeKey code, SqlKey sql, DsKey ds) {

        public Key(List<String> correct, Double value, Double tolerance, List<String> accepted,
                   Boolean caseSensitive, String explanation, String hint, String rubric) {
            this(correct, value, tolerance, accepted, caseSensitive, explanation, hint, rubric, null, null, null);
        }
    }

    /** One question placed in a test, with what it is worth there. */
    public record Item(String questionId, Double marks, Double negative, String partial) {}

    /**
     * @param countBest for a "solve any N" section: only the N best answers count, and the
     *                  section is worth N questions. Null or 0 means every question counts.
     */
    public record Section(String id, String title, Integer timeLimitSeconds, Boolean mandatory, List<Item> items, Integer countBest) {

        public Section(String id, String title, Integer timeLimitSeconds, Boolean mandatory, List<Item> items) {
            this(id, title, timeLimitSeconds, mandatory, items, null);
        }

        /** How many answers count, or 0 when all of them do. */
        public int best() {
            int n = items == null ? 0 : items.size();
            return countBest == null || countBest <= 0 || countBest >= n ? 0 : countBest;
        }
    }

    /** How an instructor set a test up. */
    public record Config(String syllabus, String allowedTools, String integrityRules,
                         Double passPercent, String rankingPolicy,
                         Boolean shuffleQuestions, Boolean shuffleOptions,
                         Integer strikeThreshold, Boolean autoSubmitOnStrikes,
                         Boolean showSolutions, Boolean floorAtZero,
                         List<Section> sections, Integer autoSubmitAfter, Boolean camera) {

        /** How a test was described before the camera watch existed: no camera. */
        public Config(String syllabus, String allowedTools, String integrityRules, Double passPercent, String rankingPolicy,
                      Boolean shuffleQuestions, Boolean shuffleOptions, Integer strikeThreshold, Boolean autoSubmitOnStrikes,
                      Boolean showSolutions, Boolean floorAtZero, List<Section> sections, Integer autoSubmitAfter) {
            this(syllabus, allowedTools, integrityRules, passPercent, rankingPolicy, shuffleQuestions, shuffleOptions,
                    strikeThreshold, autoSubmitOnStrikes, showSolutions, floorAtZero, sections, autoSubmitAfter, null);
        }

        /**
         * Whether students are watched by their own camera during this exam: a model on the
         * student's computer looks for a phone, a second person or an empty seat, and a photo
         * of such a moment is kept for the staff. Off unless an instructor switches it on.
         */
        public boolean cameraOn() { return Boolean.TRUE.equals(camera); }

        /** How a test was described before {@code autoSubmitAfter} existed; such tests use the default. */
        public Config(String syllabus, String allowedTools, String integrityRules, Double passPercent, String rankingPolicy,
                      Boolean shuffleQuestions, Boolean shuffleOptions, Integer strikeThreshold, Boolean autoSubmitOnStrikes,
                      Boolean showSolutions, Boolean floorAtZero, List<Section> sections) {
            this(syllabus, allowedTools, integrityRules, passPercent, rankingPolicy, shuffleQuestions, shuffleOptions,
                    strikeThreshold, autoSubmitOnStrikes, showSolutions, floorAtZero, sections, null, null);
        }

        /** Leaving the test this many times submits it. The institute's rule unless a test says otherwise. */
        public static final int DEFAULT_AUTO_SUBMIT = 5;

        /**
         * How many times a student may leave the test (switch tab or app, leave fullscreen in a
         * strict exam, open it somewhere else) before it is submitted for them with what they
         * have saved. 0 means it is never submitted for this reason.
         */
        public int autoSubmitAt() {
            if (autoSubmitAfter != null) return Math.max(0, autoSubmitAfter);
            if (Boolean.TRUE.equals(autoSubmitOnStrikes)) return strikeThresholdOr(3);
            return DEFAULT_AUTO_SUBMIT;
        }

        /** When the attempt is marked for the instructor's attention; never later than the automatic submission. */
        public int flagAt() {
            int flag = Math.max(1, strikeThresholdOr(3)), submit = autoSubmitAt();
            return submit > 0 ? Math.min(flag, submit) : flag;
        }

        public static Config empty() {
            return new Config(null, null, null, 40.0, "FIRST", false, false, 3, false, true, true, List.of());
        }

        public double passPercentOr(double fallback) { return passPercent == null ? fallback : passPercent; }
        public int strikeThresholdOr(int fallback) { return strikeThreshold == null ? fallback : strikeThreshold; }
        public boolean bestAttempt() { return "BEST".equalsIgnoreCase(rankingPolicy); }
        public boolean floor() { return floorAtZero == null || floorAtZero; }
        public boolean solutions() { return showSolutions == null || showSolutions; }
        public List<Section> sectionsOrEmpty() { return sections == null ? List.of() : sections; }
    }

    public record FrozenQuestion(String id, int version, String type, String title, String topic,
                                 Body body, double marks, double negative, String partial) {}

    public record FrozenSection(String id, String title, Integer timeLimitSeconds, boolean mandatory,
                                List<FrozenQuestion> questions, Integer countBest) {

        public FrozenSection(String id, String title, Integer timeLimitSeconds, boolean mandatory, List<FrozenQuestion> questions) {
            this(id, title, timeLimitSeconds, mandatory, questions, null);
        }

        /** How many answers count, or 0 when all of them do. */
        public int best() {
            int n = questions == null ? 0 : questions.size();
            return countBest == null || countBest <= 0 || countBest >= n ? 0 : countBest;
        }
    }

    /** The paper exactly as one student sees it, in their order. */
    public record Frozen(String testId, int testVersion, List<FrozenSection> sections) {

        public List<FrozenQuestion> allQuestions() {
            return sections.stream().flatMap(s -> s.questions().stream()).toList();
        }
    }

    public record FrozenKeys(Map<String, Key> keys) {}

    /**
     * What a student sent for one question. Only the fields for that question type are used.
     * For code, {@code text} is the program in {@code language} and {@code drafts} keeps the
     * other languages' work; for SQL, {@code text} is the query; for data science, {@code cells}.
     */
    public record Response(List<String> selected, String value, String text, String language,
                           Map<String, String> drafts, List<String> cells) {

        public Response(List<String> selected, String value, String text) {
            this(selected, value, text, null, null, null);
        }

        public boolean isBlank() {
            return (selected == null || selected.isEmpty())
                    && (value == null || value.isBlank())
                    && (text == null || text.isBlank())
                    && (cells == null || cells.stream().allMatch(c -> c == null || c.isBlank()));
        }
    }
}
