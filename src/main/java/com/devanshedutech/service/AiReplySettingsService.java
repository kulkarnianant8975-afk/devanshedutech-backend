package com.devanshedutech.service;

import com.devanshedutech.model.AppSetting;
import com.devanshedutech.repository.AppSettingRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;

/**
 * What the WhatsApp AI knows and how it behaves, edited by the institute in the CRM.
 *
 * <p>Stored as one JSON row in {@code app_setting}, so changing it needs neither a deployment nor
 * a schema change. The safety rules that protect the institute — never invent a fee, never promise
 * a job, hand over for money — are not here: they are fixed in {@link WhatsAppAiReplyService} so
 * that no edit can remove them.</p>
 */
@Slf4j
@Service
public class AiReplySettingsService {

    static final String KEY = "AI_WHATSAPP_SETTINGS";

    /** Everything the admin can change. Records copy cleanly into and out of JSON. */
    public record Settings(
            Boolean enabled,
            Boolean answerFirstMessage,
            String knowledge,
            String instructions,
            String handoverTopics,
            Integer quietHours,
            Integer maxPerDay) {

        /** Fills anything missing from the defaults, so an old or partial row still works. */
        public Settings withDefaults() {
            Settings d = defaults();
            return new Settings(
                    enabled == null ? d.enabled : enabled,
                    answerFirstMessage == null ? d.answerFirstMessage : answerFirstMessage,
                    blank(knowledge) ? d.knowledge : knowledge.strip(),
                    blank(instructions) ? d.instructions : instructions.strip(),
                    blank(handoverTopics) ? d.handoverTopics : handoverTopics.strip(),
                    quietHours == null ? d.quietHours : Math.max(0, Math.min(72, quietHours)),
                    maxPerDay == null ? d.maxPerDay : Math.max(1, Math.min(200, maxPerDay)));
        }

        private static boolean blank(String s) { return s == null || s.isBlank(); }
    }

    /**
     * The starting point, written from the institute's own website and message scripts on
     * 12 December 2026. Only facts the institute already publishes; anything else is left for
     * the AI to hand to a counsellor rather than guessed here.
     */
    public static Settings defaults() {
        return new Settings(
                true,
                true,
                """
                Devansh Edu-Tech (Devansh Computer Education And Career Academy), a computer and software training institute in Parbhani, Maharashtra.
                Address: Mantri Complex, 2nd floor, beside Chintamani Maharaj Mandir, above Wellness Forever Medical, Vasmat Road, Parbhani.
                Map: https://maps.google.com/?q=Mantri+Complex+Parbhani+Devansh+Edu-Tech+Classes
                Office hours: Monday to Saturday, 9:00 AM to 7:00 PM.
                Phone / WhatsApp: +91 79722 17407 and +91 86698 80738. Email: dceca.pbn@gmail.com
                Website (course pages, brochures, student review videos): https://www.devanshedutech.com
                Training is practical and project-based, aimed at getting students job-ready.
                A free demo class can be booked; a counsellor arranges the slot.
                Fees can be paid in instalments; a counsellor explains the plan for each course.
                Workshops and masterclasses are run in English and Marathi for Python, AI & Machine Learning, Data Science and Data Analytics.
                """.strip(),
                """
                - Be warm, respectful and brief, like a helpful counsellor at the front desk.
                - Use the student's first name when you know it.
                - If it is unclear which course suits them, ask one short question about their background (school, college stream, graduate or working).
                - Recommend the course that genuinely fits, even if it is the cheaper one.
                - When they seem interested, invite them to a free demo class or to visit the centre.
                - Never speak badly about other institutes.
                """.strip(),
                "discounts or scholarships, exact instalment amounts, payment, admission or registration, "
                        + "batch start dates and class timings, refunds, certificates, job or placement guarantees, "
                        + "complaints, and any request to talk to a person or get a call",
                12,
                25);
    }

    private final AppSettingRepository repository;
    private final tools.jackson.databind.json.JsonMapper json = new tools.jackson.databind.json.JsonMapper();

    public AiReplySettingsService(AppSettingRepository repository) {
        this.repository = repository;
    }

    public Settings get() {
        return repository.findById(KEY)
                .map(s -> {
                    try {
                        return json.readValue(new String(s.getSettingValue(), StandardCharsets.UTF_8), Settings.class)
                                .withDefaults();
                    } catch (Exception e) {
                        // A damaged row must not take WhatsApp replies down with it.
                        log.error("AI WhatsApp settings could not be read; using the defaults.", e);
                        return defaults();
                    }
                })
                .orElseGet(AiReplySettingsService::defaults);
    }

    public Settings save(Settings incoming) {
        Settings clean = incoming.withDefaults();
        if (clean.knowledge().length() > 8000 || clean.instructions().length() > 4000
                || clean.handoverTopics().length() > 1000) {
            throw new IllegalArgumentException("That is too long. Keep the knowledge under 8,000 characters.");
        }
        repository.save(AppSetting.builder()
                .settingKey(KEY)
                .settingValue(json.writeValueAsString(clean).getBytes(StandardCharsets.UTF_8))
                .build());
        return clean;
    }
}
