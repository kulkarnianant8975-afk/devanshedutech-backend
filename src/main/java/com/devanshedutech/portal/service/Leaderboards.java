package com.devanshedutech.portal.service;

import com.devanshedutech.model.User;
import com.devanshedutech.portal.model.Assessment;
import com.devanshedutech.portal.model.Attempt;
import com.devanshedutech.portal.model.Enrolment;
import com.devanshedutech.portal.model.Exemption;
import com.devanshedutech.portal.model.Kinds;
import com.devanshedutech.portal.model.StudentProfile;
import com.devanshedutech.portal.repo.AttemptRepository;
import com.devanshedutech.portal.repo.EnrolmentRepository;
import com.devanshedutech.portal.repo.ExemptionRepository;
import com.devanshedutech.portal.repo.StudentProfileRepository;
import com.devanshedutech.repository.UserRepository;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Turns graded attempts into leaderboards.
 *
 * <p>Ranks are worked out when they are read, never stored, so an approved regrade moves
 * everybody's position at once without anything to recompute or forget.</p>
 */
@Service
public class Leaderboards {

    public static final String PERCENTILE_FORMULA =
            "Percentile = 100 × (students who scored lower than you) ÷ (students ranked). Equal scores share a rank.";

    private final AttemptRepository attempts;
    private final EnrolmentRepository enrolments;
    private final ExemptionRepository exemptions;
    private final StudentProfileRepository profiles;
    private final UserRepository users;
    private final AttemptService attemptService;
    private final PortalAccess access;
    @org.springframework.beans.factory.annotation.Autowired
    private com.devanshedutech.portal.repo.TestSeriesRepository seriesRepo;

    public Leaderboards(AttemptRepository attempts, EnrolmentRepository enrolments, ExemptionRepository exemptions,
                        StudentProfileRepository profiles, UserRepository users, AttemptService attemptService,
                        PortalAccess access) {
        this.attempts = attempts;
        this.enrolments = enrolments;
        this.exemptions = exemptions;
        this.profiles = profiles;
        this.users = users;
        this.attemptService = attemptService;
        this.access = access;
    }

    public record Row(int rank, String name, boolean me, double score, Double max, double percentile,
                      Integer missed, Integer exempt) {}

    /**
     * @param released    false while results are held back; then nothing else is filled in
     * @param provisional true while some scores are still to come
     */
    public record Board(String scope, boolean released, boolean provisional, int participants,
                        List<Row> top, Row me, String note, String formula) {

        static Board hidden(String scope, String note) {
            return new Board(scope, false, false, 0, List.of(), null, note, PERCENTILE_FORMULA);
        }
    }

    /** The attempt that counts for ranking: the first one, or the best when the test says so. */
    public Attempt rankedAttempt(Assessment t, List<Attempt> ofOneStudent) {
        List<Attempt> valid = ofOneStudent.stream()
                .filter(a -> !Boolean.TRUE.equals(a.getVoided()) && !a.isInProgress())
                .sorted(Comparator.comparingInt(Attempt::getAttemptNumber)).toList();
        if (valid.isEmpty()) return null;
        if (attemptService.configOf(t).bestAttempt()) {
            return valid.stream().filter(a -> Kinds.GRADED.equals(a.getStatus()))
                    .max(Comparator.comparingDouble(a -> a.getPercent() == null ? 0 : a.getPercent())).orElse(valid.get(0));
        }
        return valid.get(0);
    }

    /** Ranked attempt per student for one test. Attempts awaiting a marker are in {@code pendingOut}. */
    Map<String, Attempt> rankedByStudent(Assessment t, Set<String> pendingOut) {
        Map<String, List<Attempt>> byStudent = attempts.findByTestId(t.getId()).stream()
                .collect(Collectors.groupingBy(Attempt::getUserId));
        Map<String, Attempt> out = new HashMap<>();
        byStudent.forEach((userId, list) -> {
            Attempt ranked = rankedAttempt(t, list);
            if (ranked == null) return;
            if (Kinds.GRADED.equals(ranked.getStatus())) out.put(userId, ranked);
            else pendingOut.add(userId);
        });
        return out;
    }

    /**
     * @param viewerId the student asking, or null for staff (who see real names and every row)
     * @param batchId  limit to one batch, or null for the whole course
     */
    public Board forTest(Assessment t, String viewerId, String batchId) {
        String scope = batchId == null ? "COURSE" : "BATCH";
        if (t.isPractice()) return Board.hidden(scope, "Practice is not ranked.");
        if (viewerId != null && t.getResultsReleasedAt() == null) {
            return Board.hidden(scope, "Ranks appear when results are released.");
        }
        Set<String> pending = new HashSet<>();
        Map<String, Attempt> ranked = rankedByStudent(t, pending);
        List<Ranking.Entry> entries = ranked.values().stream()
                .filter(a -> batchId == null || batchId.equals(a.getBatchId()))
                .map(a -> new Ranking.Entry(a.getUserId(), a.getScore() == null ? 0 : a.getScore())).toList();
        Map<String, Double> max = ranked.values().stream()
                .collect(Collectors.toMap(Attempt::getUserId, a -> a.getMaxScore() == null ? 0 : a.getMaxScore()));
        List<Ranking.Placed> placed = Ranking.rank(entries);
        boolean provisional = !pending.isEmpty();
        return board(scope, placed, viewerId, provisional, id -> max.get(id), null,
                provisional ? "Some answers are still being marked, so ranks may change." : null);
    }

