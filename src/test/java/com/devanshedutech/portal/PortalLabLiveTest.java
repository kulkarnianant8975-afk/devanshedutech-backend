package com.devanshedutech.portal;

import com.devanshedutech.model.Course;
import com.devanshedutech.model.Lead;
import com.devanshedutech.model.User;
import com.devanshedutech.model.crm.Stage;
import com.devanshedutech.portal.model.Assessment;
import com.devanshedutech.portal.model.Attempt;
import com.devanshedutech.portal.model.AttemptAnswer;
import com.devanshedutech.portal.model.Kinds;
import com.devanshedutech.portal.model.Paper;
import com.devanshedutech.portal.model.Question;
import com.devanshedutech.portal.model.TestSeries;
import com.devanshedutech.portal.repo.AttemptAnswerRepository;
import com.devanshedutech.portal.repo.AttemptRepository;
import com.devanshedutech.portal.repo.ExecutionJobRepository;
import com.devanshedutech.portal.repo.QuestionRepository;
import com.devanshedutech.portal.runner.HttpRunner;
import com.devanshedutech.portal.runner.Runner;
import com.devanshedutech.portal.service.AttemptService;
import com.devanshedutech.portal.service.JobWorker;
import com.devanshedutech.portal.service.Json;
import com.devanshedutech.portal.service.LabService;
import com.devanshedutech.portal.service.PortalAccess;
import com.devanshedutech.portal.service.PortalProblem;
import com.devanshedutech.portal.service.Scoring;
import com.devanshedutech.portal.service.StudentAccounts;
import com.devanshedutech.portal.service.StudentViews;
import com.devanshedutech.portal.service.TestBuilder;
import com.devanshedutech.portal.service.TestOperations;
import com.devanshedutech.repository.CourseRepository;
import com.devanshedutech.repository.LeadRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;

/**
 * Coding and SQL questions graded by the real runner, end to end.
 *
 * <p>Runs only where a runner is available (see runner/README.md):
 * {@code RUNNER_URL=http://127.0.0.1:8090 RUNNER_TOKEN=... mvn test -Dtest=PortalLabLiveTest}.
 * Everything else about labs is covered without Docker in {@link LabGraderTest}.</p>
 */
@EnabledIfEnvironmentVariable(named = "RUNNER_URL", matches = ".+")
@SpringBootTest(properties = {"app.portal.enabled=true", "app.portal.runner.url=${RUNNER_URL:}",
        "app.portal.runner.token=${RUNNER_TOKEN:}", "app.portal.runner.poll-ms=400"})
class PortalLabLiveTest {

    static final class MovableClock extends Clock {
        private volatile Instant now = Instant.now();
        void advance(Duration d) { now = now.plus(d); }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }

    @Autowired PortalAccess access;
    @Autowired StudentAccounts accounts;
    @Autowired TestBuilder builder;
    @Autowired TestOperations operations;
    @Autowired AttemptService attemptService;
    @Autowired LabService labs;
    @Autowired JobWorker worker;
    @Autowired StudentViews views;
    @Autowired CourseRepository courses;
    @Autowired LeadRepository leads;
    @Autowired AttemptRepository attempts;
    @Autowired AttemptAnswerRepository answers;
    @Autowired ExecutionJobRepository jobs;
    @Autowired QuestionRepository questions;
    @MockitoSpyBean HttpRunner runner;

    final MovableClock clock = new MovableClock();
    final String staffId = "staff-" + UUID.randomUUID();
    Course course;
    static long phone = 7100000000L + (System.nanoTime() % 90000000L);

    static final String FORMULA = "n = int(input())\nprint(n * (n + 1) // 2)\n";
    static final String LOOP = "n = int(input())\nt = 0\nfor i in range(1, n + 1):\n    t += i\nprint(t)\n";
    static final String WRONG = "n = int(input())\nprint(n * n)\n";

    static final String SETUP = """
            create table customers (id int primary key, name text not null, city text);
            create table orders (id int primary key, customer_id int references customers(id), amount numeric(10,2), note text);
            insert into customers values (1,'Asha','Parbhani'),(2,'Bala','Nanded'),(3,'Chitra',null),(4,'Dev','Parbhani');
            insert into orders values (1,1,100.00,'first'),(2,1,100.00,''),(3,2,250.50,null),(4,2,null,'unpriced'),(5,1,75.25,null);
            """;
    static final String HIDDEN = SETUP.replace("(4,'Dev','Parbhani')", "(4,'Dev','Parbhani'),(5,'Esha','Latur')")
            .replace("(5,1,75.25,null)", "(5,1,75.25,null),(6,5,10.00,null),(7,5,10.00,null)");
    static final String REFERENCE = "select c.name, coalesce(sum(o.amount), 0) as total from customers c "
            + "left join orders o on o.customer_id = c.id group by c.id, c.name";
    static final String EQUIVALENT = "select name, (select coalesce(sum(amount), 0) from orders where customer_id = customers.id) as total\nfrom customers";
    static final String INNER_JOIN = "select c.name, sum(o.amount) from customers c join orders o on o.customer_id = c.id group by c.name";

    @BeforeEach
    void setUp() {
        access.setClock(clock);
        String id = UUID.randomUUID().toString();
        course = courses.save(Course.builder().id(id).name("Labs " + id.substring(0, 6)).slug("lab-" + id).build());
    }

    @AfterEach
    void tearDown() {
        Mockito.reset(runner);
        access.setClock(Clock.systemUTC());
    }

    User student(String name) {
        Lead lead = leads.save(Lead.builder().id(UUID.randomUUID().toString()).fullName(name)
                .mobileNumber(String.valueOf(phone++)).stage(Stage.ENROLLED).courseId(course.getId()).build());
        User u = accounts.createFromLead(lead.getId(), null, staffId).user();
        accounts.enrol(u.getId(), course.getId(), null, "PAID", "ACTIVE", null, staffId);
        return u;
    }

    Question codingQuestion(String expectedForHidden) {
        return builder.saveQuestion(null, new TestBuilder.QuestionInput(course.getId(), "CODING", "Sum to n", "Loops", "Loops", null, "MEDIUM", "ACTIVE",
                new Paper.Body("Read n and print 1 + 2 + … + n.", null, null, null, null, null,
                        new Paper.CodeSpec(List.of("python", "cpp"), Map.of("python", "n = int(input())\n"),
                                List.of(new Paper.Sample("4", "10", "1 + 2 + 3 + 4")), "1 ≤ n ≤ 10^9", 1000, 128), null, null),
                new Paper.Key(null, null, null, null, null, "Use n(n+1)/2; a loop is too slow for large n.", null, null,
                        new Paper.CodeKey(List.of(
                                new Paper.TestCase("sample", "4", "10", 1.0, true, null),
                                new Paper.TestCase("hidden-small", "100", expectedForHidden, 1.0, false, "Correctness"),
                                new Paper.TestCase("hidden-large", "1000000000", "500000000500000000", 2.0, false, "Speed")),
                                "EXACT", null, Map.of("python", FORMULA), 3), null, null), 8.0), staffId);
    }

