package com.devanshedutech.portal.model;

import java.util.Set;

/** The fixed vocabularies used in the portal's text columns. */
public final class Kinds {

    private Kinds() {}

    public static final Set<String> QUESTION_TYPES = Set.of(
            "SINGLE_CHOICE", "MULTIPLE_CHOICE", "NUMERIC", "SHORT_ANSWER",
            "OUTPUT_PREDICTION", "DEBUGGING", "CASE_STUDY", "MANUAL",
            "CODING", "SQL", "DATA_SCIENCE");

    /** Types graded by running the student's work in the isolated runner. */
    public static final Set<String> LAB_TYPES = Set.of("CODING", "SQL", "DATA_SCIENCE");

    /** An answer whose automatic grading has been asked for and has not come back yet. */
    public static final String GRADING_QUEUED = "QUEUED";

    /** Types an instructor always marks by hand. */
    public static final Set<String> MANUAL_TYPES = Set.of("DEBUGGING", "CASE_STUDY", "MANUAL");

    public static final Set<String> CHOICE_TYPES = Set.of("SINGLE_CHOICE", "MULTIPLE_CHOICE");

    public static final Set<String> TEST_KINDS = Set.of(
            "DAILY_PRACTICE", "TOPIC_QUIZ", "CODING_CHALLENGE", "SQL_LAB", "DATA_SCIENCE_PROJECT",
            "SECTIONAL", "MOCK", "FINAL");

    public static final Set<String> POLICIES = Set.of("PRACTICE", "STANDARD", "STRICT");

    public static final Set<String> DIFFICULTIES = Set.of("EASY", "MEDIUM", "HARD");

    /** Attempt states. QUEUED and GRADING are used by the code runner from phase 2. */
    public static final String IN_PROGRESS = "IN_PROGRESS";
    public static final String SUBMITTED = "SUBMITTED";
    public static final String QUEUED = "QUEUED";
    public static final String GRADING = "GRADING";
    public static final String AWAITING_REVIEW = "AWAITING_REVIEW";
    public static final String GRADED = "GRADED";

    public static boolean isFinished(String status) {
        return status != null && !IN_PROGRESS.equals(status);
    }
}
