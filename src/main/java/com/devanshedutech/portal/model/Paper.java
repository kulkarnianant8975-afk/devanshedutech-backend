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

    /** Student-visible content of a question. */
    public record Body(String prompt, List<Option> options, String snippet, String snippetLanguage,
                       String unit, String passage) {}

    /** Server-only grading material. */
    public record Key(List<String> correct, Double value, Double tolerance, List<String> accepted,
                      Boolean caseSensitive, String explanation, String hint, String rubric) {}

    /** One question placed in a test, with what it is worth there. */
    public record Item(String questionId, Double marks, Double negative, String partial) {}

    public record Section(String id, String title, Integer timeLimitSeconds, Boolean mandatory, List<Item> items) {}

    /** How an instructor set a test up. */
    public record Config(String syllabus, String allowedTools, String integrityRules,
                         Double passPercent, String rankingPolicy,
                         Boolean shuffleQuestions, Boolean shuffleOptions,
                         Integer strikeThreshold, Boolean autoSubmitOnStrikes,
                         Boolean showSolutions, Boolean floorAtZero,
                         List<Section> sections) {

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
                                List<FrozenQuestion> questions) {}

    /** The paper exactly as one student sees it, in their order. */
    public record Frozen(String testId, int testVersion, List<FrozenSection> sections) {

        public List<FrozenQuestion> allQuestions() {
            return sections.stream().flatMap(s -> s.questions().stream()).toList();
        }
    }

    public record FrozenKeys(Map<String, Key> keys) {}

    /** What a student sent for one question. Only the field for that question type is used. */
    public record Response(List<String> selected, String value, String text) {

        public boolean isBlank() {
            return (selected == null || selected.isEmpty())
                    && (value == null || value.isBlank())
                    && (text == null || text.isBlank());
        }
    }
}
