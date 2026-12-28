package com.devanshedutech.portal.service;

import com.devanshedutech.model.Batch;
import com.devanshedutech.model.Course;
import com.devanshedutech.portal.model.Assessment;
import com.devanshedutech.portal.model.Paper;
import com.devanshedutech.portal.model.Question;
import com.devanshedutech.portal.model.QuestionVersion;
import com.devanshedutech.portal.model.TestSeries;
import com.devanshedutech.portal.repo.AssessmentRepository;
import com.devanshedutech.portal.repo.QuestionRepository;
import com.devanshedutech.portal.repo.QuestionVersionRepository;
import com.devanshedutech.repository.BatchRepository;
import com.devanshedutech.repository.CourseRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Gives a test that already exists to more students: other batches of its course, or the
 * students of another course.
 *
 * <p>Each batch gets its own copy of the test, so each has its own results and ranks, and the
 * students who already have the test are not touched. Inside one course the copies use the
 * same questions. A question belongs to one course, so for another course the questions are
 * copied into that course's bank first, once: giving the test there again uses those copies.</p>
 */
@Service
public class TestSharing {

    private final TestBuilder builder;
    private final QuickTest quick;
    private final AssessmentRepository tests;
    private final QuestionRepository questions;
    private final QuestionVersionRepository versions;
    private final CourseRepository courses;
    private final BatchRepository batches;

    public TestSharing(TestBuilder builder, QuickTest quick, AssessmentRepository tests, QuestionRepository questions,
                       QuestionVersionRepository versions, CourseRepository courses, BatchRepository batches) {
        this.builder = builder;
        this.quick = quick;
        this.tests = tests;
        this.questions = questions;
        this.versions = versions;
        this.courses = courses;
        this.batches = batches;
    }

    /**
     * @param courseId the course whose students get it; empty means the test's own course
     * @param batchIds the batches that get it; empty means every student of the course
     * @param publish  true gives it to the students now; false keeps the copies as drafts
     */
    public record Input(String courseId, List<String> batchIds, Instant opensAt, Instant closesAt, Boolean publish) {}

    /** One copy that was made. {@code batch} is null when it is for every student of the course. */
    public record Given(String testId, String batchId, String batch, String status) {}

    public record Result(String title, String courseId, String course, List<Given> given, String status, int questionsCopied) {}