    Question sqlQuestion() {
        return builder.saveQuestion(null, new TestBuilder.QuestionInput(course.getId(), "SQL", "Total per customer", "Joins", "Joins", null, "MEDIUM", "ACTIVE",
                new Paper.Body("List every customer with the total of their orders. Customers with no orders show 0.", null, null, null, null, null,
                        null, new Paper.SqlSpec("read", null), null),
                new Paper.Key(null, null, null, null, null, "A LEFT JOIN keeps customers who have no orders.", null, null, null,
                        new Paper.SqlKey(List.of(new Paper.Fixture("sample", "Sample", SETUP), new Paper.Fixture("hidden", "Hidden", HIDDEN)),
                                REFERENCE, false, false, 2, null), null), 6.0), staffId);
    }

    Assessment test(String policy, Question... qs) {
        TestSeries s = builder.saveSeries(null, new TestBuilder.SeriesInput(course.getId(), null, "Labs", null, null, null, null, "DRAFT"), staffId);
        List<Paper.Item> items = java.util.Arrays.stream(qs).map(q -> new Paper.Item(q.getId(), q.getDefaultMarks(), 0.0, null)).toList();
        Paper.Config config = new Paper.Config(null, null, null, 40.0, "FIRST", false, false, 3, false, true, true,
                List.of(new Paper.Section("s1", "Lab", null, true, items)));
        Assessment t = builder.saveTest(null, new TestBuilder.TestInput(s.getId(), "Lab test", "CODING_CHALLENGE", policy,
                null, clock.instant().plusSeconds(7200), 3600, 1, null, 1.0, true, false, config), staffId);
        return builder.publish(t.getId());
    }

    static AttemptService.SaveItem code(Question q, int rev, String source) {
        return new AttemptService.SaveItem(q.getId(), rev, new Paper.Response(null, null, source, "python", null, null), false, true);
    }

    static AttemptService.SaveItem sql(Question q, int rev, String query) {
        return new AttemptService.SaveItem(q.getId(), rev, new Paper.Response(null, null, query), false, true);
    }

