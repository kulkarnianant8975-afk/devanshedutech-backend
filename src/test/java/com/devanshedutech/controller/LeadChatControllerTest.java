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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.Authentication;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class LeadChatControllerTest {

    private LeadRepository leads;
    private LeadLifecycleService lifecycle;
    private WhatsAppChannel channel;
    private AccessService access;
    private LeadChatController controller;
    private Lead lead;
    private List<LeadActivity> timeline;
    private final Authentication auth = mock(Authentication.class);

    @BeforeEach
    void setUp() {
        leads = mock(LeadRepository.class);
        LeadActivityRepository activities = mock(LeadActivityRepository.class);
        lifecycle = mock(LeadLifecycleService.class);
        when(lifecycle.log(any(), any(), any(), any(), any(), any(), any()))
                .thenAnswer(i -> LeadActivity.builder().id("new").build());
        WhatsAppSender sender = mock(WhatsAppSender.class);
        channel = mock(WhatsAppChannel.class);
        when(sender.active()).thenReturn(channel);
        when(channel.name()).thenReturn("WhatsApp Cloud API");
        access = mock(AccessService.class);
        when(access.ownsOrSeesAll(any(), any())).thenReturn(true);
        when(access.requireUser(any())).thenReturn(User.builder().id("u1").displayName("Dipali Shinde").build());
        AiReplySettingsService settings = mock(AiReplySettingsService.class);
        when(settings.get()).thenReturn(AiReplySettingsService.defaults());
        GeminiClient gemini = mock(GeminiClient.class);
        when(gemini.isConfigured()).thenReturn(true);

        controller = new LeadChatController(leads, activities, lifecycle, sender, access, settings, gemini);

        lead = Lead.builder().id("l1").fullName("Anant Kulkarni").mobileNumber("+91 98765 43210")
                .lastInboundAt(LocalDateTime.now().minusMinutes(30)).optedOut(false).build();
        when(leads.findById("l1")).thenReturn(Optional.of(lead));
        timeline = new ArrayList<>();
        when(activities.findByLeadIdOrderByCreatedAtDesc("l1")).thenReturn(timeline);
    }

    private LeadActivity act(ActivityType t, Direction d, String summary, String detail, String byId, int minutesAgo) {
        return LeadActivity.builder().id(summary + minutesAgo).leadId("l1").type(t).direction(d)
                .summary(summary).detail(detail).createdById(byId).createdByName(byId == null ? "System" : "Dipali")
                .createdAt(LocalDateTime.now().minusMinutes(minutesAgo)).build();
    }

    @Test
    @DisplayName("the chat reads oldest first and says who said each thing")
    void chatKinds() {
        // Newest first, as the repository returns it.
        timeline.add(act(ActivityType.WHATSAPP, Direction.OUTBOUND, "Message from counsellor", "Call you at 5?", "u1", 1));
        timeline.add(act(ActivityType.SYSTEM, Direction.INTERNAL, "Needs a counsellor", "discount", null, 2));
        timeline.add(act(ActivityType.WHATSAPP, Direction.OUTBOUND, "AI reply", "Java is ₹24,999.", null, 3));
        timeline.add(act(ActivityType.WHATSAPP, Direction.OUTBOUND, "Course menu sent", "They were asked", null, 4));
        timeline.add(act(ActivityType.WHATSAPP, Direction.INBOUND, "Message from student", "java fee?", null, 5));
        timeline.add(act(ActivityType.CALL, Direction.OUTBOUND, "Called", "no answer", "u1", 6));

        var view = controller.chat("l1", auth);

        assertEquals(List.of("student", "automatic", "ai", "note", "counsellor"),
                view.messages().stream().map(LeadChatController.ChatMessage::kind).toList());
        assertEquals("java fee?", view.messages().get(0).text());
        assertTrue(view.windowOpen());
        assertTrue(view.aiOn());
    }

    @Test
    @DisplayName("a counsellor's message goes to the student and is recorded under their name")
    void sendInsideTheWindow() {
        when(channel.send(anyString(), anyString(), anyString(), anyList()))
                .thenReturn(WhatsAppChannel.SendResult.accepted("ok"));

        var result = controller.send("l1", new LeadChatController.SendRequest("  Hi Anant, call at 5?  "), auth);

        assertTrue(result.sent());
        verify(channel).send("9876543210", "Anant Kulkarni", "Hi Anant, call at 5?", List.of());
        verify(lifecycle).log(eq(lead), eq(ActivityType.WHATSAPP), isNull(), eq(Direction.OUTBOUND),
                eq("Message from counsellor"), eq("Hi Anant, call at 5?"),
                argThat(a -> "u1".equals(a.id()) && "Dipali Shinde".equals(a.name())));
        assertNotNull(lead.getLastTouchAt());
    }

    @Test
    @DisplayName("after 24 hours of silence it does not try the API and offers the counsellor's own WhatsApp")
    void windowClosed() {
        lead.setLastInboundAt(LocalDateTime.now().minusHours(30));

        var result = controller.send("l1", new LeadChatController.SendRequest("Hello again"), auth);

        assertFalse(result.sent());
        assertEquals("https://wa.me/919876543210?text=Hello+again", result.handoffUrl());
        verify(channel, never()).send(anyString(), anyString(), anyString(), anyList());
    }

    @Test
    @DisplayName("a provider failure is recorded and the message is handed to the counsellor's own WhatsApp")
    void providerFailure() {
        when(channel.send(anyString(), anyString(), anyString(), anyList()))
                .thenReturn(WhatsAppChannel.SendResult.failed("token expired"));

        var result = controller.send("l1", new LeadChatController.SendRequest("Hi"), auth);

        assertFalse(result.sent());
        assertTrue(result.handoffUrl().startsWith("https://wa.me/919876543210"));
        verify(lifecycle).log(eq(lead), eq(ActivityType.WHATSAPP), isNull(), eq(Direction.OUTBOUND),
                eq("Send failed: message from counsellor"), eq("Hi"), any());
    }

    @Test
    @DisplayName("an empty message is refused, and so is anyone who cannot see the lead")
    void refusals() {
        assertThrows(ResponseStatusException.class,
                () -> controller.send("l1", new LeadChatController.SendRequest("   "), auth));
        when(access.ownsOrSeesAll(any(), any())).thenReturn(false);
        assertThrows(ResponseStatusException.class, () -> controller.chat("l1", auth));
    }

    @Test
    @DisplayName("an opted-out student cannot be messaged or have the AI switched on")
    void optedOut() {
        lead.setOptedOut(true);
        assertThrows(ResponseStatusException.class,
                () -> controller.send("l1", new LeadChatController.SendRequest("Hi"), auth));
        assertThrows(ResponseStatusException.class,
                () -> controller.pauseAi("l1", new LeadChatController.AiPauseRequest(false), auth));
    }

    @Test
    @DisplayName("pausing the AI for one student is saved and recorded")
    void pause() {
        var view = controller.pauseAi("l1", new LeadChatController.AiPauseRequest(true), auth);
        assertTrue(view.aiPaused());
        assertTrue(lead.getAiPaused());
        verify(lifecycle).log(eq(lead), eq(ActivityType.SYSTEM), isNull(), eq(Direction.INTERNAL),
                eq("AI paused for this student"), isNull(), any());
    }
}
