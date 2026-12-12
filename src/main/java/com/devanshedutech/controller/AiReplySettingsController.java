package com.devanshedutech.controller;

import com.devanshedutech.ai.GeminiClient;
import com.devanshedutech.service.AiReplySettingsService;
import com.devanshedutech.service.WhatsAppAiReplyService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

/**
 * The CRM screen behind "WhatsApp AI": what it knows, how it talks, when it hands over, and a
 * box to try a message before any student sees the answer.
 */
@RestController
@RequestMapping("/api/settings/ai-reply")
public class AiReplySettingsController {

    private final AiReplySettingsService settings;
    private final WhatsAppAiReplyService ai;
    private final GeminiClient gemini;

    public AiReplySettingsController(AiReplySettingsService settings, WhatsAppAiReplyService ai, GeminiClient gemini) {
        this.settings = settings;
        this.ai = ai;
        this.gemini = gemini;
    }

    public record View(AiReplySettingsService.Settings settings,
                       AiReplySettingsService.Settings defaults,
                       List<String> catalogueWarnings,
                       boolean geminiConfigured) {}

    @GetMapping
    @PreAuthorize("hasAuthority('PERM_SETTINGS_MANAGE')")
    public View get() {
        return new View(settings.get(), AiReplySettingsService.defaults(), ai.catalogueWarnings(), gemini.isConfigured());
    }

    @PutMapping
    @PreAuthorize("hasAuthority('PERM_SETTINGS_MANAGE')")
    public View save(@RequestBody AiReplySettingsService.Settings incoming) {
        try {
            settings.save(incoming);
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
        }
        return get();
    }

    public record PreviewRequest(String message, AiReplySettingsService.Settings settings) {}

    /** Answers a test message with the settings as currently typed, saved or not. Sends nothing. */
    @PostMapping("/preview")
    @PreAuthorize("hasAuthority('PERM_SETTINGS_MANAGE')")
    public ResponseEntity<?> preview(@RequestBody PreviewRequest request) {
        if (request == null || request.message() == null || request.message().isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("message", "Type a message a student might send."));
        }
        if (request.message().length() > 1000) {
            return ResponseEntity.badRequest().body(Map.of("message", "Keep the test message under 1,000 characters."));
        }
        try {
            return ResponseEntity.ok(ai.preview(request.message().trim(), request.settings()));
        } catch (GeminiClient.AiUnavailableException e) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(Map.of("message", e.getMessage()));
        }
    }
}