    /** The grading queue is worked by the application's own timer; the test only waits for it. */
    <T> T await(Supplier<T> probe, java.util.function.Predicate<T> ready, String what) {
        long end = System.currentTimeMillis() + 90_000;
        T value = probe.get();
        while (!ready.test(value)) {
            if (System.currentTimeMillis() > end) fail("Timed out waiting for " + what + "; last value " + value);
            try { Thread.sleep(250); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            value = probe.get();
        }
        return value;
    }

    Attempt graded(String attemptId) {
        return await(() -> attempts.findById(attemptId).orElseThrow(), a -> Kinds.GRADED.equals(a.getStatus()) || Kinds.AWAITING_REVIEW.equals(a.getStatus()), "grading of " + attemptId);
    }

    @Test
    @DisplayName("a coding question is checked against its own reference, then marks each student's program by tests passed")
    void codingChallenge() {
        Question q = builder.verify(codingQuestion("5050").getId());
        assertEquals(q.getVersion(), q.getVerifiedVersion(), q.getVerifyNote());
        Assessment t = test("STANDARD", q);

        User fast = student("Fast"), slow = student("Slow"), wrong = student("Wrong"), blank = student("Blank");
        Attempt a1 = attemptService.start(fast, t.getId(), false).attempt();
        attemptService.save(fast, a1.getId(), a1.getLeaseId(), List.of(code(q, 1, FORMULA)));
        Attempt a2 = attemptService.start(slow, t.getId(), false).attempt();
        attemptService.save(slow, a2.getId(), a2.getLeaseId(), List.of(code(q, 1, LOOP)));
        Attempt a3 = attemptService.start(wrong, t.getId(), false).attempt();
        attemptService.save(wrong, a3.getId(), a3.getLeaseId(), List.of(code(q, 1, WRONG)));
        Attempt a4 = attemptService.start(blank, t.getId(), false).attempt();

        // The paper carries the samples and limits, and none of the tests or the reference.
        // (Read from the student who has typed nothing, so their own answer cannot be mistaken for a leak.)
        String paper = Json.write(views.paper(a4));
        assertTrue(paper.contains("1 + 2 + 3 + 4"));
        assertFalse(paper.contains("500000000500000000"), "a private expected output leaked");
        assertFalse(paper.contains("hidden-large"));
        assertFalse(paper.contains("n * (n + 1)"), "the reference solution leaked");

        // Run with own input, and against the samples, while the exam is open.
        Map<String, Object> custom = labs.runCode(fast, a1.getId(), a1.getLeaseId(), q.getId(), "python", FORMULA, "10", false);
        assertEquals("OK", custom.get("status"));
        assertEquals("55\n", custom.get("stdout"));
        Map<String, Object> samples = labs.runCode(slow, a2.getId(), a2.getLeaseId(), q.getId(), "python", LOOP, null, true);
        assertEquals(1, samples.get("passed"));
        assertEquals(1, samples.get("total"), "only the sample test is run here, never a private one");
        assertEquals("LANGUAGE", assertThrows(PortalProblem.class,
                () -> labs.runCode(fast, a1.getId(), a1.getLeaseId(), q.getId(), "java", "x", null, false)).code());

        Attempt submitted = attemptService.submit(fast, a1.getId(), a1.getLeaseId());
        assertEquals(Kinds.GRADING, submitted.getStatus(), "the receipt does not wait for the runner");
        assertNotNull(submitted.getReceiptId());
        attemptService.submit(slow, a2.getId(), a2.getLeaseId());
        attemptService.submit(wrong, a3.getId(), a3.getLeaseId());
        assertEquals(Kinds.GRADED, attemptService.submit(blank, a4.getId(), a4.getLeaseId()).getStatus(), "nothing to run for a blank answer");

        assertEquals(8.0, graded(a1.getId()).getScore());
        assertEquals(4.0, graded(a2.getId()).getScore(), "the loop passes the sample and the small test, then times out: 2 of 4 weight");
        assertEquals(0.0, graded(a3.getId()).getScore());
        assertEquals(0.0, graded(a4.getId()).getScore());

        operations.close(t.getId());
        operations.release(t.getId());
        @SuppressWarnings("unchecked")
        Map<String, Object> lab = (Map<String, Object>) firstQuestion(views.result(slow, a2.getId())).get("lab");
        String feedback = Json.write(lab);
        assertTrue(feedback.contains("TIMEOUT"));
        assertTrue(feedback.contains("\"Speed\""));
        assertFalse(feedback.contains("1000000000"), "the private input is not in the feedback even after release");
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> firstQuestion(Map<String, Object> result) {
        List<Map<String, Object>> sections = (List<Map<String, Object>>) result.get("sections");
        return ((List<Map<String, Object>>) sections.get(0).get("questions")).get(0);
    }

    @Test
    @DisplayName("a wrong expected output is caught by the question's own check, and blocks publishing")
    void wrongKeyIsCaughtBeforeStudents() {
        Question q = builder.verify(codingQuestion("5051").getId());
        assertNull(q.getVerifiedVersion());
        assertTrue(q.getVerifyNote().contains("fails 1 of 3 tests"), q.getVerifyNote());
        TestSeries s = builder.saveSeries(null, new TestBuilder.SeriesInput(course.getId(), null, "Bad", null, null, null, null, "DRAFT"), staffId);
        Paper.Config config = new Paper.Config(null, null, null, 40.0, "FIRST", false, false, 3, false, true, true,
                List.of(new Paper.Section("s1", "Lab", null, true, List.of(new Paper.Item(q.getId(), 8.0, 0.0, null)))));
        Assessment t = builder.saveTest(null, new TestBuilder.TestInput(s.getId(), "Bad", "CODING_CHALLENGE", "STANDARD",
                null, clock.instant().plusSeconds(7200), 3600, 1, null, 1.0, true, false, config), staffId);
        assertTrue(builder.validate(t, clock.instant()).stream().anyMatch(p -> p.contains("has not passed its check")));
    }

    @Test
    @DisplayName("Submit for Grading fixes which version counts; in an exam it reveals nothing about private tests")
    void submitForGrading() {
        Question q = builder.verify(codingQuestion("5050").getId());
        Assessment t = test("STANDARD", q);
        User asha = student("Asha");
        Attempt a = attemptService.start(asha, t.getId(), false).attempt();

        Map<String, Object> first = labs.submitForGrading(asha, a.getId(), a.getLeaseId(), q.getId(),
                new Paper.Response(null, null, FORMULA, "python", null, null));
        assertEquals(true, first.get("graded"));
        assertNull(first.get("awarded"), "no marks are shown before results are released");
        String shown = Json.write(first.get("feedback"));
        assertTrue(shown.contains("\"sample\""));
        assertFalse(shown.contains("hidden-"), "private tests are not mentioned");
        assertFalse(shown.contains("groups"));
        assertTrue(a.isInProgress() && attempts.findById(a.getId()).orElseThrow().isInProgress(), "the exam carries on");

        // The student keeps typing and breaks the program, but does not submit it again.
        attemptService.save(asha, a.getId(), a.getLeaseId(), List.of(code(q, 1, WRONG)));
        Attempt done = attemptService.submit(asha, a.getId(), a.getLeaseId());
        assertEquals(Kinds.GRADED, done.getStatus(), "already graded during the exam, so nothing is queued");
        assertEquals(8.0, done.getScore(), "the version submitted for grading is the one marked");

        // The limit on graded submissions holds.
        User bala = student("Bala");
        Attempt b = attemptService.start(bala, t.getId(), false).attempt();
        for (int i = 0; i < 3; i++) {
            labs.submitForGrading(bala, b.getId(), b.getLeaseId(), q.getId(), new Paper.Response(null, null, WRONG + "#" + i, "python", null, null));
        }
        assertEquals("LIMIT", assertThrows(PortalProblem.class, () -> labs.submitForGrading(bala, b.getId(), b.getLeaseId(), q.getId(),
                new Paper.Response(null, null, FORMULA, "python", null, null))).code());
    }

    @Test
    @DisplayName("SQL: the schema is described, queries run in a private lab, and equivalent answers are both right")
    void sqlLab() {
        Question q = builder.verify(sqlQuestion().getId());
        assertEquals(q.getVersion(), q.getVerifiedVersion(), q.getVerifyNote());
        Paper.Body body = Json.read(q.getBody(), Paper.Body.class);
        assertEquals(List.of("customers", "orders"), body.sql().tables().stream().map(Paper.TableInfo::name).toList());
        assertEquals("customers", body.sql().tables().get(1).foreignKeys().get(0).refTable());

        Assessment t = test("STANDARD", q);
        User asha = student("Asha"), bala = student("Bala"), chitra = student("Chitra");
        Attempt a = attemptService.start(asha, t.getId(), false).attempt();
        Attempt b = attemptService.start(bala, t.getId(), false).attempt();
        Attempt c = attemptService.start(chitra, t.getId(), false).attempt();

        String paper = Json.write(views.paper(a));
        assertTrue(paper.contains("\"customers\""), "the schema explorer's content is on the paper");
        assertFalse(paper.contains("left join"), "the reference query leaked");
        assertFalse(paper.contains("Esha"), "hidden data leaked");

        Map<String, Object> run = labs.runSql(asha, a.getId(), a.getLeaseId(), q.getId(),
                "select name, city from customers order by id", false);
        assertEquals(true, run.get("ok"));
        @SuppressWarnings("unchecked")
        List<List<String>> rows = (List<List<String>>) run.get("rows");
        assertEquals("Chitra", rows.get(2).get(0));
        assertNull(rows.get(2).get(1), "NULL arrives as NULL, not as text");

        Map<String, Object> bad = labs.runSql(asha, a.getId(), a.getLeaseId(), q.getId(), "select name,\n       citty\nfrom customers", false);
        @SuppressWarnings("unchecked")
        Map<String, Object> error = (Map<String, Object>) bad.get("error");
        assertEquals(2, error.get("line"));
        assertEquals(8, error.get("column"));
        assertEquals(false, labs.runSql(asha, a.getId(), a.getLeaseId(), q.getId(), "delete from orders", false).get("ok"));

        attemptService.save(asha, a.getId(), a.getLeaseId(), List.of(sql(q, 1, REFERENCE.replace("c.id, c.name", "c.name, c.id"))));
        attemptService.save(bala, b.getId(), b.getLeaseId(), List.of(sql(q, 1, EQUIVALENT)));
        attemptService.save(chitra, c.getId(), c.getLeaseId(), List.of(sql(q, 1, INNER_JOIN)));
        attemptService.submit(asha, a.getId(), a.getLeaseId());
        attemptService.submit(bala, b.getId(), b.getLeaseId());
        attemptService.submit(chitra, c.getId(), c.getLeaseId());

        assertEquals(6.0, graded(a.getId()).getScore());
        assertEquals(6.0, graded(b.getId()).getScore(), "a correlated subquery gives the same rows as the join");
        assertEquals(0.0, graded(c.getId()).getScore(), "an inner join drops customers with no orders");
        AttemptAnswer wrong = answers.findByAttemptIdAndQuestionId(c.getId(), q.getId()).orElseThrow();
        assertTrue(wrong.getAutoFeedback().contains("Expected 4 rows, got 2"), wrong.getAutoFeedback());
    }

    @Autowired com.devanshedutech.portal.service.Datasets datasets;

    static String examCsv() {
        StringBuilder csv = new StringBuilder("student,hours,attendance,passed\n");
        for (int i = 1; i <= 80; i++) {
            int hours = (i * 7) % 10;
            csv.append("S").append(i).append(',').append(hours).append(',').append(55 + (i * 3) % 40).append(',').append(hours >= 5 ? 1 : 0).append('\n');
        }
        return csv.toString();
    }

    static final String BASELINE = "predictions = pd.DataFrame({'student': test['student'], 'passed': 0})";
    static final String MODEL = """
            from sklearn.linear_model import LogisticRegression
            model = LogisticRegression(random_state=42).fit(df[['hours', 'attendance']], df['passed'])
            predictions = pd.DataFrame({'student': test['student'], 'passed': model.predict(test[['hours', 'attendance']])})
            """;

    @Test
    @DisplayName("data science: the notebook is re-run from clean, and its predictions are scored against answers it never saw")
    void dataScience() {
        var d = datasets.create(new com.devanshedutech.portal.service.Datasets.Input(course.getId(), "Exam results", "Who passes?",
                "classification", "passed", "student", List.of(), examCsv(), 0.25, 42), staffId);
        Question q = builder.saveQuestion(null, new TestBuilder.QuestionInput(course.getId(), "DATA_SCIENCE", "Predict passes", "ML", "Classification", null, "MEDIUM", "ACTIVE",
                new Paper.Body("Train a model that predicts whether a student passes.", null, null, null, null, null, null, null,
                        new Paper.DsSpec(d.getId(), "passed", "student", "classification", "accuracy", true, true, List.of("df.head()", BASELINE), 5)),
                new Paper.Key(null, null, null, null, null, "Hours studied decides it.", null, null, null, null, new Paper.DsKey(0.5, 0.95, true)), 10.0), staffId);
        q = builder.verify(q.getId());
        assertEquals(q.getVersion(), q.getVerifiedVersion(), q.getVerifyNote());
        Assessment t = test("STANDARD", q);
        String qid = q.getId();

        User asha = student("Asha"), bala = student("Bala"), chitra = student("Chitra"), dev = student("Dev");
        Attempt a = attemptService.start(asha, t.getId(), false).attempt();

        // The paper and the data tabs carry the training data's description and none of the answers.
        Map<String, Object> meta = labs.dataset(asha, a.getId(), qid);
        assertEquals(20, meta.get("testRows"));
        assertEquals("accuracy", meta.get("metric"));
        String everything = Json.write(views.paper(a)) + Json.write(meta)
                + Json.write(labs.datasetRows(asha, a.getId(), qid, "test", 0, 100, null, false, null, null, null));
        assertFalse(everything.contains("\"labels\""));
        assertFalse(Json.write(labs.datasetRows(asha, a.getId(), qid, "test", 0, 100, null, false, null, null, null)).contains("passed"),
                "the test rows are shown without the target column");

        // The studio: df is loaded, a cell shows a table, state carries over.
        assertEquals(true, labs.dsOpen(asha, a.getId(), a.getLeaseId(), qid).get("ok"));
        Map<String, Object> shape = labs.dsExec(asha, a.getId(), a.getLeaseId(), qid, "print(df.shape, test.shape)\ndf.head(2)");
        String shown = Json.write(shape.get("outputs"));
        assertTrue(shown.contains("(60, 4) (20, 3)"), shown);
        assertTrue(shown.contains("\"table\""));

        java.util.function.BiConsumer<User, List<String>> sit = (student, cells) -> {
            Attempt x = student == asha ? a : attemptService.start(student, t.getId(), false).attempt();
            attemptService.save(student, x.getId(), x.getLeaseId(), List.of(new AttemptService.SaveItem(qid, 1,
                    new Paper.Response(null, null, null, null, null, cells), false, true)));
            attemptService.submit(student, x.getId(), x.getLeaseId());
        };
        sit.accept(asha, List.of("df.describe()", MODEL));
        sit.accept(bala, List.of(BASELINE));
        sit.accept(chitra, List.of("x = undefined_name + 1", MODEL));
        sit.accept(dev, List.of("model = 'trained in my head'"));

        java.util.function.Function<User, AttemptAnswer> answer = student -> {
            Attempt x = attempts.findByTestIdAndUserIdOrderByAttemptNumberAsc(t.getId(), student.getId()).get(0);
            graded(x.getId());
            return answers.findByAttemptIdAndQuestionId(x.getId(), qid).orElseThrow();
        };
        AttemptAnswer model = answer.apply(asha);
        assertEquals(10.0, model.getAwarded(), model.getAutoFeedback());
        assertTrue(model.getAutoFeedback().contains("\"score\":1.0"));

        AttemptAnswer baseline = answer.apply(bala);
        assertTrue(baseline.getAwarded() < 3.0, "predicting 0 for everyone scores near the no-marks line: " + baseline.getAutoFeedback());

        AttemptAnswer broken = answer.apply(chitra);
        assertEquals(0.0, broken.getAwarded());
        assertTrue(broken.getAutoFeedback().contains("Cell 1 failed when the notebook was run from the start"), broken.getAutoFeedback());
        assertTrue(broken.getAutoFeedback().contains("undefined_name"));

        AttemptAnswer none = answer.apply(dev);
        assertEquals(0.0, none.getAwarded());
        assertTrue(none.getAutoFeedback().contains("predictions"), none.getAutoFeedback());

        // Reproducible: grading the same notebook again gives the same score.
        var again = new com.devanshedutech.portal.service.LabGrading.Graded[1];
        Attempt ashas = attempts.findById(a.getId()).orElseThrow();
        var frozen = attemptService.frozenOf(ashas).allQuestions().get(0);
        again[0] = gradingBean.grade(frozen, attemptService.keysOf(ashas).get(qid), AttemptService.counted(model));
        assertEquals(model.getAwarded(), again[0].awarded());
    }

    @Autowired com.devanshedutech.portal.service.LabGrading gradingBean;

    @Test
    @DisplayName("a runner outage delays grading and then asks a person; it never becomes a zero")
    void outage() {
        Question q = builder.verify(codingQuestion("5050").getId());
        Assessment t = test("STANDARD", q);
        User asha = student("Asha");
        Attempt a = attemptService.start(asha, t.getId(), false).attempt();
        attemptService.save(asha, a.getId(), a.getLeaseId(), List.of(code(q, 1, FORMULA)));

        Mockito.doThrow(new Runner.Unavailable("down")).when(runner).code(anyString(), anyString(), anyList(), anyInt(), anyInt());
        // Running code says so plainly, and the exam is unaffected.
        assertEquals("RUNNER_DOWN", assertThrows(PortalProblem.class,
                () -> labs.runCode(asha, a.getId(), a.getLeaseId(), q.getId(), "python", FORMULA, "1", false)).code());
        Map<String, Object> recorded = labs.submitForGrading(asha, a.getId(), a.getLeaseId(), q.getId(),
                new Paper.Response(null, null, FORMULA, "python", null, null));
        assertEquals(true, recorded.get("recorded"));
        assertEquals(false, recorded.get("graded"));

        Attempt submitted = attemptService.submit(asha, a.getId(), a.getLeaseId());
        assertEquals(Kinds.GRADING, submitted.getStatus());
        assertNotNull(submitted.getReceiptId(), "submission does not depend on the runner");

        // Each failed try waits longer. Time is moved on so the test need not wait eleven minutes.
        var job = await(() -> jobs.findByAttemptId(a.getId()).get(0), j -> j.getTries() >= 1, "the first failed try");
        assertEquals("QUEUED", job.getStatus());
        assertEquals(Kinds.GRADING, attempts.findById(a.getId()).orElseThrow().getStatus(), "still waiting, not failed");
        await(() -> { clock.advance(Duration.ofMinutes(5)); return jobs.findByAttemptId(a.getId()).get(0); },
                j -> "FAILED".equals(j.getStatus()), "the job giving up");

        Attempt waiting = attempts.findById(a.getId()).orElseThrow();
        assertEquals(Kinds.AWAITING_REVIEW, waiting.getStatus(), "a person is asked; nothing is marked wrong");
        AttemptAnswer row = answers.findByAttemptIdAndQuestionId(a.getId(), q.getId()).orElseThrow();
        assertEquals(Scoring.NEEDS_REVIEW, row.getGrading());
        assertNull(waiting.getPassed());

        // The runner comes back, and the instructor sends the answer round again.
        Mockito.reset(runner);
        assertEquals(1, worker.requeue(a.getId()));
        assertEquals(8.0, graded(a.getId()).getScore());
        assertEquals(Kinds.GRADED, attempts.findById(a.getId()).orElseThrow().getStatus());
    }

    // ------------------------------------------------------------------ the 30-day practice pack

    @Autowired com.devanshedutech.portal.service.ThirtyDayPack thirtyDay;
    @Autowired com.devanshedutech.portal.repo.AssessmentRepository testRepo;

    @Test
    @DisplayName("30-day pack: every lab question passes its own check, students share one lab database per test, answers are marked")
    void thirtyDayPack() {
        org.junit.jupiter.api.Assumptions.assumeTrue(thirtyDay.available(), "the course data files are not in this build");
        List<String> made = thirtyDay.add(course.getId(), staffId);
        assertEquals(List.of("Check: data basics", "SQL lab 1: customers, orders and employees", "SQL lab 2: clean messy orders, read an A/B test",
                "Project: predict house rent", "Project: who will leave? (telecom churn)"), made, "nothing left out, nothing left as a draft");
        assertEquals("SHOWN", thirtyDay.state(course.getId()));
        assertThrows(org.springframework.web.server.ResponseStatusException.class, () -> thirtyDay.add(course.getId(), staffId));

        Map<String, Assessment> byTitle = testRepo.findByCourseId(course.getId()).stream().collect(java.util.stream.Collectors.toMap(Assessment::getTitle, t -> t));
        User asha = student("Asha"), bala = student("Bala");

        for (String title : List.of("SQL lab 1: customers, orders and employees", "SQL lab 2: clean messy orders, read an A/B test")) {
            Assessment lab = byTitle.get(title);
            Attempt a = attemptService.start(asha, lab.getId(), false).attempt();
            Attempt b = attemptService.start(bala, lab.getId(), false).attempt();
            var qs = attemptService.frozenOf(a).allQuestions();
            Map<String, Paper.Key> keys = attemptService.keysOf(a);
            assertTrue(qs.size() >= 8, title + " has all its questions");
            String paper = Json.write(views.paper(a));
            assertFalse(paper.contains("Zoya Khan") || paper.contains("visitor_id % 11"), "the second data set leaked");
            assertFalse(paper.contains("having count(*) > 1"), "a reference query leaked");

            // Two questions on the same data use the same lab database for one student.
            Map<String, Object> first = labs.runSql(asha, a.getId(), a.getLeaseId(), qs.get(0).id(), "select current_database()", false);
            Map<String, Object> second = labs.runSql(asha, a.getId(), a.getLeaseId(), qs.get(1).id(), "select current_database()", false);
            Map<String, Object> other = labs.runSql(bala, b.getId(), b.getLeaseId(), qs.get(0).id(), "select current_database()", false);
            assertEquals(first.get("rows"), second.get("rows"), "one database per student for the whole lab");
            assertNotEquals(first.get("rows"), other.get("rows"), "never shared between students");
            assertEquals(false, labs.runSql(asha, a.getId(), a.getLeaseId(), qs.get(0).id(), "delete from " + (title.contains("lab 1") ? "orders" : "ab_test"), false).get("ok"), "read-only");

            // Asha answers every question correctly; Bala answers the first one only, and wrongly.
            List<AttemptService.SaveItem> right = new java.util.ArrayList<>();
            double total = 0;
            for (var q : qs) {
                right.add(sql(questions.findById(q.id()).orElseThrow(), 1, keys.get(q.id()).sql().reference()));
                total += q.marks();
            }
            attemptService.save(asha, a.getId(), a.getLeaseId(), right);
            attemptService.save(bala, b.getId(), b.getLeaseId(), List.of(sql(questions.findById(qs.get(0).id()).orElseThrow(), 1, "select 1 as customer_name, 2 as age")));
            attemptService.submit(asha, a.getId(), a.getLeaseId());
            attemptService.submit(bala, b.getId(), b.getLeaseId());
            assertEquals(total, graded(a.getId()).getScore(), title + ": every reference answer earns its marks");
            assertEquals(0.0, graded(b.getId()).getScore(), title + ": a made-up answer earns nothing");
        }

        // The projects: the starter notebook is a valid submission that earns some, not all, of the marks.
        for (String title : List.of("Project: predict house rent", "Project: who will leave? (telecom churn)")) {
            Attempt a = attemptService.start(asha, byTitle.get(title).getId(), false).attempt();
            var q = attemptService.frozenOf(a).allQuestions().get(0);
            attemptService.save(asha, a.getId(), a.getLeaseId(), List.of(new AttemptService.SaveItem(q.id(), 1,
                    new Paper.Response(null, null, null, null, null, q.body().ds().starterCells()), false, true)));
            attemptService.submit(asha, a.getId(), a.getLeaseId());
            Attempt done = graded(a.getId());
            System.out.println("30-DAY STARTER SCORE " + title + " -> " + done.getScore() + " of " + done.getMaxScore()
                    + " " + answers.findByAttemptId(a.getId()).get(0).getAutoFeedback());
            assertTrue(done.getScore() > 0 && done.getScore() < done.getMaxScore(), title + ": the starter earns part marks, leaving room to improve (" + done.getScore() + ")");
        }
    }

    // ------------------------------------------------------------------ one step from a dataset to a project

    @Autowired com.devanshedutech.portal.service.ProjectMaker projectMaker;
    @Autowired com.devanshedutech.portal.service.Datasets datasetService;

    /** 200 made-up students: marks and a branch decide, with a little noise, who is placed. */
    static String placementCsv(boolean answerIsNoise) {
        java.util.Random r = new java.util.Random(7);
        StringBuilder csv = new StringBuilder("roll,branch,marks,projects,placed\n");
        for (int i = 1; i <= 200; i++) {
            String branch = List.of("Computer", "IT", "Civil").get(r.nextInt(3));
            int marks = 40 + r.nextInt(55), projects = r.nextInt(5);
            double z = (marks - 65) / 8.0 + (projects - 2) * 0.8 + (branch.equals("Civil") ? -1 : 0.5) + r.nextGaussian() * 0.7;
            boolean placed = answerIsNoise ? r.nextBoolean() : z > 0;
            csv.append('R').append(i).append(',').append(branch).append(',').append(i % 23 == 0 ? "" : String.valueOf(marks)).append(',')
                    .append(projects).append(',').append(placed ? "Yes" : "No").append('\n');
        }
        return csv.toString();
    }

    @Test
    @DisplayName("a dataset becomes a published project in one step: no marks for a guess, full marks for a standard model")
    void datasetToProject() {
        var d = datasetService.create(new com.devanshedutech.portal.service.Datasets.Input(course.getId(), "Placement", "Who is placed?",
                "classification", "placed", "roll", List.of(), placementCsv(false), 0.25, 42), staffId);
        assertTrue(projectMaker.uses(course.getId()).isEmpty(), "not with students yet");

        var made = projectMaker.make(d.getId(), new com.devanshedutech.portal.service.ProjectMaker.Input(null, null, null, null), staffId);
        System.out.println("DATASET PROJECT " + made);
        assertEquals("Project: Placement", made.title());
        assertEquals("accuracy", made.metric());
        assertTrue(made.guessScore() >= 0.4 && made.guessScore() <= 0.7, "the guess is about the share of the bigger group: " + made.guessScore());
        assertTrue(made.modelScore() >= made.guessScore() + 0.15, "a standard model is clearly better than the guess: " + made.modelScore());

        Assessment t = testRepo.findById(made.testId()).orElseThrow();
        assertEquals("PUBLISHED", t.getStatus());
        assertEquals("DATA_SCIENCE_PROJECT", t.getKind());
        var use = projectMaker.uses(course.getId()).get(d.getId());
        assertEquals(1, use.size());
        assertEquals(made.testId(), use.get(0).testId());
        var again = assertThrows(org.springframework.web.server.ResponseStatusException.class,
                () -> projectMaker.make(d.getId(), new com.devanshedutech.portal.service.ProjectMaker.Input(null, null, null, null), staffId));
        assertEquals(409, again.getStatusCode().value(), "the same name twice is refused");

        // A student who only runs the starter gets nothing; one who builds the standard model gets everything.
        User asha = student("Asha"), bala = student("Bala");
        Attempt a = attemptService.start(asha, t.getId(), false).attempt();
        var q = attemptService.frozenOf(a).allQuestions().get(0);
        assertFalse(Json.write(views.paper(a)).contains("zeroAt"), "the marking scores are not sent to the student");
        attemptService.save(asha, a.getId(), a.getLeaseId(), List.of(new AttemptService.SaveItem(q.id(), 1,
                new Paper.Response(null, null, null, null, null, q.body().ds().starterCells()), false, true)));
        attemptService.submit(asha, a.getId(), a.getLeaseId());
        assertEquals(0.0, graded(a.getId()).getScore(), "the starter only guesses");

        Attempt b = attemptService.start(bala, t.getId(), false).attempt();
        attemptService.save(bala, b.getId(), b.getLeaseId(), List.of(new AttemptService.SaveItem(q.id(), 1,
                new Paper.Response(null, null, null, null, null, List.of(
                        "from sklearn.linear_model import LogisticRegression\nX = pd.get_dummies(df[['branch', 'marks', 'projects']]).fillna(df['marks'].median())\n"
                                + "T = pd.get_dummies(test[['branch', 'marks', 'projects']]).fillna(df['marks'].median())\n"
                                + "m = LogisticRegression(max_iter=1000).fit(X, df['placed'])\n"
                                + "predictions = pd.DataFrame({'roll': test['roll'], 'placed': m.predict(T)})")), false, true)));
        attemptService.submit(bala, b.getId(), b.getLeaseId());
        Attempt done = graded(b.getId());
        assertTrue(done.getScore() >= done.getMaxScore() * 0.85, "a proper model earns nearly all the marks: " + done.getScore() + " of " + done.getMaxScore());
    }

    @Test
    @DisplayName("a dataset whose answer cannot be predicted is refused, and nothing is left behind")
    void datasetThatCannotBeLearned() {
        var d = datasetService.create(new com.devanshedutech.portal.service.Datasets.Input(course.getId(), "Noise", null,
                "classification", "placed", "roll", List.of(), placementCsv(true), 0.25, 42), staffId);
        var refused = assertThrows(org.springframework.web.server.ResponseStatusException.class,
                () -> projectMaker.make(d.getId(), new com.devanshedutech.portal.service.ProjectMaker.Input(null, null, null, null), staffId));
        assertEquals(409, refused.getStatusCode().value());
        assertTrue(refused.getReason().contains("no better than guessing"), refused.getReason());
        assertTrue(testRepo.findByCourseId(course.getId()).isEmpty(), "no test was made");
        assertTrue(questions.findByCourseIdOrderByUpdatedAtDesc(course.getId()).isEmpty(), "no question was made");
    }

    // ------------------------------------------------------------------ the one-screen test maker, with the runner

    @Autowired com.devanshedutech.portal.service.QuickTest quick;

    @Test
    @DisplayName("quick test: the teacher's program gives the expected answers, the query is tried, and both questions are checked before students see them")
    void quickTestWithLabs() {
        String program = "n = int(input())\nprint(n * n)\n";
        var tried = quick.tryCode("python", program, List.of("3", "12", "x"));
        assertEquals("9", tried.get(0).output());
        assertEquals("144", tried.get(1).output());
        assertFalse(tried.get(2).ok(), "an input the program cannot read is reported, not passed off as an answer");
        assertNotNull(tried.get(2).problem());

        var college = quick.tableSets().get(0);
        assertTrue(college.tables().stream().anyMatch(t -> "students".equals(t.name())), "the tables are described for the teacher");
        var rows = quick.trySql(college.fixtures(), "select city, count(*) as students from students where city is not null group by city order by city");
        assertTrue(rows.ok());
        assertEquals(List.of("city", "students"), rows.columns());
        assertEquals(List.of("Hingoli", "2"), rows.rows().get(0));
        var wrong = quick.trySql(college.fixtures(), "select * from nowhere");
        assertFalse(wrong.ok());
        assertTrue(wrong.problem().contains("nowhere"), wrong.problem());

        var own = quick.fromCsv(List.of(new com.devanshedutech.portal.service.QuickTest.CsvTable("Fruit Prices.csv",
                "Fruit Name,price per kg,In Season,first seen\nMango,120.5,yes,2026-04-01\nApple,180,no,2026-01-15\nBanana,40,yes,\n")));
        var fruit = own.tables().get(0);
        assertEquals("fruit_prices", fruit.name());
        assertEquals(List.of("fruit_name", "price_per_kg", "in_season", "first_seen"), fruit.columns().stream().map(Paper.Column::name).toList());
        assertEquals(List.of("120.5"), quick.trySql(own.fixtures(), "select price_per_kg from fruit_prices where fruit_name = 'Mango'").rows().get(0));
        assertEquals(List.of("1"), quick.trySql(own.fixtures(), "select count(*) from fruit_prices where first_seen is null").rows().get(0));

        java.util.function.Function<String, com.devanshedutech.portal.service.QuickTest.Item> coding = expected -> new com.devanshedutech.portal.service.QuickTest.Item(null,
                new com.devanshedutech.portal.service.QuickTest.NewQuestion("CODING", "Square a number",
                        new Paper.Body("Read a number and print its square.", null, null, null, null, null,
                                new Paper.CodeSpec(List.of("python"), Map.of(), List.of(), "", 2000, 256), null, null),
                        new Paper.Key(null, null, null, null, null, null, null, null,
                                new Paper.CodeKey(List.of(new Paper.TestCase("1", "3", "9", 1.0, true, ""), new Paper.TestCase("2", "12", expected, 1.0, false, "")),
                                        "EXACT", 0.0, Map.of("python", program), 20), null, null)), 10.0);
        var sqlItem = new com.devanshedutech.portal.service.QuickTest.Item(null,
                new com.devanshedutech.portal.service.QuickTest.NewQuestion("SQL", null,
                        new Paper.Body("Show each city and how many students live there, in a column called students.", null, null, null, null, null,
                                null, new Paper.SqlSpec("read", null), null),
                        new Paper.Key(null, null, null, null, null, null, null, null, null,
                                new Paper.SqlKey(college.fixtures(), "select city, count(*) as students from students group by city", false, false, 2, ""), null)), 5.0);

        // A wrong expected answer is caught here, and nothing is saved.
        var refused = assertThrows(org.springframework.web.server.ResponseStatusException.class, () -> quick.make(
                new com.devanshedutech.portal.service.QuickTest.Input(course.getId(), null, null, "Lab quiz", "PRACTICE", 30, null, null, true,
                        List.of(sqlItem, coding.apply("145"))), staffId));
        assertTrue(refused.getReason().startsWith("Question 2: "), refused.getReason());
        assertTrue(questions.findByCourseIdOrderByUpdatedAtDesc(course.getId()).isEmpty());

        var made = quick.make(new com.devanshedutech.portal.service.QuickTest.Input(course.getId(), null, null, "Lab quiz", "PRACTICE", 30, null, null, true,
                List.of(sqlItem, coding.apply("144"))), staffId);
        assertEquals("PUBLISHED", made.status());
        assertEquals(15.0, made.marks());

        // A student answers both and gets everything; the examples shown are the sample tests.
        User asha = student("Asha");
        Attempt a = attemptService.start(asha, made.testId(), false).attempt();
        var qs = attemptService.frozenOf(a).allQuestions();
        var codeQ = qs.stream().filter(q -> "CODING".equals(q.type())).findFirst().orElseThrow();
        var sqlQ = qs.stream().filter(q -> "SQL".equals(q.type())).findFirst().orElseThrow();
        assertEquals(1, codeQ.body().code().samples().size());
        assertEquals("9", codeQ.body().code().samples().get(0).output());
        attemptService.save(asha, a.getId(), a.getLeaseId(), List.of(
                code(questions.findById(codeQ.id()).orElseThrow(), 1, "n = int(input())\nprint(n ** 2)\n"),
                sql(questions.findById(sqlQ.id()).orElseThrow(), 1, "select city, count(roll_no) as students from students group by city")));
        attemptService.submit(asha, a.getId(), a.getLeaseId());
        assertEquals(15.0, graded(a.getId()).getScore());
    }

    // ------------------------------------------------------------------ prompts inside input(), and marking again

    @Autowired JobWorker jobWorker;

    @Test
    @DisplayName("a beginner's program with words inside input() earns its marks, and a test's programs can be marked again")
    void promptsAreNotPartOfTheAnswer() {
        var item = new com.devanshedutech.portal.service.QuickTest.Item(null,
                new com.devanshedutech.portal.service.QuickTest.NewQuestion("CODING", "Total of the marks",
                        new Paper.Body("Read N, then N marks on one line, and print their total.", null, null, null, null, null,
                                new Paper.CodeSpec(List.of("python"), Map.of(), List.of(), "", 2000, 256), null, null),
                        new Paper.Key(null, null, null, null, null, null, null, null,
                                new Paper.CodeKey(List.of(new Paper.TestCase("1", "3\n10 20 30", "60", 1.0, true, ""), new Paper.TestCase("2", "2\n5 6", "11", 1.0, false, "")),
                                        "TOKENS", 0.0, Map.of("python", "n = int(input())\nprint(sum(int(x) for x in input().split()))\n"), 20), null, null)), 10.0);
        var made = quick.make(new com.devanshedutech.portal.service.QuickTest.Input(course.getId(), null, null, "Prompts", "PRACTICE", 30, null, null, true, List.of(item)), staffId);

        User asha = student("Asha");
        Attempt a = attemptService.start(asha, made.testId(), false).attempt();
        var q = attemptService.frozenOf(a).allQuestions().get(0);
        String withPrompts = "n = int(input(\"Enter number of students: \"))\nmarks = [int(x) for x in input(\"Enter your marks: \").split()]\nprint(sum(marks))\n";
        attemptService.save(asha, a.getId(), a.getLeaseId(), List.of(code(questions.findById(q.id()).orElseThrow(), 1, withPrompts)));
        attemptService.submit(asha, a.getId(), a.getLeaseId());
        assertEquals(10.0, graded(a.getId()).getScore(), "the words inside input() are not printed, so they cannot spoil the answer");

        // Marking again gives the same marks, and leaves nothing waiting.
        assertEquals(1, jobWorker.remark(a.getId()));
        assertEquals(10.0, graded(a.getId()).getScore());
        assertEquals(0, jobWorker.remark(UUID.randomUUID().toString()), "an attempt that does not exist is simply skipped");
    }

    // ------------------------------------------------------------------ the practice area, against the real runner

    @Autowired com.devanshedutech.portal.service.PracticeService practice;
    @Autowired com.devanshedutech.portal.service.PracticeCatalog practiceCatalog;

    @Test
    @DisplayName("practice: every coding problem accepts its own reference; stages open as problems are solved; points add up")
    void practiceCoding() {
        User asha = student("Asha");
        var python = practiceCatalog.track("python");
        int expectedPoints = 0;
        for (var p : practiceCatalog.problems(python)) {
            Map<String, Object> r = practice.submit(asha, "python", p.key(), p.reference());
            assertEquals("ACCEPTED", r.get("verdict"), p.key() + " rejected its own reference: " + r.get("feedback"));
            assertEquals(true, r.get("firstSolve"));
            expectedPoints += p.points();
        }
        Map<String, Object> home = practice.home(asha);
        assertEquals(expectedPoints, home.get("points"));
        assertEquals(32, home.get("solved"));

        // A second student: a wrong answer earns nothing, a half-right one earns part, and the best result stays.
        User bala = student("Bala");
        Map<String, Object> wrong = practice.submit(bala, "python", "add-two", "print(0)\n");
        assertTrue(List.of("WRONG", "PARTIAL").contains(wrong.get("verdict")));
        Map<String, Object> partial = practice.submit(bala, "python", "even-odd", "print('Even')\n");
        assertEquals("PARTIAL", partial.get("verdict"));
        int part = (int) partial.get("earned");
        assertTrue(part > 0 && part < 10, "part marks for the tests it passed: " + part);
        assertEquals(part, practice.submit(bala, "python", "even-odd", "print('Odd' if int(input()) % 2 == 0 else 'Never')\n").get("earned"),
                "a later, worse submission takes nothing away");
        // Python is not compiled, so a typing mistake shows up when it runs: every test fails, with the error shown on the examples.
        Map<String, Object> typo = practice.submit(bala, "python", "even-odd", "print('Even'\n");
        assertEquals("WRONG", typo.get("verdict"));
        assertTrue(Json.write(typo.get("feedback")).contains("SyntaxError"));
        // A compiled language reports the compiler's message instead.
        Map<String, Object> broken = practice.submit(bala, "c", "add-two", "#include <stdio.h>\nint main(void){ printf(\"hi\") return 0; }\n");
        assertEquals("COMPILE_ERROR", broken.get("verdict"));
        assertTrue(Json.write(broken.get("feedback")).contains("error"));
        // Hidden tests say only whether they passed.
        String feedback = Json.write(partial.get("feedback"));
        assertFalse(feedback.contains("999999999"), "a hidden input was shown");

        // Run with their own input, and against the examples.
        assertEquals("7\n", practice.run(bala, "python", "add-two", "a, b = map(int, input().split())\nprint(a + b)\n", "3 4\n", false).get("stdout"));
        assertEquals(2, practice.run(bala, "python", "add-two", "a, b = map(int, input().split())\nprint(a + b)\n", null, true).get("passed"));

        // The same problems in the other languages, with a solution in each.
        Map<String, String> addTwo = Map.of(
                "c", "#include <stdio.h>\nint main(void){long a,b; if(scanf(\"%ld %ld\",&a,&b)!=2) return 1; printf(\"%ld\\n\", a+b); return 0;}\n",
                "cpp", "#include <iostream>\nint main(){long long a,b; std::cin>>a>>b; std::cout<<a+b<<\"\\n\";}\n",
                "java", "import java.util.*;\npublic class Main { public static void main(String[] x){ Scanner in=new Scanner(System.in); long a=in.nextLong(), b=in.nextLong(); System.out.println(a+b); } }\n",
                "javascript", "const [a,b]=require('fs').readFileSync(0,'utf8').trim().split(/\\s+/).map(Number); console.log(a+b);\n");
        Map<String, String> vowels = Map.of(
                "c", "#include <stdio.h>\n#include <ctype.h>\nint main(void){int c,n=0; while((c=getchar())!=EOF){c=tolower(c); if(c=='a'||c=='e'||c=='i'||c=='o'||c=='u') n++;} printf(\"%d\\n\",n); return 0;}\n",
                "cpp", "#include <iostream>\n#include <string>\nint main(){std::string s; std::getline(std::cin,s); int n=0; for(char ch: s){char c=tolower(ch); if(c=='a'||c=='e'||c=='i'||c=='o'||c=='u') n++;} std::cout<<n<<\"\\n\";}\n",
                "java", "import java.util.*;\npublic class Main { public static void main(String[] x){ String s=new Scanner(System.in).nextLine().toLowerCase(); int n=0; for(char c: s.toCharArray()) if(\"aeiou\".indexOf(c)>=0) n++; System.out.println(n); } }\n",
                "javascript", "const s=require('fs').readFileSync(0,'utf8').split('\\n')[0].toLowerCase(); console.log([...s].filter(c=>'aeiou'.includes(c)).length);\n");
        for (String lang : List.of("c", "cpp", "java", "javascript")) {
            User u = student("Lang " + lang);
            assertEquals("ACCEPTED", practice.submit(u, lang, "add-two", addTwo.get(lang)).get("verdict"), lang + " add-two");
            // count-vowels is in stage 3, which is locked for a newcomer.
            assertEquals("LOCKED", assertThrows(PortalProblem.class, () -> practice.submit(u, lang, "count-vowels", vowels.get(lang))).code());
        }
        // Open stage 3 for one student per language the honest way is slow; check the language itself on a stage-1 text problem instead.
        Map<String, String> hello = Map.of(
                "c", "#include <stdio.h>\n#include <string.h>\nint main(void){char s[100]; if(!fgets(s,100,stdin)) return 1; s[strcspn(s,\"\\n\")]=0; printf(\"Hello, %s!\\n\",s); return 0;}\n",
                "cpp", "#include <iostream>\n#include <string>\nint main(){std::string s; std::getline(std::cin,s); std::cout<<\"Hello, \"<<s<<\"!\\n\";}\n",
                "java", "import java.util.*;\npublic class Main { public static void main(String[] x){ String s=new Scanner(System.in).nextLine(); System.out.println(\"Hello, \"+s+\"!\"); } }\n",
                "javascript", "const s=require('fs').readFileSync(0,'utf8').split('\\n')[0]; console.log('Hello, '+s+'!');\n");
        for (String lang : List.of("c", "cpp", "java", "javascript")) {
            assertEquals("ACCEPTED", practice.submit(student("Hello " + lang), lang, "hello-name", hello.get(lang)).get("verdict"), lang + " hello-name");
        }
    }

    @Test
    @DisplayName("practice: every SQL problem accepts its own reference on the visible and the altered data; a lucky answer is refused")
    void practiceSql() {
        var sql = practiceCatalog.track("sql");
        org.junit.jupiter.api.Assumptions.assumeTrue(sql != null, "the course data files are not in this build");
        User asha = student("Asha");
        for (var p : practiceCatalog.problems(sql)) {
            Map<String, Object> r = practice.submit(asha, "sql", p.key(), p.reference());
            assertEquals("ACCEPTED", r.get("verdict"), p.key() + " rejected its own reference: " + r.get("feedback"));
        }
        assertEquals(32, practice.home(asha).get("solved"));

        User bala = student("Bala");
        Map<String, Object> page = practice.problem(bala, "sql", "sql-parbhani");
        assertTrue(Json.write(page).contains("\"customers\""), "the tables are shown");
        assertFalse(Json.write(page).contains("Zoya Khan"), "the second data set leaked");
        Map<String, Object> run = practice.runSql(bala, "sql", "sql-parbhani", "select count(*) from customers", false);
        assertEquals(true, run.get("ok"));
        assertEquals(false, practice.runSql(bala, "sql", "sql-parbhani", "delete from customers", false).get("ok"), "read-only");
        // Right on the data he can see, wrong on the other data: a hard-coded list of the visible answer.
        assertEquals("WRONG", practice.submit(bala, "sql", "sql-cities",
                "select unnest(array['Delhi','Mumbai','Nagpur','Pune','Bengaluru','Hyderabad','Nanded','Parbhani']) as city").get("verdict"));
        assertEquals("ACCEPTED", practice.submit(bala, "sql", "sql-cities", "select city from customers group by city").get("verdict"), "a different correct query is accepted");
    }
}
