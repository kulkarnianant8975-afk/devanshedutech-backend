package com.devanshedutech.controller;

import com.devanshedutech.ai.GeminiClient;
import com.devanshedutech.channel.WhatsAppChannel;
import com.devanshedutech.channel.WhatsAppSender;
import com.devanshedutech.model.Lead;
import com.devanshedutech.model.LeadActivity;
import com.devanshedutech.model.User;
import com.devanshedutech.model.crm.ActivityType;
import com.devanshedutech.model.crm.Direction;
import com.devanshedutech.repository.LeadActivityRepository;
import com.devanshedutech.repository.LeadRepository;
import com.devanshedutech.security.AccessService;
import com.devanshedutech.service.AiReplySettingsService;
import com.devanshedutech.service.LeadLifecycleService;
import com.devanshedutech.service.WhatsAppAiReplyService;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;

/**
 * A student's WhatsApp conversation as a chat, and a box to reply in it.
 *
 * <p>The messages are the lead's own timeline entries — nothing is stored twice — read as what a
 * counsellor needs: who said it (the student, a counsellor, the AI, or an automatic pack) and
 * whether WhatsApp will still let a typed reply through.</p>
 *
 * <p>A counsellor's reply is recorded with their name, and that alone quiets the AI for the
 * configured hours: once a person is talking, the machine steps back.</p>
 */
@RestController
@RequestMapping("/api/leads")
public class LeadChatController {

    /** WhatsApp's own rule: typed messages only within 24 hours of the student's last one. */
    static final Duration WINDOW = Duration.ofHours(24);
    private static final int MAX_MESSAGES = 200;
    private static final int MAX_TEXT = 4000;

    private final LeadRepository leads;
    private final LeadActivityRepository activities;
    private final LeadLifecycleService lifecycle;
    private final WhatsAppSender sender;
    private final AccessService access;
    private final AiReplySettingsService aiSettings;
    private final GeminiClient gemini;

    public LeadChatController(LeadRepository leads, LeadActivityRepository activities,
                              LeadLifecycleService lifecycle, WhatsAppSender sender, AccessService access,
                              AiReplySettingsService aiSettings, GeminiClient gemini) {
        this.leads = leads;
        this.activities = activities;
        this.lifecycle = lifecycle;
        this.sender = sender;
        this.access = access;
        this.aiSettings = aiSettings;
        this.gemini = gemini;
    }

    /** student | counsellor | ai | automatic | note */
    public record ChatMessage(String id, String kind, String text, String label, String by,
                              LocalDateTime at, String status) {}

    public record ChatView(List<ChatMessage> messages, boolean windowOpen, LocalDateTime windowClosesAt,
                           boolean aiOn, boolean aiPaused, String channel) {}

    @GetMapping("/{id}/whatsapp")
    @PreAuthorize("hasAnyAuthority('PERM_LEAD_VIEW_ALL','PERM_LEAD_VIEW_OWN')")
    public ChatView chat(@PathVariable String id, Authentication auth) {
        return view(readable(id, auth));
    }

    ChatView view(Lead lead) {
        List<ChatMessage> messages = activities.findByLeadIdOrderByCreatedAtDesc(lead.getId()).stream()
                .filter(a -> a.getType() == ActivityType.WHATSAPP
                        || (a.getType() == ActivityType.SYSTEM && "Needs a counsellor".equals(a.getSummary())))
                .limit(MAX_MESSAGES)
                .sorted(Comparator.comparing(LeadActivity::getCreatedAt,
                        Comparator.nullsFirst(Comparator.naturalOrder())))
                .map(LeadChatController::toMessage)
                .toList();
        LocalDateTime closes = lead.getLastInboundAt() == null ? null : lead.getLastInboundAt().plus(WINDOW);
        boolean open = closes != null && closes.isAfter(LocalDateTime.now());
        boolean aiOn = gemini.isConfigured() && Boolean.TRUE.equals(aiSettings.get().enabled());
        return new ChatView(messages, open, closes, aiOn, Boolean.TRUE.equals(lead.getAiPaused()),
                sender.active().name());
    }

    static ChatMessage toMessage(LeadActivity a) {
        String kind;
        String text = a.getDetail();
        String label = null;
        if (a.getType() == ActivityType.SYSTEM) {
            kind = "note";
            label = a.getSummary();
        } else if (a.getDirection() == Direction.INBOUND) {
            kind = "student";
        } else if (WhatsAppAiReplyService.AI_SUMMARY.equals(a.getSummary())) {
            kind = "ai";
        } else if (a.getCreatedById() != null) {
            kind = "counsellor";
            if (!"Message from counsellor".equals(a.getSummary())) label = a.getSummary();
        } else {
            kind = "automatic";
            label = a.getSummary();
        }
        return new ChatMessage(a.getId(), kind, text, label, a.getCreatedByName(), a.getCreatedAt(),
                a.getDeliveryStatus());
    }

