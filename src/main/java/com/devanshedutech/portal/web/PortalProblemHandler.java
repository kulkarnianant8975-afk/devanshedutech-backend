package com.devanshedutech.portal.web;

import com.devanshedutech.portal.service.PortalProblem;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.LinkedHashMap;
import java.util.Map;

/** Gives the exam screen a code to act on, alongside the sentence a student reads. */
@RestControllerAdvice(basePackages = "com.devanshedutech.portal")
@Order(Ordered.HIGHEST_PRECEDENCE)
public class PortalProblemHandler {

    @ExceptionHandler(PortalProblem.class)
    public ResponseEntity<Map<String, Object>> handle(PortalProblem e) {
        Map<String, Object> body = new LinkedHashMap<>(e.extra());
        body.put("code", e.code());
        body.put("message", e.getMessage());
        return ResponseEntity.status(e.status()).body(body);
    }

    /**
     * Two writes to the same attempt met. Nothing was lost: the browser is told to send again,
     * which it does on its own.
     */
    @ExceptionHandler({ObjectOptimisticLockingFailureException.class, DataIntegrityViolationException.class})
    public ResponseEntity<Map<String, Object>> busy(Exception e) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of(
                "code", "RETRY", "message", "Saving again…"));
    }
}
