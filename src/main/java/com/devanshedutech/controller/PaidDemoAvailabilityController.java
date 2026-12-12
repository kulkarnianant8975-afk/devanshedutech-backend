package com.devanshedutech.controller;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

/**
 * Compatibility guard for the paid-demo screen deployed ahead of its backend.
 *
 * This installation has no registration ledger or payment integration. Returning an empty
 * board would imply records had been checked; accepting confirmation/refund requests would
 * imply financial operations occurred. Fail explicitly until the actual integration is installed.
 */
@RestController
public class PaidDemoAvailabilityController {
    static final String MESSAGE = "Paid demo registration is unavailable on this installation. "
            + "Ask an administrator to install and configure the payment integration. "
            + "If you already paid, contact the institute with your payment reference; do not pay again.";

    @GetMapping("/api/demo-registrations")
    @PreAuthorize("hasAnyAuthority('PERM_LEAD_VIEW_ALL','PERM_LEAD_VIEW_OWN')")
    public void board() {
        throw unavailable();
    }

    @GetMapping("/api/public/demo-registrations/terms")
    public void terms() {
        throw unavailable();
    }

    @PostMapping({"/api/public/demo-registrations", "/api/public/demo-registrations/confirm"})
    public void checkout() {
        throw unavailable();
    }

    @PostMapping({"/api/demo-registrations/{id}/start-date", "/api/demo-registrations/{id}/attendance"})
    @PreAuthorize("hasAuthority('PERM_LEAD_EDIT')")
    public void attendance() {
        throw unavailable();
    }

    @PostMapping({"/api/demo-registrations/{id}/refund", "/api/demo-registrations/{id}/forfeit"})
    @PreAuthorize("hasAuthority('PERM_SETTINGS_MANAGE')")
    public void close() {
        throw unavailable();
    }

    private ResponseStatusException unavailable() {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, MESSAGE);
    }
}
