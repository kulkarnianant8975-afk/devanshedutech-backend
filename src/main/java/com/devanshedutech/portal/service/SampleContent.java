package com.devanshedutech.portal.service;

import com.devanshedutech.portal.model.Assessment;
import com.devanshedutech.portal.model.Paper;
import com.devanshedutech.portal.model.Question;
import com.devanshedutech.portal.model.TestSeries;
import com.devanshedutech.portal.repo.QuestionRepository;
import com.devanshedutech.portal.repo.TestSeriesRepository;
import com.devanshedutech.portal.runner.Runner;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * A small, clearly labelled set of sample tests that staff can add to a course with one press,
 * to see the portal working before writing their own questions, and hide again afterwards.
 *
 * <p>It goes through the same builder as anything an instructor makes, so nothing here is
 * special-cased: the sample tests are ordinary tests in a series called "Sample tests". They are
 * practice or optional, so they never count against anybody's rank.</p>
 */
@Slf4j
@Service
public class SampleContent {

    public static final String SERIES_TITLE = "Sample tests (to try the portal)";
    static final String TAG = "sample";

    private final TestBuilder builder;
    private final TestSeriesRepository seriesRepo;
    private final QuestionRepository questions;
    private final Runner runner;
    private final PortalAccess access;

    public SampleContent(TestBuilder builder, TestSeriesRepository seriesRepo, QuestionRepository questions, Runner runner, PortalAccess access) {
        this.builder = builder;
        this.seriesRepo = seriesRepo;
        this.questions = questions;
        this.runner = runner;
        this.access = access;
    }

    private TestSeries find(String courseId) {
        return seriesRepo.findByCourseIdOrderByCreatedAtAsc(courseId).stream()
                .filter(s -> SERIES_TITLE.equals(s.getTitle())).findFirst().orElse(null);
    }

    /** NONE, SHOWN or HIDDEN. */
    public String state(String courseId) {
        TestSeries s = find(courseId);
        return s == null ? "NONE" : "ARCHIVED".equals(s.getStatus()) ? "HIDDEN" : "SHOWN";
    }

    private Question theory(String courseId, String type, String title, String topic, Paper.Body body, Paper.Key key, double marks, String by) {
        return builder.saveQuestion(null, new TestBuilder.QuestionInput(courseId, type, title, "Sample", topic, TAG, "EASY", "ACTIVE", body, key, marks), by);
    }

    private static Paper.Config config(String syllabus, List<Paper.Section> sections) {
        return new Paper.Config(syllabus, "Anything you like: this is only a sample.", null, 40.0, "FIRST", false, false, 3, false, true, true, sections);
    }

