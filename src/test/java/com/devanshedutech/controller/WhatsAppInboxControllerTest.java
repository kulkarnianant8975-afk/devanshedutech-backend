package com.devanshedutech.controller;

import com.devanshedutech.model.Lead;
import com.devanshedutech.model.LeadActivity;
import com.devanshedutech.model.crm.ActivityType;
import com.devanshedutech.model.crm.Direction;
import com.devanshedutech.repository.LeadActivityRepository;
import com.devanshedutech.repository.LeadRepository;
import com.devanshedutech.security.AccessService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.Authentication;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class WhatsAppInboxControllerTest {

    private AccessService access;
    private WhatsAppInboxController controller;
    private final Authentication auth = mock(Authentication.class);

    private static LeadActivity act(String lead, Direction d, String summary, String detail, String by, int minutesAgo) {
        return LeadActivity.builder().id(lead + minutesAgo).leadId(lead).type(ActivityType.WHATSAPP)
                .direction(d).summary(summary).detail(detail).createdById(by)
                .createdAt(LocalDateTime.now().minusMinutes(minutesAgo)).build();
    }

    @BeforeEach
    void setUp() {
        LeadActivityRepository activities = mock(LeadActivityRepository.class);
        LeadRepository leads = mock(LeadRepository.class);
        access = mock(AccessService.class);
        when(access.ownerFilter(any())).thenReturn(null);
        when(access.nameOf("u1")).thenReturn("Dipali");

        // Newest first, as the query returns them.
        when(activities.findWhatsAppSince(any(), any())).thenReturn(List.of(
                act("rohit", Direction.INBOUND, "Message from student", "weekend batch?", null, 1),
                act("sneha", Direction.OUTBOUND, "AI reply", "Java is ₹24,999.", null, 3),
                act("rohit", Direction.OUTBOUND, "Course menu sent", "They were asked to pick", null, 5),
                act("sneha", Direction.INBOUND, "Message from student", "java fee?", null, 6),
                act("amit", Direction.OUTBOUND, "Message from counsellor", "Call at 5", "u1", 30)));
        when(leads.findAllById(any())).thenReturn(List.of(
                Lead.builder().id("rohit").fullName("Rohit Deshmukh").mobileNumber("919876543210").assignedToId("u1")
                        .lastInboundAt(LocalDateTime.now().minusMinutes(1)).build(),
                Lead.builder().id("sneha").fullName("Sneha Patil").mobileNumber("918888877777").assignedToId("u2")
                        .lastInboundAt(LocalDateTime.now().minusMinutes(6)).build(),
                Lead.builder().id("amit").fullName("Amit Jadhav").mobileNumber("917777766666").assignedToId("u1")
                        .lastInboundAt(LocalDateTime.now().minusDays(3)).build()));

        controller = new WhatsAppInboxController(activities, leads, access);
    }

    @Test
    @DisplayName("lists each conversation once, latest first, and marks who is waiting")
    void ordering() {
        var inbox = controller.inbox(null, "all", auth);
        assertEquals(List.of("rohit", "sneha", "amit"),
                inbox.conversations().stream().map(WhatsAppInboxController.Conversation::leadId).toList());
        var rohit = inbox.conversations().get(0);
        assertTrue(rohit.waiting());
        assertEquals("weekend batch?", rohit.lastText());
        assertEquals(2, rohit.messages());
        assertEquals("Dipali", rohit.owner());
        assertEquals("ai", inbox.conversations().get(1).lastKind());
        assertFalse(inbox.conversations().get(2).windowOpen());
        assertEquals(1, inbox.waiting());
    }

    @Test
    @DisplayName("a counsellor sees only their own students")
    void ownership() {
        when(access.ownerFilter(any())).thenReturn("u1");
        var ids = controller.inbox(null, "all", auth).conversations().stream()
                .map(WhatsAppInboxController.Conversation::leadId).toList();
        assertEquals(List.of("rohit", "amit"), ids);
    }

    @Test
    @DisplayName("filters: waiting for a reply, and answered by the AI")
    void filters() {
        assertEquals(List.of("rohit"), controller.inbox(null, "waiting", auth).conversations().stream()
                .map(WhatsAppInboxController.Conversation::leadId).toList());
        assertEquals(List.of("sneha"), controller.inbox(null, "ai", auth).conversations().stream()
                .map(WhatsAppInboxController.Conversation::leadId).toList());
    }

    @Test
    @DisplayName("search finds a student by name or by part of their number")
    void search() {
        assertEquals(List.of("sneha"), controller.inbox("sneha", "all", auth).conversations().stream()
                .map(WhatsAppInboxController.Conversation::leadId).toList());
        assertEquals(List.of("amit"), controller.inbox("77777 66", "all", auth).conversations().stream()
                .map(WhatsAppInboxController.Conversation::leadId).toList());
    }
}
