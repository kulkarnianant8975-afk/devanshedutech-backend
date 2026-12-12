package com.devanshedutech.controller;

import com.devanshedutech.model.Lead;
import com.devanshedutech.model.LeadActivity;
import com.devanshedutech.model.crm.Direction;
import com.devanshedutech.repository.LeadActivityRepository;
import com.devanshedutech.repository.LeadRepository;
import com.devanshedutech.security.AccessService;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Every student's WhatsApp conversation in one list, newest first.
 *
 * <p>The chat itself lives on the lead; this only answers "who wrote, and who is still waiting".
 * A student whose last message is theirs is waiting for a reply — that is what a counsellor scans
 * for. A counsellor sees only their own students, exactly as on the lead screens.</p>
 */
@RestController
@RequestMapping("/api/whatsapp")
public class WhatsAppInboxController {

    /** Conversations older than this are in the lead's history, not the inbox. */
    static final Duration HORIZON = Duration.ofDays(30);
    private static final int SCAN_LIMIT = 5000;
    private static final int MAX_ROWS = 300;

    private final LeadActivityRepository activities;
    private final LeadRepository leads;
    private final AccessService access;

    public WhatsAppInboxController(LeadActivityRepository activities, LeadRepository leads, AccessService access) {
        this.activities = activities;
        this.leads = leads;
        this.access = access;
    }

    public record Conversation(String leadId, String name, String phone, String course, String owner,
                               String lastKind, String lastText, LocalDateTime lastAt,
                               boolean waiting, boolean windowOpen, boolean aiPaused, boolean optedOut,
                               int messages) {}

    public record Inbox(List<Conversation> conversations, int waiting) {}

    @GetMapping("/inbox")
    @PreAuthorize("hasAnyAuthority('PERM_LEAD_VIEW_ALL','PERM_LEAD_VIEW_OWN')")
    public Inbox inbox(@RequestParam(required = false) String q,
                       @RequestParam(required = false, defaultValue = "all") String show,
                       Authentication auth) {
        String owner = access.ownerFilter(auth);
        LocalDateTime now = LocalDateTime.now();
        List<LeadActivity> recent = activities.findWhatsAppSince(now.minus(HORIZON), PageRequest.of(0, SCAN_LIMIT));

        // Newest first already, so the first entry seen for a lead is its latest message.
        Map<String, LeadActivity> latest = new LinkedHashMap<>();
        Map<String, Integer> counts = new HashMap<>();
        for (LeadActivity a : recent) {
            if (a.getLeadId() == null) continue;
            latest.putIfAbsent(a.getLeadId(), a);
            counts.merge(a.getLeadId(), 1, Integer::sum);
        }
        Map<String, Lead> byId = leads.findAllById(latest.keySet()).stream()
                .collect(Collectors.toMap(Lead::getId, Function.identity()));

        String needle = q == null ? "" : q.trim().toLowerCase(Locale.ROOT);
        String needleDigits = needle.replaceAll("\\D", "");
        Map<String, String> ownerNames = new HashMap<>();

        List<Conversation> all = new ArrayList<>();
        for (Map.Entry<String, LeadActivity> e : latest.entrySet()) {
            Lead lead = byId.get(e.getKey());
            if (lead == null) continue;
            if (owner != null && !owner.equals(lead.getAssignedToId())) continue;
            if (!needle.isEmpty()) {
                String name = lead.getFullName() == null ? "" : lead.getFullName().toLowerCase(Locale.ROOT);
                String phone = lead.getMobileNumber() == null ? "" : lead.getMobileNumber().replaceAll("\\D", "");
                boolean hit = name.contains(needle) || (!needleDigits.isEmpty() && phone.contains(needleDigits));
                if (!hit) continue;
            }
            LeadActivity last = e.getValue();
            String kind = LeadChatController.toMessage(last).kind();
            String text = last.getDetail() == null || "automatic".equals(kind) ? last.getSummary() : last.getDetail();
            boolean waiting = last.getDirection() == Direction.INBOUND && !Boolean.TRUE.equals(lead.getOptedOut());
            boolean open = lead.getLastInboundAt() != null && lead.getLastInboundAt().plus(LeadChatController.WINDOW).isAfter(now);
            all.add(new Conversation(lead.getId(), lead.getFullName(), lead.getMobileNumber(), lead.getCourseInterested(),
                    ownerNames.computeIfAbsent(String.valueOf(lead.getAssignedToId()), k -> access.nameOf(lead.getAssignedToId())),
                    kind, trim(text), last.getCreatedAt(), waiting, open,
                    Boolean.TRUE.equals(lead.getAiPaused()), Boolean.TRUE.equals(lead.getOptedOut()),
                    counts.getOrDefault(lead.getId(), 0)));
        }

        int waiting = (int) all.stream().filter(Conversation::waiting).count();
        List<Conversation> shown = switch (show) {
            case "waiting" -> all.stream().filter(Conversation::waiting).toList();
            case "ai" -> all.stream().filter(c -> "ai".equals(c.lastKind())).toList();
            default -> all;
        };
        return new Inbox(shown.size() > MAX_ROWS ? shown.subList(0, MAX_ROWS) : shown, waiting);
    }

    private static String trim(String s) {
        if (s == null) return null;
        String one = s.replaceAll("\\s+", " ").trim();
        return one.length() > 140 ? one.substring(0, 140) + "…" : one;
    }
}