    /**
     * Writes the sample series into one course. Not transactional as a whole on purpose: each
     * question and test is saved by the builder on its own, and a lab question is checked in the
     * runner in between, which must not hold a database transaction open.
     */
    public List<String> add(String courseId, String by) {
        TestSeries existing = find(courseId);
        if (existing != null) {
            if ("ARCHIVED".equals(existing.getStatus())) {
                show(courseId, by);
                return List.of("The sample tests were already there and are shown again.");
            }
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This course already has the sample tests.");
        }
        Instant now = access.clock().instant();
        List<String> made = new ArrayList<>();

        Question q1 = theory(courseId, "SINGLE_CHOICE", "Sample: input device", "Computer basics",
                new Paper.Body("Which of these is an input device?", List.of(new Paper.Option("a", "Monitor"), new Paper.Option("b", "Keyboard"),
                        new Paper.Option("c", "Printer"), new Paper.Option("d", "Speaker")), null, null, null, null),
                new Paper.Key(List.of("b"), null, null, null, null, "A keyboard sends what you type into the computer. The other three show or play what comes out.",
                        "Input goes into the computer. Which one do you use to put something in?", null), 2.0, by);
        Question q2 = theory(courseId, "MULTIPLE_CHOICE", "Sample: operating systems", "Computer basics",
                new Paper.Body("Which of these are operating systems?", List.of(new Paper.Option("a", "Windows"), new Paper.Option("b", "Linux"),
                        new Paper.Option("c", "Google Chrome"), new Paper.Option("d", "Android")), null, null, null, null),
                new Paper.Key(List.of("a", "b", "d"), null, null, null, null, "Chrome is a browser, a program that runs on an operating system.",
                        "One of the four is a program you open to visit websites.", null), 3.0, by);
        Question q3 = theory(courseId, "NUMERIC", "Sample: bits in a byte", "Numbers",
                new Paper.Body("How many bits are there in one byte?", null, null, null, "bits", null),
                new Paper.Key(null, 8.0, 0.0, null, null, "One byte is eight bits.", null, null), 2.0, by);
        Question q4 = theory(courseId, "SHORT_ANSWER", "Sample: CPU", "Computer basics",
                new Paper.Body("What does CPU stand for?", null, null, null, null, null),
                new Paper.Key(null, null, null, List.of("central processing unit", "central processor unit"), false,
                        "CPU: central processing unit, the part that carries out instructions.", "Three words. The first is \"central\".", null), 2.0, by);
        Question q5 = theory(courseId, "MANUAL", "Sample: your goal", "About you",
                new Paper.Body("In two or three sentences, say what you want to be able to do by the end of this course.", null, null, null, null, null),
                new Paper.Key(null, null, null, null, null, null, null, "Any honest answer in full sentences earns full marks."), 5.0, by);

        TestSeries series = builder.saveSeries(null, new TestBuilder.SeriesInput(courseId, null, SERIES_TITLE,
                "Added with one press from the staff panel. Safe to hide once you have looked around.", "Sample", null, "EASY", "DRAFT"), by);

        Assessment practice = builder.saveTest(null, new TestBuilder.TestInput(series.getId(), "Sample practice: computer basics", "DAILY_PRACTICE", "PRACTICE",
                null, null, 600, 20, null, 1.0, false, true, config("Computer basics.", List.of(new Paper.Section("s1", "Warm-up", null, false, List.of(
                        new Paper.Item(q1.getId(), 2.0, 0.0, null), new Paper.Item(q2.getId(), 3.0, 0.0, "PROPORTIONAL"),
                        new Paper.Item(q3.getId(), 2.0, 0.0, null), new Paper.Item(q4.getId(), 2.0, 0.0, null)))))), by);
        builder.publish(practice.getId());
        made.add(practice.getTitle());

        Assessment quiz = builder.saveTest(null, new TestBuilder.TestInput(series.getId(), "Sample quiz: how a real test feels", "TOPIC_QUIZ", "STANDARD",
                now.minusSeconds(60), now.plusSeconds(14 * 86400L), 900, 1, null, 1.0, false, true,
                config("Computer basics, and one written answer that an instructor marks.", List.of(
                        new Paper.Section("s1", "Quick questions", null, true, List.of(
                                new Paper.Item(q1.getId(), 2.0, 0.0, null), new Paper.Item(q2.getId(), 3.0, 0.0, "PROPORTIONAL"),
                                new Paper.Item(q3.getId(), 2.0, 0.0, null), new Paper.Item(q4.getId(), 2.0, 0.0, null))),
                        new Paper.Section("s2", "Written", null, false, List.of(new Paper.Item(q5.getId(), 5.0, 0.0, null)))))), by);
        builder.publish(quiz.getId());
        made.add(quiz.getTitle());

        // The lab sample needs the code runner, exactly as any lab question does.
        Runner.Health health = runner.health();
        if (health.configured() && health.reachable()) {
            try {
                made.add(lab(courseId, series, health, by));
            } catch (RuntimeException e) {
                log.warn("The sample lab was not added to course {}: {}", courseId, e.getMessage());
            }
        }
        return made;
    }

