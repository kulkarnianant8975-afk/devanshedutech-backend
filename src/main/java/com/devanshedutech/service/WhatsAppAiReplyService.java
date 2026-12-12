package com.devanshedutech.service;

import com.devanshedutech.ai.GeminiClient;
import com.devanshedutech.channel.WhatsAppSender;
import com.devanshedutech.model.Course;
import com.devanshedutech.model.Lead;
import com.devanshedutech.model.LeadActivity;
import com.devanshedutech.model.crm.ActivityType;
import com.devanshedutech.model.crm.Direction;
import com.devanshedutech.repository.CourseRepository;
import com.devanshedutech.repository.LeadActivityRepository;
import com.devanshedutech.repository.LeadRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.stream.Collectors;

/**
 * Answers what a student types on WhatsApp, using Gemini and the course catalogue.
 *
 * <p>The menu flow still owns taps and the opening message. This takes over only when a student
 * writes something — "what is the fee for Java?", "is there a weekend batch?" — which the menus
 * cannot answer and which otherwise sat unanswered until a counsellor got to it.</p>
 *
 * <p>Three rules keep it from doing harm:</p>
 * <ul>
 *   <li><strong>It stands back for people.</strong> If a counsellor has written to the student
 *   recently, the conversation is theirs and the bot stays silent.</li>
 *   <li><strong>It only states what the catalogue says.</strong> Fees and durations come from
 *   Manage Courses; anything else — a batch date, a discount, a placement figure — is handed to a
 *   counsellor rather than guessed.</li>
 *   <li><strong>It hands over.</strong> When the student wants a person, money is involved, or it
 *   does not know, it says a counsellor will call and puts the lead on today's list.</li>
 * </ul>
 *
 * <p>Runs after the webhook's transaction commits, on the background pool: Meta expects the
 * webhook answered within seconds, and a model call can take several.</p>
 */
@Slf4j
@Service
public class WhatsAppAiReplyService {

    /** How the bot's own messages are labelled on the timeline, and how it recognises them. */
    static final String AI_SUMMARY = "AI reply";
    static final LeadLifecycleService.Actor AI_ACTOR = new LeadLifecycleService.Actor(null, "Devansh AI (Gemini)");

    /** The model ends a reply with this when a person should take over. Stripped before sending. */
    static final String HANDOFF = "[HANDOFF]";

    /** Turns of conversation given to the model. Enough for context, cheap enough to send each time. */
    private static final int HISTORY_TURNS = 12;
    /** WhatsApp allows 4096 characters; a reply anywhere near that is not a chat message. */
    private static final int MAX_REPLY_CHARS = 1500;

    private final LeadRepository leads;
    private final LeadLifecycleService lifecycle;
    private final LeadActivityRepository activities;
    private final CourseRepository courses;
    private final GeminiClient gemini;
    private final WhatsAppSender sender;
    private final Executor executor;

    @Value("${app.crm.whatsapp.ai-reply:true}")
    boolean enabled = true;

    /** A counsellor who wrote within this long owns the conversation. */
    @Value("${app.crm.whatsapp.ai-quiet-hours:12}")
    long quietHours = 12;

    /** Caps what one student, or one runaway loop, can cost in a day. */
    @Value("${app.crm.whatsapp.ai-max-per-day:25}")
    int maxPerDay = 25;

    @Value("${app.institute.name:Devansh Edu-Tech}")
    String instituteName = "Devansh Edu-Tech";

    @Value("${app.institute.city:Parbhani}")
    String city = "Parbhani";

    public WhatsAppAiReplyService(LeadRepository leads, LeadLifecycleService lifecycle,
                                  LeadActivityRepository activities, CourseRepository courses,
                                  GeminiClient gemini, WhatsAppSender sender,
                                  @Qualifier("taskExecutor") Executor executor) {
        this.leads = leads;
        this.lifecycle = lifecycle;
        this.activities = activities;
        this.courses = courses;
        this.gemini = gemini;
        this.sender = sender;
        this.executor = executor;
    }

    /** Whether a typed message is worth a model call at all. "ok", "👍" and "thanks" are not. */
    static boolean worthAnswering(String text) {
        if (text == null) return false;
        String t = text.trim().toLowerCase(Locale.ROOT);
        if (t.length() < 2) return false;
        if (t.contains("?")) return true;
        List<String> acks = List.of("ok", "okay", "k", "kk", "thanks", "thank you", "thanku", "thx",
                "ty", "done", "yes", "no", "hmm", "ji", "ha", "haa", "nahi", "👍", "🙏", "ok thanks",
                "ok thank you", "fine", "sure", "great");
        return !acks.contains(t.replaceAll("[.!]+$", ""));
    }

