package com.devanshedutech.portal.service;

import org.springframework.http.HttpStatus;

import java.util.Map;

/**
 * A refusal the exam screen has to react to, not just display: it carries a code the browser
 * can branch on (time is up, the attempt is open elsewhere, a save was stale).
 */
public class PortalProblem extends RuntimeException {

    private final HttpStatus status;
    private final String code;
    private final Map<String, Object> extra;

    public PortalProblem(HttpStatus status, String code, String message) {
        this(status, code, message, Map.of());
    }

    public PortalProblem(HttpStatus status, String code, String message, Map<String, Object> extra) {
        super(message);
        this.status = status;
        this.code = code;
        this.extra = extra;
    }

    public HttpStatus status() { return status; }
    public String code() { return code; }
    public Map<String, Object> extra() { return extra; }
}
