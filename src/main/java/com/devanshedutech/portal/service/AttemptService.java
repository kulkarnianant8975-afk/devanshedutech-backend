package com.devanshedutech.portal.service;

import com.devanshedutech.model.User;
import com.devanshedutech.portal.model.Assessment;
import com.devanshedutech.portal.model.Attempt;
import com.devanshedutech.portal.model.AttemptAnswer;
import com.devanshedutech.portal.model.Enrolment;
import com.devanshedutech.portal.model.ExecutionJob;
import com.devanshedutech.portal.model.IntegrityEvent;
import com.devanshedutech.portal.model.Kinds;
import com.devanshedutech.portal.model.Paper;
import com.devanshedutech.portal.model.Question;
import com.devanshedutech.portal.model.ScoreChange;
import com.devanshedutech.portal.model.TestSeries;
import com.devanshedutech.portal.repo.AssessmentRepository;
import com.devanshedutech.portal.repo.AttemptAnswerRepository;
import com.devanshedutech.portal.repo.AttemptRepository;
import com.devanshedutech.portal.repo.ExecutionJobRepository;
import com.devanshedutech.portal.repo.ExemptionRepository;
import com.devanshedutech.portal.repo.IntegrityEventRepository;
import com.devanshedutech.portal.repo.QuestionRepository;
import com.devanshedutech.portal.repo.ScoreChangeRepository;
import com.devanshedutech.portal.repo.TestSeriesRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * The life of an attempt: start, answer, submit, grade.
 *
 * <p>Three rules shape everything here. The server's clock is the only clock, so a deadline is
 * decided when the attempt starts and never by the browser. What has been saved is what counts,
 * so an attempt can be finished without the browser at all. And every finishing step can be
 * repeated safely, because a student pressing Submit twice, a retry after a lost reply and the
 * expiry job may all arrive together.</p>
 */
@Slf4j
@Service
public class AttemptService {

    /** A save that left the browser before the deadline is still accepted for this long after it. */
    static final Duration SAVE_GRACE = Duration.ofSeconds(5);
    /** Without a heartbeat for this long, the previous browser is treated as gone. */
    static final Duration LEASE_LIVE = Duration.ofSeconds(45);
    /** Browser events this close together are one incident: leaving fullscreen also blurs and hides. */
    static final Duration MERGE_WINDOW = Duration.ofSeconds(10);
    static final int MAX_TEXT = 20_000;
    static final int MAX_CODE = 100_000;

    /**
     * What counts as leaving the test. WINDOW_LEFT is the test's window losing focus for more
     * than a moment while still on screen: another program, another browser window, a second
     * monitor. The owner's rule for exams (26 Dec 2026) is that this is warned and counted like
     * a change of tab; before that it was only noted, and students could Alt+Tab unseen.
     */
    private static final Set<String> INTEGRITY_TYPES = Set.of("VISIBILITY_HIDDEN", "FULLSCREEN_EXIT", "CONFLICTING_SESSION", "WINDOW_LEFT",
            "CAMERA_PHONE", "CAMERA_PEOPLE", "CAMERA_NO_FACE", "CAMERA_OFF");
    private static final Set<String> WEAK_TYPES = Set.of("WINDOW_BLUR", "CLIPBOARD_BLOCKED",
            "CAMERA_LOOKING_AWAY", "CAMERA_ON", "CAMERA_NONE", "CAMERA_NO_AI");

    /** What the student is told happened, by kind of event. */
    private static String lead(String type) {
        return switch (type) {
            case "CAMERA_PHONE" -> "The camera saw a phone.";
            case "CAMERA_PEOPLE" -> "The camera saw another person with you.";
            case "CAMERA_NO_FACE" -> "The camera could not see you at your seat.";
            case "CAMERA_OFF" -> "The camera was switched off or covered.";
            default -> "You left the test.";
        };
    }
    private static final Set<String> NETWORK_TYPES = Set.of("OFFLINE", "RECONNECT");

    private final AssessmentRepository tests;
    private final TestSeriesRepository seriesRepo;
    private final QuestionRepository questions;
    private final AttemptRepository attempts;
    private final AttemptAnswerRepository answers;
    private final IntegrityEventRepository events;
    private final ExemptionRepository exemptions;
    private final ScoreChangeRepository changes;
    private final ExecutionJobRepository jobs;
    private final PortalAccess access;
    private final SecureRandom random = new SecureRandom();
    @org.springframework.beans.factory.annotation.Autowired @org.springframework.context.annotation.Lazy
    private Notifier notifier;
    @org.springframework.beans.factory.annotation.Autowired
    private com.devanshedutech.portal.repo.AccommodationRepository accommodations;

    public AttemptService(AssessmentRepository tests, TestSeriesRepository seriesRepo, QuestionRepository questions,
                          AttemptRepository attempts, AttemptAnswerRepository answers,
                          IntegrityEventRepository events, ExemptionRepository exemptions,
                          ScoreChangeRepository changes, ExecutionJobRepository jobs, PortalAccess access) {
        this.tests = tests;
        this.seriesRepo = seriesRepo;
        this.questions = questions;
        this.attempts = attempts;
        this.answers = answers;
        this.events = events;
        this.exemptions = exemptions;
        this.changes = changes;
        this.jobs = jobs;
        this.access = access;
    }

    private Instant now() { return access.clock().instant(); }

    // ------------------------------------------------------------------ what a student may do with a test

    /**
     * @param state  UPCOMING, AVAILABLE, IN_PROGRESS, ATTEMPTED, MISSED, EXEMPT or LOCKED
     * @param reason shown to the student when they cannot start
     */
    public record Gate(String state, String reason, boolean canStart, int attemptsUsed, int attemptsAllowed,
                       String resumeAttemptId) {}

