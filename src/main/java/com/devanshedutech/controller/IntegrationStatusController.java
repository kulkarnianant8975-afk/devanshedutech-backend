package com.devanshedutech.controller;

import com.devanshedutech.ai.GeminiClient;
import com.devanshedutech.repository.WelcomeMessageRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.core.env.Environment;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import java.util.*;

/** Configuration presence only. Never returns any secret or a fragment of one. */
@RestController @RequiredArgsConstructor
@RequestMapping("/api/settings/integrations")
public class IntegrationStatusController {
    private final Environment env;
    private final GeminiClient gemini;
    private final WelcomeMessageRepository welcomes;

    @GetMapping
    @PreAuthorize("hasAuthority('PERM_SETTINGS_MANAGE')")
    public Map<String,Object> status() {
        Map<String,Boolean> required = new LinkedHashMap<>();
        required.put("WHATSAPP_ACCESS_TOKEN", configured("app.crm.whatsapp.meta.access-token"));
        required.put("WHATSAPP_PHONE_NUMBER_ID", configured("app.crm.whatsapp.meta.phone-number-id"));
        required.put("WHATSAPP_APP_SECRET", configured("app.crm.whatsapp.app-secret"));
        required.put("WHATSAPP_VERIFY_TOKEN", configured("app.crm.whatsapp.verify-token"));
        String base = env.getProperty("app.crm.public-base-url", "").replaceAll("/+$", "");
        return Map.of(
                "whatsapp", required,
                "geminiConfigured", gemini.isConfigured(),
                "welcomeEnabled", env.getProperty("app.crm.whatsapp.welcome-enabled", Boolean.class, true),
                "webhookUrl", base.startsWith("https://") ? base + "/api/webhooks/whatsapp" : "",
                "queue", Map.of("queued", welcomes.countByState("QUEUED"),
                        "accepted", welcomes.countByState("ACCEPTED"),
                        "failed", welcomes.countByState("FAILED"),
                        "needsReview", welcomes.countByState("SENDING")),
                "detail", "Configured means present, not verified. Use the WhatsApp connection test to verify sending. Accepted messages still require Meta delivery confirmation.");
    }

    private boolean configured(String key) {
        String value = env.getProperty(key, "");
        return !value.isBlank() && !value.startsWith("placeholder");
    }
}
