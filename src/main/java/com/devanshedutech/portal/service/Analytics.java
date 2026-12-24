package com.devanshedutech.portal.service;

import com.devanshedutech.model.Batch;
import com.devanshedutech.model.User;
import com.devanshedutech.portal.model.Assessment;
import com.devanshedutech.portal.model.Attempt;
import com.devanshedutech.portal.model.AttemptAnswer;
import com.devanshedutech.portal.model.Enrolment;
import com.devanshedutech.portal.model.Kinds;
import com.devanshedutech.portal.model.Paper;
import com.devanshedutech.portal.model.StudentProfile;
import com.devanshedutech.portal.model.TestSeries;
import com.devanshedutech.portal.repo.AttemptAnswerRepository;
import com.devanshedutech.portal.repo.AttemptRepository;
import com.devanshedutech.portal.repo.EnrolmentRepository;
import com.devanshedutech.portal.repo.StudentProfileRepository;
import com.devanshedutech.portal.repo.TestSeriesRepository;
import com.devanshedutech.repository.BatchRepository;
import com.devanshedutech.repository.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** What a test showed: who took it, how the marks fell, which questions and topics were hard. */
@Service
public class Analytics {

    private final AttemptRepository attempts;
    private final AttemptAnswerRepository answers;
    private final EnrolmentRepository enrolments;
    private final TestSeriesRepository seriesRepo;
    private final BatchRepository batches;
    private final UserRepository users;
    private final StudentProfileRepository profiles;
    private final AttemptService attemptService;
    private final Leaderboards leaderboards;

    public Analytics(AttemptRepository attempts, AttemptAnswerRepository answers, EnrolmentRepository enrolments,
                     TestSeriesRepository seriesRepo, BatchRepository batches, UserRepository users,
                     StudentProfileRepository profiles, AttemptService attemptService, Leaderboards leaderboards) {
        this.attempts = attempts;
        this.answers = answers;
        this.enrolments = enrolments;
        this.seriesRepo = seriesRepo;
        this.batches = batches;
        this.users = users;
        this.profiles = profiles;
        this.attemptService = attemptService;
        this.leaderboards = leaderboards;
    }