    public Gate gate(Assessment t, Enrolment enrolment, List<Attempt> mine, boolean exempt) {
        Instant now = now();
        List<Attempt> counted = mine.stream().filter(a -> !Boolean.TRUE.equals(a.getVoided())).toList();
        int used = counted.size();
        int allowed = t.getMaxAttempts();
        Attempt open = counted.stream().filter(a -> a.isInProgress() && now.isBefore(a.getDeadlineAt())).findFirst().orElse(null);
        if (open != null) return new Gate("IN_PROGRESS", null, true, used, allowed, open.getId());

        boolean usable = enrolment.isUsable(access.today());
        if (!usable) {
            String why = "PAUSED".equals(enrolment.getStatus())
                    ? "Your access to this course is paused. Speak to the office."
                    : "Your access to this course has ended.";
            return new Gate(used > 0 ? "ATTEMPTED" : "LOCKED", why, false, used, allowed, null);
        }
        if ("FREE".equals(enrolment.getAccessType()) && !Boolean.TRUE.equals(t.getFreeAccess())) {
            return new Gate("LOCKED", "This test is part of the paid course.", false, used, allowed, null);
        }
        if (t.getOpensAt() != null && now.isBefore(t.getOpensAt())) {
            return new Gate("UPCOMING", "Not open yet.", false, used, allowed, null);
        }
        if (t.isClosed(now)) {
            if (used > 0) return new Gate("ATTEMPTED", "This test has closed.", false, used, allowed, null);
            if (exempt) return new Gate("EXEMPT", "You were excused from this test.", false, used, allowed, null);
            return new Gate("MISSED", "This test closed before you started it.", false, used, allowed, null);
        }
        if (used >= allowed) {
            return new Gate("ATTEMPTED", allowed == 1 ? "You have taken this test." : "You have used all " + allowed + " attempts.",
                    false, used, allowed, null);
        }
        return new Gate("AVAILABLE", null, true, used, allowed, null);
    }