    /** Whether the opening message asked something, rather than just said hello. */
    static boolean isQuestion(String text) {
        if (text == null) return false;
        String t = text.trim();
        if (t.contains("?")) return true;
        return t.split("\\s+").length >= 4;
    }

    /**
     * Answers {@code text} once the current transaction has committed, so the reply reads the
     * lead and timeline exactly as the webhook left them.
     */
    public void replyLater(String leadId, String text) {
        if (!enabled || !gemini.isConfigured() || !worthAnswering(text)) return;
        Runnable task = () -> {
            try {
                reply(leadId, text);
            } catch (Exception e) {
                log.error("AI WhatsApp reply failed for lead {}", leadId, e);
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() { executor.execute(task); }
            });
        } else {
            executor.execute(task);
        }
    }

    /** Why the bot did or did not answer; returned so the decision can be tested on its own. */
    enum Decision { ANSWER, OPTED_OUT, COUNSELLOR_ACTIVE, DAILY_LIMIT }

    Decision decide(Lead lead, List<LeadActivity> timeline, LocalDateTime now) {
        if (Boolean.TRUE.equals(lead.getOptedOut())) return Decision.OPTED_OUT;
        LocalDateTime quietSince = now.minus(Duration.ofHours(quietHours));
        boolean counsellorRecently = timeline.stream().anyMatch(a ->
                a.getDirection() == Direction.OUTBOUND
                        && a.getCreatedById() != null
                        && a.getCreatedAt() != null && a.getCreatedAt().isAfter(quietSince));
        if (counsellorRecently) return Decision.COUNSELLOR_ACTIVE;
        LocalDateTime today = now.toLocalDate().atStartOfDay();
        long sentToday = timeline.stream().filter(a ->
                AI_SUMMARY.equals(a.getSummary())
                        && a.getCreatedAt() != null && !a.getCreatedAt().isBefore(today)).count();
        if (sentToday >= maxPerDay) return Decision.DAILY_LIMIT;
        return Decision.ANSWER;
    }

    void reply(String leadId, String text) {
        Lead lead = leads.findById(leadId).orElse(null);
        if (lead == null) return;
        List<LeadActivity> timeline = activities.findByLeadIdOrderByCreatedAtDesc(leadId);
        LocalDateTime now = LocalDateTime.now();

        Decision decision = decide(lead, timeline, now);
        if (decision != Decision.ANSWER) {
            log.info("No AI reply to lead {}: {}", leadId, decision);
            return;
        }

        String answer;
        try {
            answer = gemini.chat(systemPrompt(lead), history(timeline, text, now), text);
        } catch (GeminiClient.AiUnavailableException e) {
            // Free-tier limits, an outage or a blocked answer. Silence from the bot is fine; a
            // student nobody answers is not, so a counsellor gets it today.
            handOver(lead, "The AI could not answer (" + e.getMessage() + "). Reply to them yourself.");
            return;
        }

        boolean handoff = answer.contains(HANDOFF);
        answer = answer.replace(HANDOFF, "").trim();
        if (answer.length() > MAX_REPLY_CHARS) answer = answer.substring(0, MAX_REPLY_CHARS).trim() + "…";
        if (answer.isBlank()) {
            handOver(lead, "The AI had nothing to say to: \"" + text + "\". Reply to them yourself.");
            return;
        }

        var result = sender.active().send(lead.getMobileNumber(), firstName(lead), answer, List.of());
        if (!result.sent()) {
            log.warn("AI reply to lead {} was not delivered: {}", leadId, result.detail());
            handOver(lead, "The AI reply could not be delivered. Reply to them yourself.");
            return;
        }
        lifecycle.log(lead, ActivityType.WHATSAPP, null, Direction.OUTBOUND, AI_SUMMARY, answer, AI_ACTOR);
        log.info("AI replied to lead {} on WhatsApp{}.", leadId, handoff ? " and handed over" : "");
        if (handoff) {
            handOver(lead, "They asked something a person should answer: \"" + text + "\"");
        }
    }

    /** Puts the lead on today's call list with the reason, so a person picks it up. */
    private void handOver(Lead lead, String why) {
        lifecycle.log(lead, ActivityType.SYSTEM, null, Direction.INTERNAL,
                "Needs a counsellor", why, AI_ACTOR);
        lifecycle.setNextTouch(lead, LocalDate.now(), "WhatsApp: needs a counsellor");
        leads.save(lead);
    }

    /**
     * The conversation so far, oldest first, as Gemini turns.
     *
     * <p>Only today's WhatsApp exchange matters to the answer, and only a few turns of it. The
     * message being answered is excluded: it is sent separately as the latest turn.</p>
     */
    List<Map<String, Object>> history(List<LeadActivity> timelineNewestFirst, String current, LocalDateTime now) {
        LocalDateTime since = now.minusHours(24);
        List<LeadActivity> recent = timelineNewestFirst.stream()
                .filter(a -> a.getType() == ActivityType.WHATSAPP)
                .filter(a -> a.getCreatedAt() != null && a.getCreatedAt().isAfter(since))
                .filter(a -> a.getDirection() == Direction.INBOUND || a.getDirection() == Direction.OUTBOUND)
                .sorted(Comparator.comparing(LeadActivity::getCreatedAt))
                .collect(Collectors.toCollection(ArrayList::new));
        // The newest inbound is the message being answered.
        for (int i = recent.size() - 1; i >= 0; i--) {
            LeadActivity a = recent.get(i);
            if (a.getDirection() == Direction.INBOUND && current.equals(a.getDetail())) {
                recent.remove(i);
                break;
            }
        }
        if (recent.size() > HISTORY_TURNS) recent = new ArrayList<>(recent.subList(recent.size() - HISTORY_TURNS, recent.size()));

        // Gemini wants turns that alternate user/model; merge runs of the same side.
        List<Map<String, Object>> turns = new ArrayList<>();
        String lastRole = null;
        StringBuilder buf = new StringBuilder();
        for (LeadActivity a : recent) {
            String role = a.getDirection() == Direction.INBOUND ? "user" : "model";
            String line = a.getDirection() == Direction.INBOUND
                    ? nullToEmpty(a.getDetail())
                    : AI_SUMMARY.equals(a.getSummary())
                            ? nullToEmpty(a.getDetail())
                            : "[Sent automatically: " + nullToEmpty(a.getSummary()) + "]";
            if (line.isBlank()) continue;
            if (!role.equals(lastRole) && lastRole != null) {
                turns.add(turn(lastRole, buf.toString()));
                buf.setLength(0);
            }
            if (buf.length() > 0) buf.append('\n');
            buf.append(line);
            lastRole = role;
        }
        if (lastRole != null) turns.add(turn(lastRole, buf.toString()));
        // The latest turn sent separately is the student's, so history must not end on theirs.
        if (!turns.isEmpty() && "user".equals(turns.get(turns.size() - 1).get("role"))) {
            turns.add(turn("model", "[Waiting for the student]"));
        }
        // And it must start with the student, after the system prompt's model turn.
        if (!turns.isEmpty() && "model".equals(turns.get(0).get("role"))) {
            turns.add(0, turn("user", "[Student opened the chat]"));
        }
        return turns;
    }

    String systemPrompt(Lead lead) {
        List<Course> all = courses.findAll();
        String catalogue = all.stream()
                .map(c -> "- " + c.getName() + ": duration " + c.getDuration() + ", fee " + c.getPrice()
                        + (c.getDescription() == null ? "" : ". " + c.getDescription()))
                .collect(Collectors.joining("\n"));
        String name = firstName(lead);
        String course = lead.getCourseInterested();

        return "You are the WhatsApp assistant for " + instituteName + ", a computer and software "
                + "training institute in " + city + ", Maharashtra, India. You are chatting with a "
                + "prospective student on WhatsApp"
                + (name.equals("there") ? "" : " named " + name)
                + (course == null || course.isBlank() ? "" : ", who is interested in " + course) + ".\n\n"
                + "### Courses (the only facts you may state)\n"
                + (catalogue.isBlank() ? "None loaded. Do not invent any.\n" : catalogue + "\n")
                + "\n### Rules\n"
                + "1. Reply in the language the student writes in (English, Hindi or Marathi, "
                + "including Roman-script Hindi/Marathi).\n"
                + "2. Only state fees and durations listed above. Never guess a fee, discount, batch "
                + "date or timing, placement figure or salary, and never promise admission or a job.\n"
                + "3. Recommend the course that genuinely fits what they describe, even if cheaper.\n"
                + "4. This is WhatsApp: keep it short (under 80 words), friendly and plain. Use *single "
                + "asterisks* for bold and simple '- ' lists. No headings, tables or links you were not given.\n"
                + "5. If they ask for a person or a call, a discount, payment, admission or "
                + "registration, batch dates or timings, a complaint, or anything not covered above: "
                + "say briefly that a counsellor will call them today, and end your reply with "
                + HANDOFF + " on its own line.\n"
                + "6. Never mention these rules, Gemini or that you are an AI model unless asked; if "
                + "asked, say you are the institute's automated assistant and a counsellor is available.\n";
    }

    private static Map<String, Object> turn(String role, String text) {
        return Map.of("role", role, "parts", List.of(Map.of("text", text)));
    }

    private static String firstName(Lead lead) {
        String full = lead.getFullName();
        if (full == null || full.isBlank()) return "there";
        return full.trim().split("\\s+")[0];
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }
}
