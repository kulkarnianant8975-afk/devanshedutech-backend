package com.devanshedutech.security;

import org.springframework.session.FindByIndexNameSessionRepository;
import org.springframework.session.Session;
import org.springframework.stereotype.Service;

/** Password resets revoke every persisted browser session rather than only changing the hash. */
@Service
public class SessionRevocationService {
    private final FindByIndexNameSessionRepository<? extends Session> sessions;
    public SessionRevocationService(FindByIndexNameSessionRepository<? extends Session> sessions) {
        this.sessions = sessions;
    }
    public void revoke(String email) {
        sessions.findByIndexNameAndIndexValue(FindByIndexNameSessionRepository.PRINCIPAL_NAME_INDEX_NAME, email)
                .values().forEach(session -> sessions.deleteById(session.getId()));
    }
}