    private String lab(String courseId, TestSeries series, Runner.Health health, String by) {
        Question sum = builder.saveQuestion(null, new TestBuilder.QuestionInput(courseId, "CODING", "Sample: sum to n", "Sample", "Loops", TAG, "MEDIUM", "ACTIVE",
                new Paper.Body("Read a whole number n and print 1 + 2 + … + n.", null, null, null, null, null,
                        new Paper.CodeSpec(List.of("python", "cpp", "java", "javascript", "c"),
                                Map.of("python", "n = int(input())\n# your code here\n",
                                        "cpp", "#include <iostream>\nint main() {\n    long long n;\n    std::cin >> n;\n    // your code here\n}\n",
                                        "java", "import java.util.*;\n\npublic class Main {\n    public static void main(String[] args) {\n        long n = new Scanner(System.in).nextLong();\n        // your code here\n    }\n}\n",
                                        "javascript", "const n = BigInt(require('fs').readFileSync(0, 'utf8').trim());\n// your code here\n",
                                        "c", "#include <stdio.h>\nint main(void) {\n    long long n;\n    scanf(\"%lld\", &n);\n    /* your code here */\n    return 0;\n}\n"),
                                List.of(new Paper.Sample("4", "10", "1 + 2 + 3 + 4 = 10")), "1 ≤ n ≤ 1,000,000,000", 1000, 128), null, null),
                new Paper.Key(null, null, null, null, null, "A loop is too slow for the largest n. Use n × (n + 1) ÷ 2.", null, null,
                        new Paper.CodeKey(List.of(
                                new Paper.TestCase("1", "4", "10", 1.0, true, null),
                                new Paper.TestCase("2", "1", "1", 1.0, true, null),
                                new Paper.TestCase("3", "100", "5050", 1.0, false, "Correctness"),
                                new Paper.TestCase("4", "1000000000", "500000000500000000", 2.0, false, "Speed")),
                                "EXACT", null, Map.of("python", "n = int(input())\nprint(n * (n + 1) // 2)\n"), 10), null, null), 10.0), by);
        List<Paper.Item> items = new ArrayList<>();
        if (builder.verify(sum.getId()).getVerifiedVersion() != null) items.add(new Paper.Item(sum.getId(), 10.0, 0.0, null));

        if (health.sql()) {
            String sample = """
                    create table customers (id int primary key, name text not null, city text);
                    create table orders (id int primary key, customer_id int references customers(id), amount numeric(10,2), note text);
                    insert into customers values (1,'Asha','Parbhani'),(2,'Bala','Nanded'),(3,'Chitra',null),(4,'Dev','Parbhani');
                    insert into orders values (1,1,100.00,'first'),(2,1,100.00,''),(3,2,250.50,null),(4,2,null,'unpriced'),(5,1,75.25,null);
                    """;
            String hidden = sample.replace("(4,'Dev','Parbhani')", "(4,'Dev','Parbhani'),(5,'Esha','Latur')")
                    .replace("(5,1,75.25,null)", "(5,1,75.25,null),(6,5,10.00,null),(7,5,10.00,null)");
            Question totals = builder.saveQuestion(null, new TestBuilder.QuestionInput(courseId, "SQL", "Sample: total per customer", "Sample", "Joins", TAG, "MEDIUM", "ACTIVE",
                    new Paper.Body("List every customer's name with the total amount of their orders, in a column called total. "
                            + "A customer with no orders, or only unpriced ones, shows 0.", null, null, null, null, null,
                            null, new Paper.SqlSpec("read", null), null),
                    new Paper.Key(null, null, null, null, null, "A LEFT JOIN keeps customers with no orders, and COALESCE turns their NULL total into 0.",
                            null, null, null,
                            new Paper.SqlKey(List.of(new Paper.Fixture("sample", "Sample data", sample), new Paper.Fixture("hidden", "Other data", hidden)),
                                    "select c.name, coalesce(sum(o.amount), 0) as total from customers c left join orders o on o.customer_id = c.id group by c.id, c.name",
                                    false, false, 2, null), null), 8.0), by);
            if (builder.verify(totals.getId()).getVerifiedVersion() != null) items.add(new Paper.Item(totals.getId(), 8.0, 0.0, null));
        }
        if (items.isEmpty()) throw new IllegalStateException("the runner could not check the sample lab questions");
        Assessment t = builder.saveTest(null, new TestBuilder.TestInput(series.getId(), "Sample lab: write and run code", "CODING_CHALLENGE", "PRACTICE",
                null, null, 2700, 20, null, 1.0, false, true, config("A short program and a database query.",
                List.of(new Paper.Section("s1", "Labs", null, false, items)))), by);
        builder.publish(t.getId());
        return t.getTitle();
    }

    /** Takes the sample tests out of students' sight. Nothing is deleted, so results already there stay readable by staff. */
    public void hide(String courseId, String by) {
        TestSeries s = find(courseId);
        if (s == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "This course has no sample tests.");
        setStatus(s, "ARCHIVED", by);
    }

    private void show(String courseId, String by) {
        setStatus(find(courseId), "PUBLISHED", by);
    }

    private void setStatus(TestSeries s, String status, String by) {
        builder.saveSeries(s.getId(), new TestBuilder.SeriesInput(s.getCourseId(), s.getBatchId(), s.getTitle(), s.getDescription(),
                s.getModule(), s.getTopic(), s.getDifficulty(), status), by);
    }
}
