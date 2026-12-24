package com.devanshedutech.portal.service;

import com.devanshedutech.portal.model.Paper;
import org.springframework.stereotype.Service;

/** Data science grading. Filled in with the studio in phase 3; until then such answers wait for a person. */
@Service
public class DataScience {

    /** What is missing from a data science question. */
    public static java.util.List<String> problems(Paper.Body body, Paper.Key key) {
        return java.util.List.of("Data science questions arrive with the studio.");
    }

    public java.util.List<String> verify(Paper.Body body, Paper.Key key) {
        return java.util.List.of();
    }

    public LabGrading.Graded grade(Paper.FrozenQuestion q, Paper.Key key, Paper.Response response) {
        return new LabGrading.Graded(0, Scoring.NEEDS_REVIEW, null);
    }
}