    /** A published test the student is enrolled for, or a refusal that gives nothing away. */
    public Assessment requireVisibleTest(String userId, String testId) {
        Assessment t = tests.findById(testId).filter(x -> !"DRAFT".equals(x.getStatus())).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "That test does not exist."));
        Enrolment e = access.requireEnrolment(userId, t.getCourseId());
        TestSeries series = seriesRepo.findById(t.getSeriesId()).orElseThrow();
        if (series.getBatchId() != null && !series.getBatchId().equals(e.getBatchId())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "This test is for a different batch.");
        }
        return t;
    }

    /** Which kinds of lab a test contains, so a student can be told to use a large screen before the timer starts. */
    public List<String> labTypesOf(Assessment t) {
        return configOf(t).sectionsOrEmpty().stream()
                .flatMap(s -> (s.items() == null ? List.<Paper.Item>of() : s.items()).stream())
                .map(i -> questions.findById(i.questionId()).map(Question::getType).orElse(""))
                .filter(Kinds.LAB_TYPES::contains).distinct().sorted().toList();
    }

    // ------------------------------------------------------------------ start and resume

    public record Started(Attempt attempt, boolean resumed) {}

    @Transactional(noRollbackFor = PortalProblem.class)
    public Started start(User student, String testId, boolean takeover) {
        Assessment t = requireVisibleTest(student.getId(), testId);
        Enrolment enrolment = access.requireEnrolment(student.getId(), t.getCourseId());
        Instant now = now();

        List<Attempt> mine = attempts.findByTestIdAndUserIdOrderByAttemptNumberAsc(testId, student.getId());
        // An attempt whose time ran out while the student was away is finished first, so it can
        // neither be resumed nor silently replaced.
        for (Attempt a : mine) {
            if (a.isInProgress() && !now.isBefore(a.getDeadlineAt())) finalizeAttempt(a, "EXPIRY", a.getDeadlineAt());
        }
        boolean exempt = exemptions.findByTestIdAndUserId(testId, student.getId()).isPresent();
        Gate gate = gate(t, enrolment, mine, exempt);

        if ("IN_PROGRESS".equals(gate.state())) {
            Attempt open = mine.stream().filter(a -> a.getId().equals(gate.resumeAttemptId())).findFirst().orElseThrow();
            boolean live = open.getLeaseSeenAt() != null
                    && Duration.between(open.getLeaseSeenAt(), now).compareTo(LEASE_LIVE) < 0;
            if (live && !takeover) {
                throw new PortalProblem(HttpStatus.CONFLICT, "ACTIVE_ELSEWHERE",
                        "This test is open in another tab or on another device. You can continue here instead; "
                        + "the other one will stop saving.",
                        Map.of("attemptId", open.getId()));
            }
            open.setLeaseId(newLease());
            open.setLeaseSeenAt(now);
            attempts.save(open);
            // Taking over from a browser that is still there is worth an instructor's glance.
            // Coming back after a crash or a dropped connection is not.
            record(open, t, live ? "CONFLICTING_SESSION" : "RECONNECT", null,
                    live ? "Continued on another tab or device while the first was still open" : "Came back to the test");
            return new Started(open, true);
        }
        if (!gate.canStart()) {
            throw new PortalProblem(HttpStatus.CONFLICT, "NOT_AVAILABLE",
                    gate.reason() == null ? "This test cannot be started." : gate.reason());
        }

        String id = UUID.randomUUID().toString();
        Paper.Config config = configOf(t);
        Map<String, Paper.Key> keys = new LinkedHashMap<>();
        Paper.Frozen frozen = freeze(t, config, id, keys);

        Instant deadline = now.plusSeconds(t.getDurationSeconds());
        // Starting late costs time: the hard close applies to everyone.
        if (t.getClosesAt() != null && t.getClosesAt().isBefore(deadline)) deadline = t.getClosesAt();
        // An approved accommodation is applied here, once, and travels with the attempt. Extra time
        // is added after the hard close is applied, so it is never swallowed by a late start.
        com.devanshedutech.portal.model.Accommodation accommodation = accommodationFor(student.getId(), t.getCourseId());
        int extra = accommodation == null ? 0 : (int) Math.round(t.getDurationSeconds() * accommodation.getExtraTimePercent() / 100.0);
        deadline = deadline.plusSeconds(extra);

        Attempt attempt = Attempt.builder()
                .id(id).testId(testId).userId(student.getId())
                .attemptNumber(mine.stream().mapToInt(Attempt::getAttemptNumber).max().orElse(0) + 1)
                .batchId(enrolment.getBatchId())
                .status(Kinds.IN_PROGRESS)
                .startedAt(now).deadlineAt(deadline).extraSeconds(extra)
                .clipboardAllowed(accommodation != null && Boolean.TRUE.equals(accommodation.getAllowClipboard()))
                .snapshot(Json.write(frozen)).keySnapshot(Json.write(new Paper.FrozenKeys(keys)))
                .leaseId(newLease()).leaseSeenAt(now)
                .strikes(0).flaggedForReview(false).voided(false)
                .build();
        attempts.save(attempt);
        return new Started(attempt, false);
    }

    /** The adjustment that applies to this student in this course: one for the course wins over a general one. */
    public com.devanshedutech.portal.model.Accommodation accommodationFor(String userId, String courseId) {
        if (accommodations == null) return null;
        List<com.devanshedutech.portal.model.Accommodation> mine = accommodations.findByUserId(userId);
        return mine.stream().filter(x -> courseId.equals(x.getCourseId())).findFirst()
                .orElse(mine.stream().filter(x -> x.getCourseId() == null).findFirst().orElse(null));
    }

    // ------------------------------------------------------------------ sections and their timers

    /** Where the student is, since when, how long each section has had, and when each was first opened. */
    public record SectionState(String current, Instant since, Map<String, Long> spent, Map<String, Instant> opened) {

        static SectionState empty() { return new SectionState(null, null, new LinkedHashMap<>(), new LinkedHashMap<>()); }
    }

    public SectionState sectionStateOf(Attempt a) {
        SectionState s = Json.read(a.getSectionState(), SectionState.class);
        if (s == null) return SectionState.empty();
        return new SectionState(s.current(), s.since(), s.spent() == null ? new LinkedHashMap<>() : new LinkedHashMap<>(s.spent()),
                s.opened() == null ? new LinkedHashMap<>() : new LinkedHashMap<>(s.opened()));
    }

    /** Adds the time since the last move to the section the student was in. */
    private SectionState settleTime(SectionState s, Instant until) {
        if (s.current() != null && s.since() != null && until.isAfter(s.since())) {
            s.spent().merge(s.current(), Duration.between(s.since(), until).getSeconds(), Long::sum);
        }
        return s;
    }

    /**
     * The student moved to a section. Timed by the server's clock: this is how time per section
     * is measured, and it starts the clock of a section that has its own limit.
     */
    @Transactional(noRollbackFor = PortalProblem.class)
    public Map<String, Object> focus(User student, String attemptId, String lease, String sectionId) {
        Attempt a = requireWritable(student, attemptId, lease);
        Paper.Frozen frozen = frozenOf(a);
        if (frozen.sections().stream().noneMatch(x -> x.id().equals(sectionId))) {
            throw new PortalProblem(HttpStatus.NOT_FOUND, "NOT_FOUND", "That section is not on this paper.");
        }
        Instant now = now();
        SectionState s = settleTime(sectionStateOf(a), now);
        s.opened().putIfAbsent(sectionId, now);
        SectionState next = new SectionState(sectionId, now, s.spent(), s.opened());
        attempts.writeSectionState(a.getId(), Json.write(next));
        a.setSectionState(Json.write(next));
        return sectionView(a, frozen, now);
    }

    /** For each section with its own limit: when it closes, and whether it already has. */
    public Map<String, Object> sectionView(Attempt a, Paper.Frozen frozen, Instant now) {
        SectionState s = sectionStateOf(a);
        Map<String, Object> out = new LinkedHashMap<>();
        for (Paper.FrozenSection section : frozen.sections()) {
            if (section.timeLimitSeconds() == null) continue;
            Instant opened = s.opened().get(section.id());
            Instant closes = opened == null ? null : opened.plusSeconds(section.timeLimitSeconds());
            Map<String, Object> view = new LinkedHashMap<>();
            view.put("limitSeconds", section.timeLimitSeconds());
            view.put("closesAt", closes);
            view.put("locked", closes != null && now.isAfter(closes));
            out.put(section.id(), view);
        }
        return out;
    }

    private java.util.Set<String> lockedQuestions(Attempt a, Paper.Frozen frozen, Instant now) {
        SectionState s = sectionStateOf(a);
        java.util.Set<String> locked = new java.util.HashSet<>();
        for (Paper.FrozenSection section : frozen.sections()) {
            Instant opened = section.timeLimitSeconds() == null ? null : s.opened().get(section.id());
            if (opened != null && now.isAfter(opened.plusSeconds(section.timeLimitSeconds()).plus(SAVE_GRACE))) {
                section.questions().forEach(q -> locked.add(q.id()));
            }
        }
        return locked;
    }

    /** Seconds spent in each section, for the result. */
    public Map<String, Long> timePerSection(Attempt a) {
        SectionState s = sectionStateOf(a);
        if (a.isInProgress()) settleTime(s, now());
        return s.spent();
    }

    /** Copies the questions as they stand now into the attempt, in this student's order. */
    Paper.Frozen freeze(Assessment t, Paper.Config config, String attemptId, Map<String, Paper.Key> keysOut) {
        Random shuffle = new Random(attemptId.hashCode());
        List<Paper.FrozenSection> sections = new ArrayList<>();
        for (Paper.Section section : config.sectionsOrEmpty()) {
            List<Paper.FrozenQuestion> out = new ArrayList<>();
            for (Paper.Item item : section.items() == null ? List.<Paper.Item>of() : section.items()) {
                Question q = questions.findById(item.questionId()).orElseThrow(() ->
                        new ResponseStatusException(HttpStatus.CONFLICT, "This test is being updated. Try again shortly."));
                Paper.Body body = Json.read(q.getBody(), Paper.Body.class);
                if (Boolean.TRUE.equals(config.shuffleOptions()) && body.options() != null && Kinds.CHOICE_TYPES.contains(q.getType())) {
                    List<Paper.Option> options = new ArrayList<>(body.options());
                    Collections.shuffle(options, shuffle);
                    body = new Paper.Body(body.prompt(), options, body.snippet(), body.snippetLanguage(), body.unit(), body.passage());
                }
                double marks = item.marks() == null ? (q.getDefaultMarks() == null ? 1 : q.getDefaultMarks()) : item.marks();
                double negative = item.negative() == null ? 0 : item.negative();
                out.add(new Paper.FrozenQuestion(q.getId(), q.getVersion(), q.getType(), q.getTitle(), q.getTopic(),
                        body, marks, negative, item.partial()));
                Paper.Key key = Json.read(q.getAnswerKey(), Paper.Key.class);
                if (key != null) keysOut.put(q.getId(), key);
            }
            if (Boolean.TRUE.equals(config.shuffleQuestions())) Collections.shuffle(out, shuffle);
            sections.add(new Paper.FrozenSection(section.id() == null ? UUID.randomUUID().toString() : section.id(),
                    section.title(), section.timeLimitSeconds(), Boolean.TRUE.equals(section.mandatory()), out, section.best() == 0 ? null : section.best()));
        }
        return new Paper.Frozen(t.getId(), t.getVersion(), sections);
    }

    /** The paper as a student would receive it, for an instructor's preview. Nothing is stored. */
    public Paper.Frozen freezePreview(Assessment t, Map<String, Paper.Key> keysOut) {
        return freeze(t, configOf(t), "preview-" + t.getId(), keysOut);
    }

    // ------------------------------------------------------------------ reading an attempt

    public Attempt requireOwn(User student, String attemptId) {
        Attempt a = attempts.findById(attemptId).orElse(null);
        // The same answer for "not yours" and "not there", so ids cannot be probed.
        if (a == null || !a.getUserId().equals(student.getId())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "That attempt does not exist.");
        }
        return a;
    }

    /**
     * Confirms this browser holds the attempt, finishing it first if its time has run out.
     * Every write goes through here.
     */
    @Transactional(noRollbackFor = PortalProblem.class)
    public Attempt requireWritable(User student, String attemptId, String lease) {
        Attempt a = requireOwn(student, attemptId);
        Instant now = now();
        if (a.isInProgress() && now.isAfter(a.getDeadlineAt().plus(SAVE_GRACE))) {
            a = finalizeAttempt(a, "EXPIRY", a.getDeadlineAt());
        }
        if (!a.isInProgress()) {
            throw new PortalProblem(HttpStatus.CONFLICT, "FINISHED",
                    "EXPIRY".equals(a.getFinalizedBy())
                            ? "Time is up. Your saved answers were submitted."
                            : "This attempt has already been submitted.",
                    Map.of("receiptId", String.valueOf(a.getReceiptId())));
        }
        if (lease == null || !lease.equals(a.getLeaseId())) {
            throw new PortalProblem(HttpStatus.CONFLICT, "SESSION_CONFLICT",
                    "This test was continued in another tab or on another device, so this one has stopped saving.");
        }
        attempts.touchLease(a.getId(), lease, now);
        return a;
    }

    public Paper.Frozen frozenOf(Attempt a) { return Json.read(a.getSnapshot(), Paper.Frozen.class); }

    public Map<String, Paper.Key> keysOf(Attempt a) {
        Paper.FrozenKeys k = Json.read(a.getKeySnapshot(), Paper.FrozenKeys.class);
        return k == null || k.keys() == null ? Map.of() : k.keys();
    }

    public Paper.Config configOf(Assessment t) {
        Paper.Config c = Json.read(t.getConfig(), Paper.Config.class);
        return c == null ? Paper.Config.empty() : c;
    }

    // ------------------------------------------------------------------ autosave

    public record SaveItem(String questionId, Integer revision, Paper.Response response, Boolean flagged, Boolean visited) {}

    /** {@code accepted=false} means the server already holds something newer, which it returns. */
    public record Saved(String questionId, boolean accepted, int revision, Paper.Response response, boolean flagged) {}

    // Refusing a late save must not undo the finishing of the attempt that the refusal reports.
    @Transactional(noRollbackFor = PortalProblem.class)
    public List<Saved> save(User student, String attemptId, String lease, List<SaveItem> items) {
        Attempt a = requireWritable(student, attemptId, lease);
        Paper.Frozen frozenPaper = frozenOf(a);
        Map<String, Paper.FrozenQuestion> paper = frozenPaper.allQuestions().stream()
                .collect(Collectors.toMap(Paper.FrozenQuestion::id, q -> q));
        Map<String, AttemptAnswer> existing = answers.findByAttemptId(attemptId).stream()
                .collect(Collectors.toMap(AttemptAnswer::getQuestionId, x -> x));
        Instant now = now();
        java.util.Set<String> locked = lockedQuestions(a, frozenPaper, now);
        List<Saved> out = new ArrayList<>();
        for (SaveItem item : items == null ? List.<SaveItem>of() : items) {
            Paper.FrozenQuestion q = paper.get(item.questionId());
            if (q == null) continue; // not on this paper: ignored rather than stored
            if (locked.contains(q.id())) {
                // The section's own time is up. What was saved in time stands; this change does not.
                AttemptAnswer kept = existing.get(q.id());
                out.add(new Saved(q.id(), false, kept == null ? Math.max(0, item.revision() == null ? 0 : item.revision()) : kept.getRevision(),
                        kept == null ? null : Json.read(kept.getResponse(), Paper.Response.class), kept != null && Boolean.TRUE.equals(kept.getFlagged())));
                continue;
            }
            Paper.Response clean = clean(q, item.response());
            String json = clean == null || clean.isBlank() ? null : Json.write(clean);
            boolean flagged = Boolean.TRUE.equals(item.flagged());
            int revision = item.revision() == null ? 0 : item.revision();

            AttemptAnswer row = existing.get(q.id());
            if (row != null && revision <= row.getRevision()) {
                // The same save arriving twice (a retry after a lost reply) is not a conflict.
                boolean same = revision == row.getRevision() && Objects.equals(row.getResponse(), json)
                        && Objects.equals(row.getFlagged(), flagged);
                out.add(new Saved(q.id(), same, row.getRevision(), Json.read(row.getResponse(), Paper.Response.class),
                        Boolean.TRUE.equals(row.getFlagged())));
                continue;
            }
            if (row == null) {
                row = AttemptAnswer.builder().id(UUID.randomUUID().toString()).attemptId(attemptId)
                        .questionId(q.id()).revision(0).flagged(false).visited(false).build();
                existing.put(q.id(), row);
            }
            row.setRevision(revision);
            row.setResponse(json);
            row.setFlagged(flagged);
            row.setVisited(true);
            row.setSavedAt(now);
            answers.save(row);
            out.add(new Saved(q.id(), true, revision, clean, flagged));
        }
        return out;
    }

    /** Keeps only what the question type can use, and only options that are really on the paper. */
    public static Paper.Response clean(Paper.FrozenQuestion q, Paper.Response r) {
        if (r == null) return null;
        if (Kinds.CHOICE_TYPES.contains(q.type())) {
            Set<String> valid = q.body().options() == null ? Set.of()
                    : q.body().options().stream().map(Paper.Option::id).collect(Collectors.toSet());
            List<String> picked = r.selected() == null ? List.of()
                    : r.selected().stream().filter(valid::contains).distinct().sorted().toList();
            if ("SINGLE_CHOICE".equals(q.type()) && picked.size() > 1) picked = picked.subList(0, 1);
            return new Paper.Response(picked, null, null);
        }
        if ("NUMERIC".equals(q.type())) {
            String v = r.value() == null ? null : r.value().trim();
            return new Paper.Response(null, v == null ? null : v.substring(0, Math.min(v.length(), 64)), null);
        }
        if ("CODING".equals(q.type())) {
            List<String> allowed = q.body().code() == null || q.body().code().languages() == null ? List.of() : q.body().code().languages();
            String language = r.language() != null && allowed.contains(r.language()) ? r.language() : allowed.isEmpty() ? null : allowed.get(0);
            Map<String, String> drafts = new LinkedHashMap<>();
            if (r.drafts() != null) {
                r.drafts().forEach((lang, code) -> {
                    if (allowed.contains(lang) && code != null) drafts.put(lang, code.substring(0, Math.min(code.length(), MAX_CODE)));
                });
            }
            String code = r.text();
            return new Paper.Response(null, null, code == null ? null : code.substring(0, Math.min(code.length(), MAX_CODE)),
                    language, drafts.isEmpty() ? null : drafts, null);
        }
        if ("DATA_SCIENCE".equals(q.type())) {
            List<String> cells = r.cells() == null ? List.of() : r.cells().stream().limit(100)
                    .map(c -> c == null ? "" : c.substring(0, Math.min(c.length(), MAX_TEXT))).toList();
            return new Paper.Response(null, null, null, null, null, cells.isEmpty() ? null : cells);
        }
        String text = r.text();
        return new Paper.Response(null, null, text == null ? null : text.substring(0, Math.min(text.length(), MAX_TEXT)));
    }

    // ------------------------------------------------------------------ integrity events

    /** @param action NONE, WARN, FLAGGED or SUBMITTED */
    public record EventResult(int strikes, int threshold, String action, String message) {}

    @Transactional(noRollbackFor = PortalProblem.class)
    public EventResult event(User student, String attemptId, String lease, String type, Long durationMs, String detail) {
        Attempt a = requireWritable(student, attemptId, lease);
        Assessment t = tests.findById(a.getTestId()).orElseThrow();
        return record(a, t, type, durationMs, detail);
    }

    /** For the camera watch: the attempt must be this student's, running, held by this browser, and watched by camera. */
    @Transactional(noRollbackFor = PortalProblem.class)
    public void requireWatched(User student, String attemptId, String lease) {
        Attempt a = requireWritable(student, attemptId, lease);
        Assessment t = tests.findById(a.getTestId()).orElseThrow();
        if (t.isPractice() || !configOf(t).cameraOn()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This test is not watched by camera.");
        }
    }

    /**
     * What the camera watch reports. With no type (a routine photo) nothing is recorded and the
     * student's present count is returned.
     */
    @Transactional(noRollbackFor = PortalProblem.class)
    public EventResult cameraEvent(User student, String attemptId, String lease, String type, String detail) {
        Attempt a = requireWritable(student, attemptId, lease);
        Assessment t = tests.findById(a.getTestId()).orElseThrow();
        if (type == null) {
            Paper.Config config = configOf(t);
            return new EventResult(a.getStrikes(), config.autoSubmitAt() > 0 ? config.autoSubmitAt() : config.flagAt(), "NONE", null);
        }
        return record(a, t, type, null, detail);
    }

    private EventResult record(Attempt a, Assessment t, String rawType, Long durationMs, String detail) {
        Paper.Config config = configOf(t);
        int flagAt = config.flagAt(), submitAt = config.autoSubmitAt();
        // What the student is counted against on screen: the automatic submission when there is one.
        int shown = submitAt > 0 ? submitAt : flagAt;
        String type = rawType == null ? "" : rawType.trim().toUpperCase(java.util.Locale.ROOT);
        String category = INTEGRITY_TYPES.contains(type) ? "INTEGRITY"
                : WEAK_TYPES.contains(type) ? "WEAK" : NETWORK_TYPES.contains(type) ? "NETWORK" : null;
        // Practice is unwatched, and fullscreen is only asked for in a strict exam.
        if (category == null || t.isPractice()) return new EventResult(a.getStrikes(), shown, "NONE", null);
        if ("FULLSCREEN_EXIT".equals(type) && !"STRICT".equals(t.getPolicy())) category = "WEAK";
        // The camera only says anything about a test that is watched by camera.
        boolean camera = type.startsWith("CAMERA_");
        if (camera && !config.cameraOn()) return new EventResult(a.getStrikes(), shown, "NONE", null);

        Instant now = now();
        IntegrityEvent last = events.findFirstByAttemptIdAndCategoryOrderByLastAtDesc(a.getId(), category).orElse(null);
        if (last != null && Duration.between(last.getLastAt(), now).compareTo(MERGE_WINDOW) <= 0) {
            last.setMerged(last.getMerged() + 1);
            last.setLastAt(now);
            if (durationMs != null) last.setDurationMs((last.getDurationMs() == null ? 0 : last.getDurationMs()) + Math.max(0, durationMs));
            if (!last.getType().contains(type)) last.setType(shorten(last.getType() + "+" + type, 64));
            events.save(last);
            return new EventResult(a.getStrikes(), shown, "NONE", null);
        }
        events.save(IntegrityEvent.builder().id(UUID.randomUUID().toString()).attemptId(a.getId())
                .type(shorten(type, 64)).category(category).serverAt(now).lastAt(now).merged(1)
                .durationMs(durationMs == null ? null : Math.max(0, durationMs))
                .detail(shorten(detail, 250)).build());
        // Only leaving the test counts. A lost connection or a window that merely lost focus never does.
        if (!"INTEGRITY".equals(category)) return new EventResult(a.getStrikes(), shown, "NONE", null);

        a.setStrikes(a.getStrikes() + 1);
        int strikes = a.getStrikes();
        if (strikes >= flagAt) a.setFlaggedForReview(true);

        if (submitAt > 0 && strikes >= submitAt) {
            // The rule shown before the test started: the test ends here, with everything saved so far.
            // Nothing is thrown away: the answers are marked like any other submission, and the
            // instructor sees why and when it ended and can allow a retake.
            events.save(IntegrityEvent.builder().id(UUID.randomUUID().toString()).attemptId(a.getId())
                    .type("AUTO_SUBMITTED").category("INTEGRITY").serverAt(now.plusMillis(1)).lastAt(now.plusMillis(1)).merged(1)
                    .detail((config.cameraOn() ? strikes + " warnings (leaving the test, or seen by the camera)" : "Left the test " + strikes + " times")
                            + "; the limit for this test is " + submitAt + ".").build());
            attempts.save(a);
            finalizeAttempt(a, "POLICY", now);
            return new EventResult(strikes, shown, "SUBMITTED", (camera
                    ? lead(type) + " That is " + strikes + " of " + submitAt + " warnings, so the test has been submitted, as the rules said before you started. "
                    : "You left the test " + strikes + " times, so it has been submitted, as the rules said before you started. ")
                    + "The answers you had saved are kept and will be marked. If this was a mistake, ask your instructor for a review.");
        }

        String action = strikes >= flagAt ? "FLAGGED" : "WARN";
        String message;
        if (submitAt > 0) {
            int left = submitAt - strikes;
            message = lead(type) + " That is " + strikes + " of " + submitAt + ". "
                    + (left == 1 ? "This is the last warning: once more and the test is submitted with what you have saved."
                                 : "After " + submitAt + " times the test is submitted automatically with what you have saved.")
                    + (strikes >= flagAt ? " Your instructor will also review this attempt." : "")
                    + (camera ? " Your answers so far are saved." : " Your answers so far are saved; please stay on this page.");
        } else if (strikes >= flagAt) {
            message = (camera ? lead(type) + " That is warning " + strikes + ". " : "You have left the test " + strikes + " times. ") + "Your instructor will review this attempt. "
                    + "Your answers are saved and you can carry on.";
        } else {
            message = lead(type) + (camera ? "" : " Please stay on this page until you submit.") + " Warning " + strikes + " of " + flagAt + ".";
        }
        attempts.save(a);
        return new EventResult(strikes, shown, action, message);
    }

    // ------------------------------------------------------------------ submit and grade

    /** Safe to call any number of times: only the first call changes anything. */
    @Transactional(noRollbackFor = PortalProblem.class)
    public Attempt submit(User student, String attemptId, String lease) {
        Attempt a = requireOwn(student, attemptId);
        if (!a.isInProgress()) return a;
        Instant now = now();
        if (now.isAfter(a.getDeadlineAt().plus(SAVE_GRACE))) return finalizeAttempt(a, "EXPIRY", a.getDeadlineAt());
        if (lease == null || !lease.equals(a.getLeaseId())) {
            throw new PortalProblem(HttpStatus.CONFLICT, "SESSION_CONFLICT",
                    "This test was continued in another tab or on another device. Submit it from there.");
        }
        return finalizeAttempt(a, "STUDENT", now);
    }

    /** Finishes every attempt whose time has passed. The scheduler calls this; so do tests. */
    @Transactional
    public int finalizeExpired() {
        int done = 0;
        for (Attempt a : attempts.findExpired(now().minus(SAVE_GRACE))) {
            try {
                finalizeAttempt(a, "EXPIRY", a.getDeadlineAt());
                done++;
            } catch (RuntimeException e) {
                // One bad attempt must not stop the rest being finished. It is retried next run.
                log.error("Could not finalise attempt {}", a.getId(), e);
            }
        }
        return done;
    }

    Attempt finalizeAttempt(Attempt a, String by, Instant at) {
        if (!a.isInProgress()) return a;
        a.setStatus(Kinds.SUBMITTED);
        a.setSubmittedAt(at);
        SectionState sections = settleTime(sectionStateOf(a), at);
        a.setSectionState(Json.write(new SectionState(null, null, sections.spent(), sections.opened())));
        a.setFinalizedBy(by);
        a.setReceiptId(newReceipt(at));
        a.setLeaseId(null);
        attempts.save(a);
        Attempt graded = grade(a);
        afterCommit(() -> {
            if (notifier != null) tests.findById(graded.getTestId()).ifPresent(t -> notifier.receipt(graded, t));
        });
        return graded;
    }

    /** Runs once the surrounding change is safely stored, so a notice is never sent for work that was rolled back. */
    public static void afterCommit(Runnable task) {
        Runnable guarded = () -> {
            try {
                task.run();
            } catch (RuntimeException e) {
                log.warn("A follow-up step did not run: {}", e.getMessage());
            }
        };
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                    new org.springframework.transaction.support.TransactionSynchronization() {
                        @Override public void afterCommit() { guarded.run(); }
                    });
        } else {
            guarded.run();
        }
    }

    /** Marks every question from the frozen key and totals the attempt. Repeatable. */
    @Transactional
    public Attempt grade(Attempt a) {
        Assessment t = tests.findById(a.getTestId()).orElseThrow();
        Paper.Config config = configOf(t);
        Map<String, Paper.Key> keys = keysOf(a);
        Map<String, AttemptAnswer> rows = answers.findByAttemptId(a.getId()).stream()
                .collect(Collectors.toMap(AttemptAnswer::getQuestionId, x -> x));
        List<Scoring.Mark> marks = new ArrayList<>();
        for (Paper.FrozenSection section : frozenOf(a).sections()) {
          List<Scoring.Mark> inSection = new ArrayList<>();
          for (Paper.FrozenQuestion q : section.questions()) {
            AttemptAnswer row = rows.get(q.id());
            if (row == null) {
                row = AttemptAnswer.builder().id(UUID.randomUUID().toString()).attemptId(a.getId())
                        .questionId(q.id()).revision(0).flagged(false).visited(false).build();
            }
            if (Scoring.REVIEWED.equals(row.getGrading())) {
                // A person's mark stands until a person changes it.
                inSection.add(new Scoring.Mark(row.getAwarded() == null ? 0 : row.getAwarded(), q.marks(), Scoring.REVIEWED, null, true));
                continue;
            }
            if (Kinds.LAB_TYPES.contains(q.type())) {
                inSection.add(queueLab(a, q, row));
                continue;
            }
            Scoring.Mark m = Scoring.mark(q, keys.get(q.id()), Json.read(row.getResponse(), Paper.Response.class));
            row.setAwarded(m.awarded());
            row.setMaxMarks(m.max());
            row.setGrading(m.grading());
            answers.save(row);
            inSection.add(m);
          }
          marks.addAll(Scoring.counted(inSection, section.best()));
        }
        boolean queued = marks.stream().anyMatch(m -> Kinds.GRADING_QUEUED.equals(m.grading()));
        applyTotal(a, Scoring.total(marks, config.passPercentOr(40), config.floor()), queued);
        return attempts.save(a);
    }

    /** The answer that counts for a code or SQL question: the last one submitted for grading, else the last saved. */
    public static Paper.Response counted(AttemptAnswer row) {
        String json = row.getSubmittedResponse() != null ? row.getSubmittedResponse() : row.getResponse();
        return Json.read(json, Paper.Response.class);
    }

    /**
     * A code, SQL or notebook answer is graded by the runner, which takes time and can be down.
     * So it is put on the queue and the attempt waits in GRADING; work already graded during the
     * exam (Submit for Grading) is not run a second time.
     */
    private Scoring.Mark queueLab(Attempt a, Paper.FrozenQuestion q, AttemptAnswer row) {
        Paper.Response counted = counted(row);
        row.setMaxMarks(q.marks());
        if (counted == null || counted.isBlank()) {
            row.setAwarded(0.0);
            row.setGrading(Scoring.AUTO);
            answers.save(row);
            return new Scoring.Mark(0, q.marks(), Scoring.AUTO, false, false);
        }
        boolean alreadyGraded = Scoring.AUTO.equals(row.getGrading()) && row.getAwarded() != null
                && LabGrading.fingerprint(counted).equals(row.getGradedHash());
        if (alreadyGraded) return new Scoring.Mark(row.getAwarded(), q.marks(), Scoring.AUTO, null, true);
        row.setAwarded(null);
        row.setGrading(Kinds.GRADING_QUEUED);
        answers.save(row);
        boolean waiting = jobs.findByAttemptId(a.getId()).stream()
                .anyMatch(j -> j.getQuestionId().equals(q.id()) && ("QUEUED".equals(j.getStatus()) || "RUNNING".equals(j.getStatus())));
        if (!waiting) {
            jobs.save(ExecutionJob.builder().id(UUID.randomUUID().toString()).attemptId(a.getId()).questionId(q.id())
                    .status("QUEUED").tries(0).nextTryAt(now()).createdAt(now()).build());
        }
        return new Scoring.Mark(0, q.marks(), Kinds.GRADING_QUEUED, null, true);
    }

    /** Called when a queued grade lands: once nothing is left in the queue, the attempt gets its total. */
    @Transactional
    public Attempt settle(String attemptId) {
        Attempt a = attempts.findById(attemptId).orElse(null);
        if (a == null || a.isInProgress()) return a;
        retotal(a);
        return a;
    }

    private void applyTotal(Attempt a, Scoring.Total total, boolean queued) {
        a.setScore(total.score());
        a.setMaxScore(total.max());
        a.setPercent(total.percent());
        a.setPassed(queued ? null : total.passed());
        a.setStatus(queued ? Kinds.GRADING : total.pendingReview() ? Kinds.AWAITING_REVIEW : Kinds.GRADED);
        a.setGradedAt(now());
    }

    // ------------------------------------------------------------------ staff actions

    /** An instructor's mark for one answer. Recorded in the change history and re-totalled. */
    @Transactional
    public Attempt manualMark(String attemptId, String questionId, double awarded, String feedback, String actorId, String reason) {
        Attempt a = attempts.findById(attemptId).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "That attempt does not exist."));
        if (a.isInProgress()) throw new ResponseStatusException(HttpStatus.CONFLICT, "This attempt has not been submitted yet.");
        Paper.FrozenQuestion q = frozenOf(a).allQuestions().stream().filter(x -> x.id().equals(questionId)).findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "That question is not on this paper."));
        if (awarded > q.marks() || awarded < -Math.abs(q.negative())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Marks for this question are between " + (-Math.abs(q.negative())) + " and " + q.marks() + ".");
        }
        AttemptAnswer row = answers.findByAttemptIdAndQuestionId(attemptId, questionId).orElseGet(() ->
                AttemptAnswer.builder().id(UUID.randomUUID().toString()).attemptId(attemptId).questionId(questionId)
                        .revision(0).flagged(false).visited(false).build());
        boolean firstMark = row.getAwarded() == null || Scoring.NEEDS_REVIEW.equals(row.getGrading());
        row.setAwarded(Scoring.round(awarded));
        row.setMaxMarks(q.marks());
        row.setGrading(Scoring.REVIEWED);
        row.setFeedback(shorten(feedback, 2000));
        row.setGradedById(actorId);
        answers.save(row);
        Double oldScore = a.getScore();
        retotal(a);
        changes.save(ScoreChange.builder().id(UUID.randomUUID().toString()).attemptId(attemptId).questionId(questionId)
                .kind(firstMark ? "MANUAL_MARK" : "REGRADE")
                .oldScore(oldScore).newScore(a.getScore()).reason(shorten(reason, 1000)).byId(actorId).at(now()).build());
        return a;
    }

    /**
     * Replaces the key of one question for everybody who sat the test and re-marks them all.
     * This is the approved regrade: a wrong key is corrected once, every affected score moves,
     * and each move is kept in the history. Marks a person gave are left alone.
     */
    @Transactional
    public int regradeQuestion(String testId, String questionId, Paper.Key newKey, String reason, String actorId) {
        if (reason == null || reason.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Say why the answer key is changing.");
        }
        int moved = 0;
        for (Attempt a : attempts.findByTestId(testId)) {
            if (a.isInProgress()) {
                // Not graded yet: it just needs the right key when it is.
                swapKey(a, questionId, newKey);
                continue;
            }
            if (frozenOf(a).allQuestions().stream().noneMatch(q -> q.id().equals(questionId))) continue;
            Double oldScore = a.getScore();
            swapKey(a, questionId, newKey);
            // Code and SQL graded against the old key must be run again, not reused.
            answers.findByAttemptIdAndQuestionId(a.getId(), questionId).ifPresent(row -> {
                row.setGradedHash(null);
                answers.save(row);
            });
            grade(a);
            if (!Objects.equals(oldScore, a.getScore())) {
                moved++;
                changes.save(ScoreChange.builder().id(UUID.randomUUID().toString()).attemptId(a.getId())
                        .questionId(questionId).kind("REGRADE").oldScore(oldScore).newScore(a.getScore())
                        .reason(shorten(reason, 1000)).byId(actorId).at(now()).build());
            }
        }
        return moved;
    }

    private void swapKey(Attempt a, String questionId, Paper.Key newKey) {
        Map<String, Paper.Key> keys = new HashMap<>(keysOf(a));
        keys.put(questionId, newKey);
        a.setKeySnapshot(Json.write(new Paper.FrozenKeys(keys)));
        attempts.save(a);
    }

    private void retotal(Attempt a) {
        Assessment t = tests.findById(a.getTestId()).orElseThrow();
        Paper.Config config = configOf(t);
        Map<String, AttemptAnswer> rows = answers.findByAttemptId(a.getId()).stream()
                .collect(Collectors.toMap(AttemptAnswer::getQuestionId, x -> x));
        List<Scoring.Mark> marks = new ArrayList<>();
        for (Paper.FrozenSection section : frozenOf(a).sections()) {
            List<Scoring.Mark> inSection = new ArrayList<>();
            for (Paper.FrozenQuestion q : section.questions()) {
                AttemptAnswer row = rows.get(q.id());
                inSection.add(new Scoring.Mark(row == null || row.getAwarded() == null ? 0 : row.getAwarded(), q.marks(),
                        row == null || row.getGrading() == null ? Scoring.AUTO : row.getGrading(), null, row != null));
            }
            marks.addAll(Scoring.counted(inSection, section.best()));
        }
        boolean queued = marks.stream().anyMatch(m -> Kinds.GRADING_QUEUED.equals(m.grading()));
        applyTotal(a, Scoring.total(marks, config.passPercentOr(40), config.floor()), queued);
        attempts.save(a);
    }

    /** Extra time for one student, for an approved accommodation or a fault on our side. */
    @Transactional
    public Attempt extend(String attemptId, int extraSeconds) {
        if (extraSeconds <= 0 || extraSeconds > 6 * 3600) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Extra time is between 1 second and 6 hours.");
        }
        Attempt a = attempts.findById(attemptId).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "That attempt does not exist."));
        if (!a.isInProgress()) throw new ResponseStatusException(HttpStatus.CONFLICT, "That attempt has already finished.");
        a.setExtraSeconds(a.getExtraSeconds() + extraSeconds);
        a.setDeadlineAt(a.getDeadlineAt().plusSeconds(extraSeconds));
        return attempts.save(a);
    }

    /** Lets a student carry on from another device without it counting against them. */
    @Transactional
    public Attempt releaseLease(String attemptId) {
        Attempt a = attempts.findById(attemptId).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "That attempt does not exist."));
        a.setLeaseSeenAt(null);
        return attempts.save(a);
    }

    /** Takes an attempt out of the record so the student may sit again. The work itself is kept. */
    @Transactional
    public Attempt voidAttempt(String attemptId) {
        Attempt a = attempts.findById(attemptId).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "That attempt does not exist."));
        if (a.isInProgress()) finalizeAttempt(a, "STAFF", now());
        a.setVoided(true);
        return attempts.save(a);
    }

    /** Ends a test for everyone still in it, keeping what each had saved. */
    @Transactional
    public int finalizeAllFor(String testId) {
        int done = 0;
        for (Attempt a : attempts.findByTestId(testId)) {
            if (a.isInProgress()) {
                finalizeAttempt(a, "STAFF", now());
                done++;
            }
        }
        return done;
    }

    // ------------------------------------------------------------------ helpers

    private String newLease() {
        return UUID.randomUUID().toString();
    }

    private String newReceipt(Instant at) {
        String alphabet = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";
        StringBuilder out = new StringBuilder("DE-")
                .append(DateTimeFormatter.ofPattern("yyMMdd").withZone(ZoneOffset.UTC).format(at)).append('-');
        for (int i = 0; i < 6; i++) out.append(alphabet.charAt(random.nextInt(alphabet.length())));
        return out.toString();
    }

    private static String shorten(String s, int max) {
        return s == null ? null : (s.length() > max ? s.substring(0, max) : s);
    }
}
