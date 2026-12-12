package com.devanshedutech.service;

import com.devanshedutech.channel.MetaCloudChannel;
import com.devanshedutech.channel.WhatsAppChannel.SendResult;
import com.devanshedutech.channel.WhatsAppSender;
import com.devanshedutech.model.Lead;
import com.devanshedutech.model.WelcomeMessage;
import com.devanshedutech.repository.LeadRepository;
import com.devanshedutech.repository.WelcomeMessageRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class LeadWelcomeServiceTest {
    private WelcomeMessageRepository messages;
    private LeadRepository leads;
    private WhatsAppSender sender;
    private MetaCloudChannel meta;
    private LeadWelcomeService welcome;

    @BeforeEach
    void setUp() {
        messages = mock(WelcomeMessageRepository.class);
        leads = mock(LeadRepository.class);
        sender = mock(WhatsAppSender.class);
        meta = mock(MetaCloudChannel.class);
        welcome = new LeadWelcomeService(messages, leads, sender);
        ReflectionTestUtils.setField(welcome, "enabled", true);
        when(sender.metaChannel()).thenReturn(meta);
        when(meta.canSendAutomatically()).thenReturn(true);
    }

    private WelcomeMessage queued() {
        return WelcomeMessage.builder().leadId("lead-1").state("QUEUED")
                .createdAt(LocalDateTime.now()).build();
    }

    private WelcomeMessage readyJob() {
        WelcomeMessage queued = queued();
        when(messages.findTop10ByStateOrderByCreatedAtAsc("QUEUED")).thenReturn(List.of(queued));
        when(messages.claim("lead-1")).thenReturn(1);
        when(leads.findById("lead-1")).thenReturn(Optional.of(Lead.builder()
                .id("lead-1").mobileNumber("9876543210").optedOut(false).build()));
        return queued;
    }

    @Test
    void noTokenLeavesQueuedWorkUntouchedUntilConfigured() {
        when(meta.canSendAutomatically()).thenReturn(false);
        welcome.sendPending();
        verifyNoInteractions(messages, leads);
        verify(meta, never()).sendTemplate(any());
    }

    @Test
    void nonMetaChannelAndDisabledAutomationNeverClaimOrSend() {
        when(sender.metaChannel()).thenReturn(null);
        welcome.sendPending();
        when(sender.metaChannel()).thenReturn(meta);
        ReflectionTestUtils.setField(welcome, "enabled", false);
        welcome.sendPending();
        welcome.enqueue(new LeadWelcomeService.OptedInLead("lead-1"));
        verifyNoInteractions(messages, leads);
        verify(meta, never()).sendTemplate(any());
    }

    @Test
    void enqueueStoresOneDurableJobAndDuplicateEventsDoNotResetItsState() {
        when(messages.existsById("lead-1")).thenReturn(false, true);
        welcome.enqueue(new LeadWelcomeService.OptedInLead("lead-1"));
        welcome.enqueue(new LeadWelcomeService.OptedInLead("lead-1"));
        var saved = org.mockito.ArgumentCaptor.forClass(WelcomeMessage.class);
        verify(messages).save(saved.capture());
        assertEquals("lead-1", saved.getValue().getLeadId());
        assertEquals("QUEUED", saved.getValue().getState());
        assertNotNull(saved.getValue().getCreatedAt());
        verify(meta, never()).sendTemplate(any());
    }

    @Test
    void acceptedTemplateIsSentOnlyAfterAtomicClaimAndNeverSentTwice() {
        WelcomeMessage queued = readyJob();
        when(messages.claim("lead-1")).thenReturn(1, 0);
        when(meta.sendTemplate("9876543210")).thenReturn(SendResult.accepted("Accepted by Meta."));
        welcome.sendPending();
        welcome.sendPending(); // Even a stale second listing cannot win the database claim.
        var order = inOrder(messages, meta);
        order.verify(messages).claim("lead-1");
        order.verify(meta).sendTemplate("9876543210");
        verify(meta, times(1)).sendTemplate("9876543210");
        assertEquals("ACCEPTED", queued.getState());
        assertEquals("Accepted by Meta.", queued.getDetail());
        assertNotNull(queued.getCompletedAt());
        verify(messages).save(queued);
    }

    @Test
    void lostClaimDoesNotLoadLeadOrSendTemplate() {
        readyJob();
        when(messages.claim("lead-1")).thenReturn(0);
        welcome.sendPending();
        verify(leads, never()).findById(anyString());
        verify(meta, never()).sendTemplate(any());
        verify(messages, never()).save(any());
    }

    @Test
    void optedOutLeadIsCancelledWithoutContactingProvider() {
        WelcomeMessage queued = readyJob();
        when(leads.findById("lead-1")).thenReturn(Optional.of(Lead.builder().id("lead-1")
                .mobileNumber("9876543210").optedOut(true).build()));
        welcome.sendPending();
        assertEquals("CANCELLED", queued.getState());
        assertNotNull(queued.getCompletedAt());
        verify(meta, never()).sendTemplate(any());
        verify(messages).save(queued);
    }

    @Test
    void deletedLeadIsCancelledWithoutSending() {
        WelcomeMessage queued = readyJob();
        when(leads.findById("lead-1")).thenReturn(Optional.empty());
        welcome.sendPending();
        assertEquals("CANCELLED", queued.getState());
        verify(meta, never()).sendTemplate(any());
    }

    @Test
    void providerRefusalIsFailedWithoutSchedulingAnAutomaticRetry() {
        WelcomeMessage queued = readyJob();
        when(meta.sendTemplate("9876543210")).thenReturn(SendResult.failed("Token expired."));
        welcome.sendPending();
        assertEquals("FAILED", queued.getState());
        assertEquals("Token expired.", queued.getDetail());
        assertNotNull(queued.getCompletedAt());
        verify(messages).save(queued);
        verify(messages).findTop10ByStateOrderByCreatedAtAsc("QUEUED");
        verify(messages, never()).findTop10ByStateOrderByCreatedAtAsc("FAILED");
    }

    @Test
    void uncertainProviderExceptionFailsSafelyWithoutLeakingExceptionText() {
        WelcomeMessage queued = readyJob();
        when(meta.sendTemplate("9876543210")).thenThrow(new RuntimeException("secret-token"));
        welcome.sendPending();
        assertEquals("FAILED", queued.getState());
        assertFalse(queued.getDetail().contains("secret-token"));
        assertTrue(queued.getDetail().contains("Check Meta"));
        verify(meta).sendTemplate("9876543210");
        verify(messages).save(queued);
    }
}
