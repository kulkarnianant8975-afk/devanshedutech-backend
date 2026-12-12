package com.devanshedutech.service;

import com.devanshedutech.channel.*;
import com.devanshedutech.model.WelcomeMessage;
import com.devanshedutech.repository.*;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import java.time.LocalDateTime;

/** Database-backed work stays off enquiry and login request threads. */
@Service @RequiredArgsConstructor
public class LeadWelcomeService {
    public record OptedInLead(String leadId) {}
    private final WelcomeMessageRepository messages;
    private final LeadRepository leads;
    private final WhatsAppSender sender;
    @Value("${app.crm.whatsapp.welcome-enabled:true}")
    private boolean enabled;

    // Runs inside the capture transaction: the lead and its queued message commit together.
    @EventListener
    public void enqueue(OptedInLead event) {
        if (!enabled || messages.existsById(event.leadId())) return;
        messages.save(WelcomeMessage.builder().leadId(event.leadId()).state("QUEUED")
                .createdAt(LocalDateTime.now()).build());
    }

    @Scheduled(fixedDelayString="${app.crm.whatsapp.welcome-poll-ms:5000}")
    public void sendPending() {
        MetaCloudChannel meta = sender.metaChannel();
        if (!enabled || meta == null || !meta.canSendAutomatically()) return;
        for (WelcomeMessage queued : messages.findTop10ByStateOrderByCreatedAtAsc("QUEUED")) {
            if (messages.claim(queued.getLeadId()) != 1) continue;
            var lead = leads.findById(queued.getLeadId()).orElse(null);
            if (lead == null || Boolean.TRUE.equals(lead.getOptedOut())) {
                finish(queued, "CANCELLED", "Lead removed or opted out before sending.");
                continue;
            }
            // An approved template is required for a first contact. Do not send free-form AI text.
            try {
                var result = meta.sendTemplate(lead.getMobileNumber());
                finish(queued, result.sent() ? "ACCEPTED" : "FAILED", result.detail());
            } catch (RuntimeException e) {
                finish(queued, "FAILED", "Sending could not be confirmed. Check Meta before sending again.");
            }
        }
    }

    private void finish(WelcomeMessage message, String state, String detail) {
        message.setState(state);
        message.setDetail(detail);
        message.setCompletedAt(LocalDateTime.now());
        messages.save(message);
    }
}
