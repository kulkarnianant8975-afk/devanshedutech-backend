package com.devanshedutech.service;

import com.devanshedutech.ai.GeminiClient;
import com.devanshedutech.channel.WhatsAppChannel;
import com.devanshedutech.channel.WhatsAppSender;
import com.devanshedutech.model.Course;
import com.devanshedutech.model.Lead;
import com.devanshedutech.model.LeadActivity;
import com.devanshedutech.model.crm.ActivityType;
import com.devanshedutech.model.crm.Direction;
import com.devanshedutech.repository.CourseRepository;
import com.devanshedutech.repository.LeadActivityRepository;
import com.devanshedutech.repository.LeadRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class WhatsAppAiReplyServiceTest {

    private LeadRepository leads;
    private LeadLifecycleService lifecycle;
    private LeadActivityRepository activities;
    private GeminiClient gemini;
    private WhatsAppChannel channel;
    private WhatsAppAiReplyService service;
    private Lead lead;
    private List<LeadActivity> timeline;
    private AiReplySettingsService settings;
    private CourseRepository courses;

    @BeforeEach
    void setUp() {
        leads = mock(LeadRepository.class);
        lifecycle = mock(LeadLifecycleService.class);
        activities = mock(LeadActivityRepository.class);
        CourseRepository courses = mock(CourseRepository.class);
        when(courses.findAll()).thenReturn(List.of(Course.builder().id("4")
                .name("Full Stack Java Development").duration("6 Months").price("₹24,999").build()));
        gemini = mock(GeminiClient.class);
        when(gemini.isConfigured()).thenReturn(true);
        WhatsAppSender sender = mock(WhatsAppSender.class);
        channel = mock(WhatsAppChannel.class);
        when(sender.active()).thenReturn(channel);
        when(channel.send(anyString(), anyString(), anyString(), anyList()))
                .thenReturn(WhatsAppChannel.SendResult.accepted("ok"));

        settings = mock(AiReplySettingsService.class);
        when(settings.get()).thenReturn(AiReplySettingsService.defaults());
        this.courses = courses;
        service = new WhatsAppAiReplyService(leads, lifecycle, activities, courses, gemini, sender, Runnable::run, settings);

        lead = Lead.builder().id("l1").fullName("Rohit Patil").mobileNumber("919876543210").optedOut(false).build();
        when(leads.findById("l1")).thenReturn(Optional.of(lead));
        timeline = new ArrayList<>();
        when(activities.findByLeadIdOrderByCreatedAtDesc("l1")).thenReturn(timeline);
    }

    private LeadActivity act(Direction d, String summary, String detail, String byId, LocalDateTime at) {
        return LeadActivity.builder().id(java.util.UUID.randomUUID().toString()).leadId("l1")
                .type(ActivityType.WHATSAPP).direction(d).summary(summary).detail(detail)
                .createdById(byId).createdAt(at).build();
    }

    @Test
    @DisplayName("answers a typed question and records the answer on the timeline")
    void answers() {
        when(gemini.chat(anyString(), anyList(), eq("java fee?"))).thenReturn("Java is *₹24,999* for 6 months.");

        service.replyLater("l1", "java fee?", false);

        verify(channel).send("919876543210", "Rohit", "Java is *₹24,999* for 6 months.", List.of());
        verify(lifecycle).log(eq(lead), eq(ActivityType.WHATSAPP), isNull(), eq(Direction.OUTBOUND),
                eq(WhatsAppAiReplyService.AI_SUMMARY), eq("Java is *₹24,999* for 6 months."), any());
        verify(lifecycle, never()).setNextTouch(any(), any(), any());
    }

    @Test
    @DisplayName("stays silent while a counsellor is talking to the student")
    void standsBackForCounsellors() {
        timeline.add(act(Direction.OUTBOUND, "Message sent", "Hi Rohit, Madhav here", "user-7",
                LocalDateTime.now().minusHours(2)));

        service.replyLater("l1", "what time is the class?", false);

        verify(gemini, never()).chat(anyString(), anyList(), anyString());
        verify(channel, never()).send(anyString(), anyString(), anyString(), anyList());
    }

    @Test
    @DisplayName("a counsellor message from yesterday does not silence it")
    void oldCounsellorMessagesDoNotCount() {
        timeline.add(act(Direction.OUTBOUND, "Message sent", "Hi", "user-7", LocalDateTime.now().minusHours(30)));
        assertEquals(WhatsAppAiReplyService.Decision.ANSWER, service.decide(lead, timeline, LocalDateTime.now()));
    }

    @Test
    @DisplayName("the bot's own messages and automatic packs are not mistaken for a counsellor")
    void automationIsNotACounsellor() {
        timeline.add(act(Direction.OUTBOUND, WhatsAppAiReplyService.AI_SUMMARY, "earlier answer", null,
                LocalDateTime.now().minusMinutes(5)));
        timeline.add(act(Direction.OUTBOUND, "Course menu sent", "", null, LocalDateTime.now().minusMinutes(9)));
        assertEquals(WhatsAppAiReplyService.Decision.ANSWER, service.decide(lead, timeline, LocalDateTime.now()));
    }

    @Test
    @DisplayName("never answers a student who opted out")
    void optOut() {
        lead.setOptedOut(true);
        assertEquals(WhatsAppAiReplyService.Decision.OPTED_OUT, service.decide(lead, timeline, LocalDateTime.now()));
    }

    @Test
    @DisplayName("stops at the daily limit for one student")
    void dailyLimit() {
        for (int i = 0; i < 25; i++) {
            timeline.add(act(Direction.OUTBOUND, WhatsAppAiReplyService.AI_SUMMARY, "a" + i, null,
                    LocalDateTime.now().minusMinutes(i)));
        }
        assertEquals(WhatsAppAiReplyService.Decision.DAILY_LIMIT, service.decide(lead, timeline, LocalDateTime.now()));
    }

    @Test
    @DisplayName("hands over to a counsellor when the model asks to, without sending the marker")
    void handsOver() {
        when(gemini.chat(anyString(), anyList(), anyString()))
                .thenReturn("A counsellor will call you today about the discount.\n[HANDOFF]");

        service.replyLater("l1", "can I get a discount?", false);

        verify(channel).send(anyString(), anyString(), eq("A counsellor will call you today about the discount."), anyList());
        verify(lifecycle).setNextTouch(eq(lead), any(), anyString());
    }

    @Test
    @DisplayName("if Gemini fails, nothing is sent and a counsellor gets the student today")
    void modelFailureHandsOver() {
        when(gemini.chat(anyString(), anyList(), anyString()))
                .thenThrow(new GeminiClient.AiUnavailableException("quota"));

        service.replyLater("l1", "fees?", false);

        verify(channel, never()).send(anyString(), anyString(), anyString(), anyList());
        verify(lifecycle).setNextTouch(eq(lead), any(), anyString());
    }

    @Test
    @DisplayName("acknowledgements are not worth a model call")
    void acknowledgementsAreIgnored() {
        assertFalse(WhatsAppAiReplyService.worthAnswering("ok"));
        assertFalse(WhatsAppAiReplyService.worthAnswering("Thanks!"));
        assertFalse(WhatsAppAiReplyService.worthAnswering("👍"));
        assertTrue(WhatsAppAiReplyService.worthAnswering("fees kitni hai"));
        assertTrue(WhatsAppAiReplyService.worthAnswering("ok?"));

        service.replyLater("l1", "ok", false);
        verify(gemini, never()).chat(anyString(), anyList(), anyString());
    }

    @Test
    @DisplayName("an opening hello is not a question; a real one is")
    void questions() {
        assertFalse(WhatsAppAiReplyService.isQuestion("hi"));
        assertFalse(WhatsAppAiReplyService.isQuestion("hello sir"));
        assertTrue(WhatsAppAiReplyService.isQuestion("fees?"));
        assertTrue(WhatsAppAiReplyService.isQuestion("I want to learn python course"));
    }

    @Test
    @DisplayName("history alternates student and assistant, starts with the student and leaves out the question being answered")
    void historyShape() {
        LocalDateTime now = LocalDateTime.now();
        // Newest first, as the repository returns it.
        timeline.add(act(Direction.INBOUND, "Message from student", "is there a weekend batch", null, now.minusSeconds(1)));
        timeline.add(act(Direction.OUTBOUND, WhatsAppAiReplyService.AI_SUMMARY, "Java is 6 months.", null, now.minusMinutes(2)));
        timeline.add(act(Direction.INBOUND, "Message from student", "how long is java", null, now.minusMinutes(3)));
        timeline.add(act(Direction.OUTBOUND, "Course menu sent", "", null, now.minusMinutes(4)));
        timeline.add(act(Direction.INBOUND, "Message from student", "hi", null, now.minusMinutes(5)));
        timeline.add(act(Direction.INBOUND, "Message from student", "old", null, now.minusDays(2)));

        List<Map<String, Object>> turns = service.history(timeline, "is there a weekend batch", now);

        List<String> roles = turns.stream().map(t -> (String) t.get("role")).toList();
        assertEquals(List.of("user", "model", "user", "model"), roles);
        String all = turns.toString();
        assertFalse(all.contains("weekend batch"), "the current question is sent separately");
        assertFalse(all.contains("old"), "only the last day matters");
        assertTrue(all.contains("[Sent automatically: Course menu sent]"));
    }

    @Test
    @DisplayName("the prompt carries the catalogue's own fee and the hand-over rule")
    void promptIsGrounded() {
        String prompt = service.systemPrompt(lead, AiReplySettingsService.defaults());
        assertTrue(prompt.contains("Full Stack Java Development: duration 6 Months, ₹24,999"));
        assertTrue(prompt.contains(WhatsAppAiReplyService.HANDOFF));
        assertTrue(prompt.contains("named Rohit"));
    }

    @Test
    @DisplayName("a zero or missing fee is never presented as free")
    void zeroFeesAreNotFree() {
        assertEquals("fee not listed (a counsellor will share it)",
                WhatsAppAiReplyService.feeFor(Course.builder().name("DS").price("0").build()));
        assertEquals("fee not listed (a counsellor will share it)",
                WhatsAppAiReplyService.feeFor(Course.builder().name("DS").price("").build()));
        assertEquals("₹35000", WhatsAppAiReplyService.feeFor(Course.builder().name("AI").price("35000").build()));
        assertEquals("₹19,999", WhatsAppAiReplyService.feeFor(Course.builder().name("Py").price("₹19,999").build()));

        when(courses.findAll()).thenReturn(List.of(Course.builder().id("x").name("Data Science & ML")
                .duration("6 Month").price("0").description("d").build()));
        assertTrue(service.catalogueWarnings().get(0).startsWith("Data Science & ML: no fee is set"));
    }

    @Test
    @DisplayName("a counsellor can pause the AI for one student")
    void pausedForOneStudent() {
        lead.setAiPaused(true);
        assertEquals(WhatsAppAiReplyService.Decision.PAUSED_FOR_STUDENT, service.decide(lead, timeline, LocalDateTime.now()));
    }

    @Test
    @DisplayName("switching the AI off in the CRM stops every reply")
    void switchedOffInTheCrm() {
        var d = AiReplySettingsService.defaults();
        when(settings.get()).thenReturn(new AiReplySettingsService.Settings(false, true, d.knowledge(),
                d.instructions(), d.handoverTopics(), 12, 25));
        service.replyLater("l1", "java fee?", false);
        verify(gemini, never()).chat(anyString(), anyList(), anyString());
    }

    @Test
    @DisplayName("the opening message is left to the menu when the CRM says so")
    void openingAnswersCanBeTurnedOff() {
        var d = AiReplySettingsService.defaults();
        when(settings.get()).thenReturn(new AiReplySettingsService.Settings(true, false, d.knowledge(),
                d.instructions(), d.handoverTopics(), 12, 25));
        when(gemini.chat(anyString(), anyList(), anyString())).thenReturn("ok");
        service.replyLater("l1", "what is the java fee?", true);
        verify(gemini, never()).chat(anyString(), anyList(), anyString());
        service.replyLater("l1", "what is the java fee?", false);
        verify(gemini).chat(anyString(), anyList(), anyString());
    }

    @Test
    @DisplayName("quiet hours come from the CRM settings")
    void quietHoursAreConfigurable() {
        var d = AiReplySettingsService.defaults();
        when(settings.get()).thenReturn(new AiReplySettingsService.Settings(true, true, d.knowledge(),
                d.instructions(), d.handoverTopics(), 1, 25));
        timeline.add(act(Direction.OUTBOUND, "Message from counsellor", "Hi", "user-7", LocalDateTime.now().minusHours(2)));
        assertEquals(WhatsAppAiReplyService.Decision.ANSWER, service.decide(lead, timeline, LocalDateTime.now()));
    }

    @Test
    @DisplayName("the preview uses the typed settings, sends nothing and reports a hand-over")
    void previewSendsNothing() {
        when(gemini.chat(anyString(), anyList(), eq("discount?"))).thenReturn("A counsellor will call.\n[HANDOFF]");
        var d = AiReplySettingsService.defaults();
        var draft = new AiReplySettingsService.Settings(true, true, "We are open on Sundays too.",
                d.instructions(), d.handoverTopics(), 12, 25);

        var p = service.preview("discount?", draft);

        assertEquals("A counsellor will call.", p.reply());
        assertTrue(p.handoff());
        verify(gemini).chat(org.mockito.ArgumentMatchers.contains("We are open on Sundays too."), anyList(), eq("discount?"));
        verify(channel, never()).send(anyString(), anyString(), anyString(), anyList());
        verify(lifecycle, never()).log(any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("the institute's knowledge and instructions reach the prompt, and the fixed rules stay")
    void settingsShapeThePrompt() {
        var d = AiReplySettingsService.defaults();
        String prompt = service.systemPrompt(lead, new AiReplySettingsService.Settings(true, true,
                "Hostel available nearby.", "Always say Namaste.", "fees", 12, 25));
        assertTrue(prompt.contains("Hostel available nearby."));
        assertTrue(prompt.contains("Always say Namaste."));
        assertTrue(prompt.contains("Hand over to a counsellor for: fees"));
        assertTrue(prompt.contains("Never guess a fee"));
    }
}