    public record SendRequest(String text) {}

    /** sent: delivered to WhatsApp. Otherwise handoffUrl opens the counsellor's own WhatsApp. */
    public record SendResult(boolean sent, String detail, String handoffUrl, ChatView chat) {}

    @PostMapping("/{id}/whatsapp")
    @PreAuthorize("hasAuthority('PERM_LEAD_EDIT')")
    @Transactional
    public SendResult send(@PathVariable String id, @RequestBody SendRequest request, Authentication auth) {
        Lead lead = writable(id, auth);
        String text = request == null || request.text() == null ? "" : request.text().strip();
        if (text.isEmpty()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Type a message first.");
        if (text.length() > MAX_TEXT) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "WhatsApp messages must be under 4,000 characters.");
        }
        User me = access.requireUser(auth);
        LeadLifecycleService.Actor actor = new LeadLifecycleService.Actor(me.getId(), me.displayNameOrEmail());

        LocalDateTime last = lead.getLastInboundAt();
        boolean windowOpen = last != null && last.plus(WINDOW).isAfter(LocalDateTime.now());
        if (!windowOpen) {
            // The API would refuse it; the counsellor's own phone will not.
            return new SendResult(false, "The student has not messaged in the last 24 hours, so WhatsApp "
                    + "only allows an approved template from here. Send a pack, call them, or send this "
                    + "from your own WhatsApp.", manualLink(lead, text), view(lead));
        }

        WhatsAppChannel.SendResult result = sender.active().send(
                Lead.normalizePhone(lead.getMobileNumber()), lead.getFullName(), text, List.of());
        if (result.sent()) {
            var entry = lifecycle.log(lead, ActivityType.WHATSAPP, null, Direction.OUTBOUND,
                    "Message from counsellor", text, actor);
            entry.setDeliveryStatus("sent");
            LocalDateTime now = LocalDateTime.now();
            lead.setLastTouchAt(now);
            lead.setLastTouchNote("Messaged on WhatsApp");
            if (lead.getFirstRespondedAt() == null) lead.setFirstRespondedAt(now);
            leads.save(lead);
            return new SendResult(true, "Sent.", null, view(lead));
        }
        if (result.handoffUrl() != null) {
            return new SendResult(false, result.detail(), result.handoffUrl(), view(lead));
        }
        var failed = lifecycle.log(lead, ActivityType.WHATSAPP, null, Direction.OUTBOUND,
                "Send failed: message from counsellor", text, actor);
        failed.setDeliveryStatus("failed");
        return new SendResult(false, result.detail() + " Opening it in your own WhatsApp instead.",
                manualLink(lead, text), view(lead));
    }

    public record AiPauseRequest(Boolean paused) {}

    /** Switches the AI off (or back on) for this student only. */
    @PatchMapping("/{id}/ai")
    @PreAuthorize("hasAuthority('PERM_LEAD_EDIT')")
    @Transactional
    public ChatView pauseAi(@PathVariable String id, @RequestBody AiPauseRequest request, Authentication auth) {
        Lead lead = writable(id, auth);
        boolean paused = request != null && Boolean.TRUE.equals(request.paused());
        lead.setAiPaused(paused);
        leads.save(lead);
        User me = access.requireUser(auth);
        lifecycle.log(lead, ActivityType.SYSTEM, null, Direction.INTERNAL,
                paused ? "AI paused for this student" : "AI resumed for this student", null,
                new LeadLifecycleService.Actor(me.getId(), me.displayNameOrEmail()));
        return view(lead);
    }

    private static String manualLink(Lead lead, String text) {
        String to = Lead.normalizePhone(lead.getMobileNumber());
        if (to == null) return null;
        String withCountry = to.length() == 10 ? "91" + to : to;
        return "https://wa.me/" + withCountry + "?text=" + URLEncoder.encode(text, StandardCharsets.UTF_8);
    }

    /** Same ownership rule as the lead screens: 404 rather than 403, so nothing is confirmed. */
    private Lead readable(String id, Authentication auth) {
        Lead lead = leads.findById(id).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "That lead no longer exists."));
        if (!access.ownsOrSeesAll(auth, lead.getAssignedToId())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "That lead no longer exists.");
        }
        return lead;
    }

    private Lead writable(String id, Authentication auth) {
        Lead lead = readable(id, auth);
        if (Boolean.TRUE.equals(lead.getOptedOut())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "This student asked not to be contacted. Their record is read-only.");
        }
        return lead;
    }
}