    private static ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    @Transactional
    public Result give(String testId, Input in, String by) {
        Assessment source = builder.requireTest(testId);
        String courseId = in.courseId() == null || in.courseId().isBlank() ? source.getCourseId() : in.courseId();
        Course course = courses.findById(courseId).orElseThrow(() -> bad("Choose a course from the list."));
        boolean sameCourse = courseId.equals(source.getCourseId());

        // Who gets it: the batches that were ticked, or (none ticked) every student of the course.
        List<Batch> chosen = new ArrayList<>();
        if (in.batchIds() != null) {
            for (String id : in.batchIds()) {
                if (id == null || id.isBlank() || chosen.stream().anyMatch(b -> b.getId().equals(id))) continue;
                Batch b = batches.findById(id).orElseThrow(() -> bad("One of the batches no longer exists. Refresh the page."));
                if (!courseId.equals(b.getCourseId())) throw bad(b.getName() + " is not a batch of " + course.getName() + ".");
                chosen.add(b);
            }
        }
        List<Batch> targets = new ArrayList<>(chosen);
        if (targets.isEmpty()) targets.add(null);

        // Nobody should find the same test twice in their list.
        List<TestSeries> seriesOfCourse = new ArrayList<>();
        Map<String, TestSeries> seriesById = new HashMap<>();
        for (Assessment other : tests.findByCourseId(courseId)) {
            if (!other.getTitle().equalsIgnoreCase(source.getTitle())) continue;
            TestSeries s = seriesById.computeIfAbsent(other.getSeriesId(), builder::requireSeries);
            if (!seriesOfCourse.contains(s)) seriesOfCourse.add(s);
        }
        for (Batch target : targets) {
            String who = target == null ? "Every student of " + course.getName() : target.getName();
            for (TestSeries s : seriesOfCourse) {
                boolean wholeCourse = s.getBatchId() == null;
                if (wholeCourse && target != null) {
                    throw bad("Every student of " + course.getName() + " already has a test called \"" + source.getTitle() + "\", and that includes " + target.getName() + ".");
                }
                if (Objects.equals(s.getBatchId(), target == null ? null : target.getId())) {
                    throw bad(who + " already " + (target == null ? "have" : "has") + " a test called \"" + source.getTitle() + "\". Choose other students, or change the name of this test first.");
                }
                if (target == null) {
                    throw bad("A batch of " + course.getName() + " already has a test called \"" + source.getTitle() + "\". Tick the batches that do not have it yet.");
                }
            }
        }

        boolean practice = source.isPractice();
        boolean publish = Boolean.TRUE.equals(in.publish());
        Instant now = Instant.now();
        Instant opensAt = in.opensAt() != null && in.opensAt().isAfter(now) ? in.opensAt() : null;
        Instant closesAt = practice ? null : in.closesAt();
        if (!practice && publish && (closesAt == null || !closesAt.isAfter(now))) {
            throw bad("Choose when the exam closes for these students. It must be a time in the future.");
        }
        if (opensAt != null && closesAt != null && !closesAt.isAfter(opensAt)) {
            throw bad("The closing time must be after the time students can start.");
        }

        // The paper: the same sections, marks and rules, pointing at questions of the target course.
        Paper.Config config = builder.configOf(source);
        int copied = 0;
        List<Paper.Section> sections = new ArrayList<>();
        for (Paper.Section section : config.sectionsOrEmpty()) {
            List<Paper.Item> items = new ArrayList<>();
            for (Paper.Item item : section.items() == null ? List.<Paper.Item>of() : section.items()) {
                Question q = builder.requireQuestion(item.questionId() == null ? "" : item.questionId());
                if (!sameCourse) {
                    if ("DATA_SCIENCE".equals(q.getType())) {
                        throw bad("This test has a data project, and its dataset belongs to this course only. In " + course.getName()
                                + ", add the dataset under More → Data projects and press \"Give to students\" there.");
                    }
                    Question there = copyInto(q, courseId);
                    if (there == null) {
                        there = copy(q, courseId, by, now);
                        copied++;
                    }
                    q = there;
                }
                items.add(new Paper.Item(q.getId(), item.marks(), item.negative(), item.partial()));
            }
            sections.add(new Paper.Section(section.id(), section.title(), section.timeLimitSeconds(), section.mandatory(), items, section.countBest()));
        }
        Paper.Config paper = new Paper.Config(config.syllabus(), config.allowedTools(), config.integrityRules(), config.passPercent(),
                config.rankingPolicy(), config.shuffleQuestions(), config.shuffleOptions(), config.strikeThreshold(), config.autoSubmitOnStrikes(),
                config.showSolutions(), config.floorAtZero(), sections, config.autoSubmitAfter(), config.camera());

        List<Given> given = new ArrayList<>();
        for (Batch target : targets) {
            String batchId = target == null ? null : target.getId();
            TestSeries series = quick.classTests(courseId, batchId, by);
            Assessment t = builder.saveTest(null, new TestBuilder.TestInput(series.getId(), source.getTitle(), source.getKind(), source.getPolicy(),
                    opensAt, closesAt, source.getDurationSeconds(), source.getMaxAttempts(), null, source.getWeight(), source.getRequired(),
                    source.getFreeAccess(), paper), by);
            if (publish) t = builder.publish(t.getId());
            given.add(new Given(t.getId(), batchId, target == null ? null : target.getName(), t.getStatus()));
        }
        return new Result(source.getTitle(), courseId, course.getName(), given, given.get(0).status(), copied);
    }

    /** A question of the target course that is this very question: the original it was copied from, or an earlier copy of it. */
    private Question copyInto(Question q, String courseId) {
        String origin = q.getCopiedFromId() == null ? q.getId() : q.getCopiedFromId();
        List<Question> candidates = new ArrayList<>(questions.findByCourseIdAndCopiedFromId(courseId, origin));
        questions.findById(origin).filter(o -> courseId.equals(o.getCourseId())).ifPresent(candidates::add);
        return candidates.stream().filter(c -> "ACTIVE".equals(c.getStatus()) && Objects.equals(c.getType(), q.getType())
                && Objects.equals(c.getBody(), q.getBody()) && Objects.equals(c.getAnswerKey(), q.getAnswerKey())).findFirst().orElse(null);
    }

    /** The same question in another course's bank. A program or query that passed its check keeps that: nothing in it changed. */
    private Question copy(Question q, String courseId, String by, Instant now) {
        boolean checked = q.getVerifiedVersion() != null && q.getVerifiedVersion().equals(q.getVersion());
        Question copy = Question.builder().id(UUID.randomUUID().toString()).courseId(courseId)
                .copiedFromId(q.getCopiedFromId() == null ? q.getId() : q.getCopiedFromId())
                .type(q.getType()).title(q.getTitle()).module(q.getModule()).topic(q.getTopic()).tags(q.getTags())
                .difficulty(q.getDifficulty()).status("ACTIVE").version(1)
                .body(q.getBody()).answerKey(q.getAnswerKey()).defaultMarks(q.getDefaultMarks())
                .verifiedVersion(checked ? 1 : null).verifyNote(checked ? null : q.getVerifyNote())
                .createdById(by).createdAt(now).updatedAt(now).build();
        questions.save(copy);
        versions.save(QuestionVersion.builder().id(UUID.randomUUID().toString()).questionId(copy.getId())
                .version(1).body(copy.getBody()).answerKey(copy.getAnswerKey()).savedById(by).savedAt(now).build());
        return copy;
    }
}
