package com.devanshedutech.security;

import org.junit.jupiter.api.Test;
import org.springframework.session.FindByIndexNameSessionRepository;
import org.springframework.session.MapSession;
import java.util.Map;
import static org.mockito.Mockito.*;

class SessionRevocationServiceTest {
    @Test void aPasswordResetDeletesEveryBrowserSessionForTheAccount() {
        @SuppressWarnings("unchecked")
        FindByIndexNameSessionRepository<MapSession> sessions = mock(FindByIndexNameSessionRepository.class);
        MapSession first = new MapSession();
        MapSession second = new MapSession();
        when(sessions.findByIndexNameAndIndexValue(FindByIndexNameSessionRepository.PRINCIPAL_NAME_INDEX_NAME, "staff@example.com"))
                .thenReturn(Map.of(first.getId(), first, second.getId(), second));
        new SessionRevocationService(sessions).revoke("staff@example.com");
        verify(sessions).deleteById(first.getId());
        verify(sessions).deleteById(second.getId());
    }
}
