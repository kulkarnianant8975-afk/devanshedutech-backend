package com.devanshedutech.service;

import com.devanshedutech.model.AppSetting;
import com.devanshedutech.repository.AppSettingRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.nio.charset.StandardCharsets;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AiReplySettingsServiceTest {

    @Test
    @DisplayName("with nothing saved, the defaults from the institute's own website apply")
    void defaultsWhenNothingSaved() {
        AppSettingRepository repo = mock(AppSettingRepository.class);
        when(repo.findById(AiReplySettingsService.KEY)).thenReturn(Optional.empty());
        var s = new AiReplySettingsService(repo).get();
        assertTrue(s.enabled());
        assertTrue(s.knowledge().contains("Mantri Complex"));
        assertEquals(12, s.quietHours());
    }

    @Test
    @DisplayName("what is saved is what is read back, and limits are kept sane")
    void roundTrip() {
        AppSettingRepository repo = mock(AppSettingRepository.class);
        var service = new AiReplySettingsService(repo);
        service.save(new AiReplySettingsService.Settings(false, false, "K", "I", "H", 500, 0));

        ArgumentCaptor<AppSetting> saved = ArgumentCaptor.forClass(AppSetting.class);
        verify(repo).save(saved.capture());
        when(repo.findById(AiReplySettingsService.KEY)).thenReturn(Optional.of(saved.getValue()));

        var s = service.get();
        assertFalse(s.enabled());
        assertFalse(s.answerFirstMessage());
        assertEquals("K", s.knowledge());
        assertEquals(72, s.quietHours());
        assertEquals(1, s.maxPerDay());
    }

    @Test
    @DisplayName("blank fields fall back to the defaults instead of leaving the AI with nothing")
    void blanksFallBack() {
        var s = new AiReplySettingsService.Settings(true, true, "  ", null, "", null, null).withDefaults();
        assertEquals(AiReplySettingsService.defaults().knowledge(), s.knowledge());
        assertEquals(AiReplySettingsService.defaults().handoverTopics(), s.handoverTopics());
    }

    @Test
    @DisplayName("a damaged row does not take WhatsApp replies down")
    void damagedRow() {
        AppSettingRepository repo = mock(AppSettingRepository.class);
        when(repo.findById(AiReplySettingsService.KEY)).thenReturn(Optional.of(AppSetting.builder()
                .settingKey(AiReplySettingsService.KEY).settingValue("{not json".getBytes(StandardCharsets.UTF_8)).build()));
        assertEquals(AiReplySettingsService.defaults(), new AiReplySettingsService(repo).get());
    }

    @Test
    @DisplayName("an enormous knowledge base is refused")
    void tooLong() {
        var service = new AiReplySettingsService(mock(AppSettingRepository.class));
        assertThrows(IllegalArgumentException.class, () -> service.save(
                new AiReplySettingsService.Settings(true, true, "x".repeat(9000), null, null, null, null)));
    }
}
