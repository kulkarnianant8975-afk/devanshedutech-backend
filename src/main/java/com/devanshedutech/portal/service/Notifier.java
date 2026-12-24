package com.devanshedutech.portal.service;

import com.devanshedutech.channel.WhatsAppSender;
import com.devanshedutech.model.User;
import com.devanshedutech.portal.model.Assessment;
import com.devanshedutech.portal.model.Attempt;
import com.devanshedutech.portal.model.Enrolment;
import com.devanshedutech.portal.model.PortalNotice;
import com.devanshedutech.portal.model.TestSeries;
import com.devanshedutech.portal.repo.AssessmentRepository;
import com.devanshedutech.portal.repo.AttemptRepository;
import com.devanshedutech.portal.repo.EnrolmentRepository;
import com.devanshedutech.portal.repo.IntegrityEventRepository;
import com.devanshedutech.portal.repo.PortalNoticeRepository;
import com.devanshedutech.portal.repo.TestSeriesRepository;
import com.devanshedutech.repository.UserRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Tells students things: a receipt, a reminder, results being out.
 *
 * <p>Every notice is written to the portal, where the student sees it on their dashboard. It
 * is also sent on WhatsApp when {@code PORTAL_NOTIFY_WHATSAPP=true} and the existing WhatsApp
 * channel can send by itself. A notice has a key made of who, what kind and about what; the
 * database keeps that key unique, so a job that runs twice still tells a student once.</p>
 */
@Slf4j
@Service
public class Notifier {

    private final PortalNoticeRepository notices;
    private final UserRepository users;
    private final AssessmentRepository tests;
    private final TestSeriesRepository seriesRepo;
    private final AttemptRepository attempts;
    private final EnrolmentRepository enrolments;
    private final IntegrityEventRepository events;
    private final WhatsAppSender whatsapp;
    @org.springframework.beans.factory.annotation.Autowired
    private com.devanshedutech.portal.repo.StudentProfileRepository profiles;
    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.transaction.PlatformTransactionManager transactions;
    private final PortalAccess access;
    private final boolean enabled;
    private final boolean useWhatsApp;
    private final int retentionDays;

    public Notifier(PortalNoticeRepository notices, UserRepository users, AssessmentRepository tests, TestSeriesRepository seriesRepo,
                    AttemptRepository attempts, EnrolmentRepository enrolments, IntegrityEventRepository events,
                    WhatsAppSender whatsapp, PortalAccess access,
                    @Value("${app.portal.enabled:false}") boolean enabled,
                    @Value("${app.portal.notify-whatsapp:false}") boolean useWhatsApp,
                    @Value("${app.portal.integrity-retention-days:180}") int retentionDays) {
        this.notices = notices;
        this.users = users;
        this.tests = tests;
        this.seriesRepo = seriesRepo;
        this.attempts = attempts;
        this.enrolments = enrolments;
        this.events = events;
        this.whatsapp = whatsapp;
        this.access = access;
        this.enabled = enabled;
        this.useWhatsApp = useWhatsApp;
        this.retentionDays = retentionDays;
    }

    /** @return true when this was new, false when the student had already been told */
    public boolean tell(String userId, String kind, String about, String title, String body, String link) {
        String key = userId + "|" + kind + "|" + about;
        if (notices.existsByDedupeKey(key)) return false;
        try {
            // Its own transaction: this is often called just after another one has committed, where a
            // plain save would never be written, and a clash on the key must not undo the caller's work.
            org.springframework.transaction.support.TransactionTemplate fresh = new org.springframework.transaction.support.TransactionTemplate(transactions);
            fresh.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            fresh.executeWithoutResult(status -> notices.saveAndFlush(PortalNotice.builder().id(UUID.randomUUID().toString())
                    .userId(userId).kind(kind).title(title).body(body).link(link).dedupeKey(key)
                    .createdAt(access.clock().instant()).build()));
        } catch (org.springframework.dao.DataIntegrityViolationException e) {
            return false;   // another thread told them a moment ago
        }
        if (useWhatsApp && whatsapp.sendsAutomatically()) {
            // Off the request thread: a slow WhatsApp call must never hold up a submission.
            java.util.concurrent.CompletableFuture.runAsync(() -> {
                try {
                    User u = users.findById(userId).orElse(null);
                    String phone = profiles.findById(userId).map(com.devanshedutech.portal.model.StudentProfile::getPhone).orElse(null);
                    if (u != null && phone != null) whatsapp.send(phone, u.displayNameOrEmail(), title + (body == null ? "" : "\n" + body), List.of());
                } catch (RuntimeException e) {
                    log.warn("WhatsApp notice to {} was not sent: {}", userId, e.getMessage());
                }
            });
        }
        return true;
    }