    private static Map<String, Object> obj(Object... pairs) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) out.put((String) pairs[i], pairs[i + 1]);
        return out;
    }

    /** The students this test is for, and the attempt of each that counts. */
    private Map<String, Attempt> counted(Assessment t) {
        Map<String, List<Attempt>> by = attempts.findByTestId(t.getId()).stream().collect(Collectors.groupingBy(Attempt::getUserId));
        Map<String, Attempt> out = new LinkedHashMap<>();
        by.forEach((user, list) -> {
            Attempt a = leaderboards.rankedAttempt(t, list);
            if (a != null) out.put(user, a);
        });
        return out;
    }

    public List<Enrolment> eligible(Assessment t) {
        TestSeries series = seriesRepo.findById(t.getSeriesId()).orElse(null);
        String batch = series == null ? null : series.getBatchId();
        return enrolments.findByCourseId(t.getCourseId()).stream()
                .filter(e -> "ACTIVE".equals(e.getStatus()) && (batch == null || batch.equals(e.getBatchId()))).toList();
    }

    @Transactional(readOnly = true)
    public Map<String, Object> forTest(Assessment t) {
        Map<String, Attempt> counted = counted(t);
        List<Enrolment> eligible = eligible(t);
        List<Attempt> graded = counted.values().stream().filter(a -> Kinds.GRADED.equals(a.getStatus())).toList();
        List<Double> percents = graded.stream().map(a -> a.getPercent() == null ? 0 : a.getPercent()).sorted().toList();

        int[] buckets = new int[10];
        for (double p : percents) buckets[(int) Math.min(9, Math.max(0, Math.floor(p / 10)))]++;
        List<Map<String, Object>> distribution = new ArrayList<>();
        for (int i = 0; i < 10; i++) distribution.add(obj("label", (i * 10) + " to " + (i == 9 ? 100 : i * 10 + 9), "count", buckets[i]));

        // Question by question: the share of the marks earned, across everyone who was set it.
        Map<String, double[]> perQuestion = new LinkedHashMap<>();
        Map<String, Paper.FrozenQuestion> shape = new LinkedHashMap<>();
        Map<String, double[]> perTopic = new LinkedHashMap<>();
        Map<String, List<AttemptAnswer>> rows = answers.findByAttemptIdIn(graded.stream().map(Attempt::getId).toList()).stream()
                .collect(Collectors.groupingBy(AttemptAnswer::getAttemptId));
        for (Attempt a : graded) {
            Map<String, AttemptAnswer> mine = rows.getOrDefault(a.getId(), List.of()).stream()
                    .collect(Collectors.toMap(AttemptAnswer::getQuestionId, x -> x, (x, y) -> x));
            for (Paper.FrozenQuestion q : attemptService.frozenOf(a).allQuestions()) {
                shape.putIfAbsent(q.id(), q);
                AttemptAnswer row = mine.get(q.id());
                double awarded = Math.max(0, row == null || row.getAwarded() == null ? 0 : row.getAwarded());
                double[] s = perQuestion.computeIfAbsent(q.id(), k -> new double[5]);
                s[0] += awarded; s[1] += q.marks(); s[2]++;
                if (awarded >= q.marks()) s[3]++;
                if (row == null || row.getResponse() == null) s[4]++;
                String topic = q.topic() == null || q.topic().isBlank() ? "General" : q.topic();
                double[] ts = perTopic.computeIfAbsent(topic, k -> new double[2]);
                ts[0] += awarded; ts[1] += q.marks();
            }
        }
        List<Map<String, Object>> questions = perQuestion.entrySet().stream().map(e -> {
            Paper.FrozenQuestion q = shape.get(e.getKey());
            double[] s = e.getValue();
            return obj("id", q.id(), "title", q.title() == null || q.title().isBlank() ? shorten(q.body().prompt(), 70) : q.title(),
                    "type", q.type(), "topic", q.topic(), "average", Scoring.round(s[1] <= 0 ? 0 : 100 * s[0] / s[1]),
                    "fullMarks", (int) s[3], "skipped", (int) s[4], "answeredBy", (int) s[2]);
        }).sorted(Comparator.comparingDouble(m -> (double) m.get("average"))).toList();

        Map<String, Batch> batchById = batches.findAll().stream().collect(Collectors.toMap(Batch::getId, b -> b));
        List<Map<String, Object>> byBatch = graded.stream().collect(Collectors.groupingBy(a -> a.getBatchId() == null ? "" : a.getBatchId()))
                .entrySet().stream().map(e -> {
                    List<Attempt> list = e.getValue();
                    return obj("batch", e.getKey().isEmpty() ? "No batch" : batchById.containsKey(e.getKey()) ? batchById.get(e.getKey()).getName() : "Removed batch",
                            "students", list.size(),
                            "average", Scoring.round(list.stream().mapToDouble(a -> a.getPercent() == null ? 0 : a.getPercent()).average().orElse(0)),
                            "passRate", Scoring.round(100.0 * list.stream().filter(a -> Boolean.TRUE.equals(a.getPassed())).count() / list.size()));
                }).sorted(Comparator.comparing(m -> String.valueOf(m.get("batch")))).toList();

        int n = percents.size();
        return obj("eligible", eligible.size(), "started", counted.size(),
                "submitted", counted.values().stream().filter(a -> !a.isInProgress()).count(), "graded", n,
                "completion", eligible.isEmpty() ? null : Scoring.round(100.0 * counted.values().stream().filter(a -> !a.isInProgress()).count() / eligible.size()),
                "average", n == 0 ? null : Scoring.round(percents.stream().mapToDouble(d -> d).average().orElse(0)),
                "median", n == 0 ? null : Scoring.round(n % 2 == 1 ? percents.get(n / 2) : (percents.get(n / 2 - 1) + percents.get(n / 2)) / 2),
                "highest", n == 0 ? null : percents.get(n - 1), "lowest", n == 0 ? null : percents.get(0),
                "passRate", n == 0 ? null : Scoring.round(100.0 * graded.stream().filter(a -> Boolean.TRUE.equals(a.getPassed())).count() / n),
                "distribution", distribution, "questions", questions,
                "topics", perTopic.entrySet().stream().map(e -> obj("topic", e.getKey(),
                        "accuracy", Scoring.round(e.getValue()[1] <= 0 ? 0 : 100 * e.getValue()[0] / e.getValue()[1])))
                        .sorted(Comparator.comparingDouble(m -> (double) m.get("accuracy"))).toList(),
                "batches", byBatch);
    }

    /** Students the test is for who have not opened it. */
    public List<Map<String, Object>> notStarted(Assessment t, Set<String> batchScope) {
        Set<String> began = attempts.findByTestId(t.getId()).stream().map(Attempt::getUserId).collect(Collectors.toSet());
        Map<String, Batch> batchById = batches.findAll().stream().collect(Collectors.toMap(Batch::getId, b -> b));
        return eligible(t).stream().filter(e -> !began.contains(e.getUserId()))
                .filter(e -> batchScope == null || (e.getBatchId() != null && batchScope.contains(e.getBatchId())))
                .map(e -> obj("userId", e.getUserId(), "name", users.findById(e.getUserId()).map(User::displayNameOrEmail).orElse("Student"),
                        "batch", e.getBatchId() != null && batchById.containsKey(e.getBatchId()) ? batchById.get(e.getBatchId()).getName() : null))
                .sorted(Comparator.comparing(m -> String.valueOf(m.get("name")))).toList();
    }

    /**
     * The results as a CSV for a spreadsheet. Any cell that would be read as a formula is written
     * as text, because a student's name or answer is not ours to trust.
     */
    @Transactional(readOnly = true)
    public String exportCsv(Assessment t, Set<String> batchScope) {
        Map<String, Attempt> counted = counted(t);
        Map<String, Batch> batchById = batches.findAll().stream().collect(Collectors.toMap(Batch::getId, b -> b));
        Map<String, Integer> rankOf = t.isPractice() ? Map.of() : Ranking.rank(counted.values().stream()
                .filter(a -> Kinds.GRADED.equals(a.getStatus()))
                .map(a -> new Ranking.Entry(a.getUserId(), a.getScore() == null ? 0 : a.getScore())).toList()).stream()
                .collect(Collectors.toMap(Ranking.Placed::userId, Ranking.Placed::rank));
        List<List<String>> out = new ArrayList<>();
        out.add(List.of("Student", "Mobile", "Batch", "Status", "Score", "Out of", "Percent", "Passed", "Rank", "Submitted (UTC)", "How it ended", "Warnings", "Flagged"));
        counted.values().stream()
                .filter(a -> batchScope == null || (a.getBatchId() != null && batchScope.contains(a.getBatchId())))
                .sorted(Comparator.comparing((Attempt a) -> a.getPercent() == null ? -1 : a.getPercent()).reversed()).forEach(a -> {
            User u = users.findById(a.getUserId()).orElse(null);
            String name = u == null ? "Student" : u.displayNameOrEmail();
            String mobile = profiles.findById(a.getUserId()).map(StudentProfile::getPhone).orElse("");
            boolean done = Kinds.GRADED.equals(a.getStatus());
            out.add(java.util.stream.Stream.of(name, mobile, a.getBatchId() != null && batchById.containsKey(a.getBatchId()) ? batchById.get(a.getBatchId()).getName() : "",
                    a.getStatus(), done ? String.valueOf(a.getScore()) : "", done ? String.valueOf(a.getMaxScore()) : "",
                    done ? String.valueOf(a.getPercent()) : "", !done || a.getPassed() == null ? "" : a.getPassed() ? "yes" : "no",
                    done && rankOf.containsKey(a.getUserId()) ? String.valueOf(rankOf.get(a.getUserId())) : "",
                    a.getSubmittedAt() == null ? "" : a.getSubmittedAt().toString(), ended(a),
                    String.valueOf(a.getStrikes()), Boolean.TRUE.equals(a.getFlaggedForReview()) ? "yes" : "no")
                    .map(Csv::safeForSpreadsheet).toList());
        });
        return Csv.write(out);
    }

    /** How an attempt came to an end, in words a person reading the spreadsheet understands. */
    private static String ended(Attempt a) {
        if (a.getFinalizedBy() == null) return "";
        return switch (a.getFinalizedBy()) {
            case "STUDENT" -> "Submitted by the student";
            case "EXPIRY" -> "Time ran out";
            case "STAFF" -> "Closed by staff";
            case "POLICY" -> "Submitted automatically: left the test " + a.getStrikes() + " times";
            default -> a.getFinalizedBy();
        };
    }

    private static String shorten(String s, int max) {
        return s == null ? "" : s.length() > max ? s.substring(0, max) + "…" : s;
    }
}