    /** One series, or a whole course when every series' tests are passed in. */
    public Board forTests(List<Assessment> tests, String courseId, String seriesBatchId, String viewerId, String batchId) {
        String scope = batchId == null ? "COURSE" : "BATCH";
        Instant now = access.clock().instant();
        List<Assessment> scored = tests.stream().filter(t -> !t.isPractice() && !"DRAFT".equals(t.getStatus())).toList();

        List<Enrolment> enrolled = enrolments.findByCourseId(courseId).stream()
                .filter(e -> !"REVOKED".equals(e.getStatus()))
                .filter(e -> seriesBatchId == null || seriesBatchId.equals(e.getBatchId()))
                .filter(e -> batchId == null || batchId.equals(e.getBatchId())).toList();
        Set<String> students = enrolled.stream().map(Enrolment::getUserId).collect(Collectors.toSet());

        // On a board that spans several series, a test set for one batch only is not a miss for
        // the students of another batch.
        Map<String, String> batchOfSeries = new HashMap<>();
        if (seriesRepo != null) {
            seriesRepo.findAllById(scored.stream().map(Assessment::getSeriesId).collect(Collectors.toSet()))
                    .forEach(s -> { if (s.getBatchId() != null) batchOfSeries.put(s.getId(), s.getBatchId()); });
        }
        Map<String, Set<String>> notFor = new HashMap<>();
        for (Assessment t : scored) {
            String only = batchOfSeries.get(t.getSeriesId());
            if (only == null) continue;
            notFor.put(t.getId(), enrolled.stream().filter(e -> !only.equals(e.getBatchId()))
                    .map(Enrolment::getUserId).collect(Collectors.toSet()));
        }

        List<Ranking.TestRef> refs = new ArrayList<>();
        Map<String, Map<String, Double>> percents = new HashMap<>();
        boolean marking = false;
        for (Assessment t : scored) {
            // A test counts once it is over and its results are out; until then the board is provisional.
            boolean counts = t.isClosed(now) && t.getResultsReleasedAt() != null;
            refs.add(new Ranking.TestRef(t.getId(), t.getWeight(), Boolean.TRUE.equals(t.getRequired()), counts));
            if (!counts) continue;
            Set<String> pending = new HashSet<>();
            Map<String, Double> byStudent = new HashMap<>();
            rankedByStudent(t, pending).forEach((userId, a) -> byStudent.put(userId, a.getPercent() == null ? 0 : a.getPercent()));
            // Awaiting a marker is not a miss: hold the student's current marks rather than a zero.
            for (String userId : pending) byStudent.putIfAbsent(userId, 0.0);
            marking |= !pending.isEmpty();
            percents.put(t.getId(), byStudent);
        }
        Map<String, Set<String>> exempt = exemptions.findByTestIdIn(scored.stream().map(Assessment::getId).toList()).stream()
                .collect(Collectors.groupingBy(Exemption::getTestId, Collectors.mapping(Exemption::getUserId, Collectors.toSet())));

        Ranking.SeriesResult result = Ranking.series(refs, students, percents, exempt, notFor);
        if (result.testsCounted() == 0) {
            return Board.hidden(scope, "Ranks appear after the first test's results are released.");
        }
        boolean provisional = result.provisional() || marking;
        String note = provisional ? "Provisional: more tests or marks are still to come." : null;
        return board(scope, result.placed(), viewerId, provisional, id -> 100.0, result.rows(), note);
    }

    private Board board(String scope, List<Ranking.Placed> placed, String viewerId, boolean provisional,
                        java.util.function.Function<String, Double> maxOf, Map<String, Ranking.SeriesRow> rows, String note) {
        Set<String> ids = placed.stream().map(Ranking.Placed::userId).collect(Collectors.toSet());
        Map<String, String> alias = profiles.findAllById(ids).stream()
                .collect(Collectors.toMap(StudentProfile::getUserId, p -> p.getAlias() == null ? "Learner" : p.getAlias()));
        Map<String, String> names = viewerId == null
                ? users.findAllById(ids).stream().collect(Collectors.toMap(User::getId, User::displayNameOrEmail))
                : Map.of();
        List<Row> all = new ArrayList<>();
        Row me = null;
        for (Ranking.Placed p : placed) {
            boolean mine = p.userId().equals(viewerId);
            // Peers are shown under an alias. Staff see names; a student sees only their own.
            String name = viewerId == null ? names.getOrDefault(p.userId(), "Student")
                    : mine ? "You" : alias.getOrDefault(p.userId(), "Learner");
            Ranking.SeriesRow extra = rows == null ? null : rows.get(p.userId());
            Row row = new Row(p.rank(), name, mine, p.score(), maxOf.apply(p.userId()), p.percentile(),
                    extra == null ? null : extra.missed(), extra == null ? null : extra.exempt());
            all.add(row);
            if (mine) me = row;
        }
        List<Row> top = viewerId == null ? all : all.stream().limit(10).toList();
        return new Board(scope, true, provisional, placed.size(), top, me, note, PERCENTILE_FORMULA);
    }
}