    public void receipt(Attempt a, Assessment t) {
        if (t.isPractice()) return;   // practice shows its result straight away; a receipt would only be noise
        tell(a.getUserId(), "RECEIPT", a.getId(), "Submitted: " + t.getTitle(),
                "Receipt " + a.getReceiptId() + ". Keep this number.", "/portal/result/" + a.getId());
    }

    public int resultsReleased(Assessment t) {
        int told = 0;
        for (Attempt a : attempts.findByTestId(t.getId())) {
            if (a.isInProgress() || Boolean.TRUE.equals(a.getVoided())) continue;
            if (tell(a.getUserId(), "RESULT_RELEASED", t.getId(), "Results are out: " + t.getTitle(),
                    "See your marks, rank and what to practise next.", "/portal/result/" + a.getId())) told++;
        }
        return told;
    }

    public void reviewReply(String userId, String reviewId, String attemptId, String testTitle, boolean accepted) {
        tell(userId, "REVIEW_REPLY", reviewId, "Your review request was answered: " + testTitle,
                accepted ? "Your instructor agreed. Open your result to see the change." : "Your instructor has replied.", "/portal/result/" + attemptId);
    }

    /** Every ten minutes: a reminder the day before a test opens, and one three hours before it closes. */
    @Scheduled(fixedDelayString = "${app.portal.reminder-ms:600000}", initialDelayString = "60000")
    public void remind() {
        if (!enabled) return;
        Instant now = access.clock().instant();
        try {
            for (Assessment t : tests.findAll()) {
                if (!"PUBLISHED".equals(t.getStatus()) || t.isPractice()) continue;
                boolean opensSoon = t.getOpensAt() != null && t.getOpensAt().isAfter(now) && t.getOpensAt().isBefore(now.plus(Duration.ofHours(24)));
                boolean closesSoon = t.getClosesAt() != null && t.getClosesAt().isAfter(now) && t.getClosesAt().isBefore(now.plus(Duration.ofHours(3)))
                        && (t.getOpensAt() == null || !t.getOpensAt().isAfter(now));
                if (!opensSoon && !closesSoon) continue;
                TestSeries series = seriesRepo.findById(t.getSeriesId()).orElse(null);
                if (series == null) continue;
                java.util.Set<String> sat = closesSoon ? attempts.findByTestId(t.getId()).stream().map(Attempt::getUserId)
                        .collect(java.util.stream.Collectors.toSet()) : java.util.Set.of();
                for (Enrolment e : enrolments.findByCourseId(t.getCourseId())) {
                    if (!e.isUsable(access.today()) || (series.getBatchId() != null && !series.getBatchId().equals(e.getBatchId()))) continue;
                    if (opensSoon) tell(e.getUserId(), "TEST_OPENS", t.getId(), "Test tomorrow: " + t.getTitle(), "Open the portal for the time and the rules.", "/portal/test/" + t.getId());
                    else if (!sat.contains(e.getUserId())) tell(e.getUserId(), "TEST_CLOSING", t.getId(), "Closing soon: " + t.getTitle(), "You have not taken this test yet. It closes within three hours.", "/portal/test/" + t.getId());
                }
            }
        } catch (RuntimeException e) {
            log.error("Portal reminders failed", e);
        }
    }

    /** Once a day: integrity events older than the retention period are deleted. */
    @Scheduled(cron = "${app.portal.retention-cron:0 40 3 * * *}", zone = "${app.crm.timezone:Asia/Kolkata}")
    @Transactional
    public void retention() {
        if (!enabled || retentionDays <= 0) return;
        int removed = events.deleteOlderThan(access.clock().instant().minus(Duration.ofDays(retentionDays)));
        if (removed > 0) log.info("Portal retention removed {} integrity event(s) older than {} days", removed, retentionDays);
    }
}
