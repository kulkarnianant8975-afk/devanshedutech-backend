package com.devanshedutech.portal.service;

import com.devanshedutech.model.Batch;
import com.devanshedutech.model.Course;
import com.devanshedutech.model.Lead;
import com.devanshedutech.model.Role;
import com.devanshedutech.model.User;
import com.devanshedutech.model.crm.Stage;
import com.devanshedutech.portal.model.Assessment;
import com.devanshedutech.portal.model.Attempt;
import com.devanshedutech.portal.model.Dataset;
import com.devanshedutech.portal.model.Exemption;
import com.devanshedutech.portal.model.Paper;
import com.devanshedutech.portal.model.Question;
import com.devanshedutech.portal.model.StaffScope;
import com.devanshedutech.portal.model.TestSeries;
import com.devanshedutech.portal.repo.ExemptionRepository;
import com.devanshedutech.portal.repo.StaffScopeRepository;
import com.devanshedutech.portal.runner.Runner;
import com.devanshedutech.repository.BatchRepository;
import com.devanshedutech.repository.CourseRepository;
import com.devanshedutech.repository.LeadRepository;
import com.devanshedutech.repository.UserRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.annotation.Order;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Synthetic students, questions and tests for a developer's machine.
 *
 * <p>Runs only when {@code PORTAL_DEMO_DATA=true} and the database is local. It builds the
 * worked example the ranking rules are checked against: two batches, tied scores, a missed
 * test, an exemption and an approved regrade. Every name starts with "Demo" and every sign-in
 * is printed to the log, so nothing here can be mistaken for a real student.</p>
 */
@Slf4j
@Component
@Order(50)
@ConditionalOnProperty(name = "app.portal.demo-data", havingValue = "true")
public class PortalDemoSeeder implements ApplicationRunner {

    static final String COURSE_ID = "demo-python-course";
    static final String STUDENT_PASSWORD = "student123";
    static final String STAFF_PASSWORD = "instructor123";

    private final CourseRepository courses;
    private final BatchRepository batches;
    private final LeadRepository leads;
    private final UserRepository users;
    private final StaffScopeRepository scopes;
    private final ExemptionRepository exemptions;
    private final StudentAccounts accounts;
    private final TestBuilder builder;
    private final TestOperations operations;
    private final AttemptService attemptService;
    private final PasswordEncoder passwordEncoder;
    @org.springframework.beans.factory.annotation.Autowired
    private com.devanshedutech.portal.repo.StudentProfileRepository profiles;
    @Value("${app.portal.demo-load-students:0}")
    private int loadStudents;
    @org.springframework.beans.factory.annotation.Autowired private Runner runner;
    private final String databaseUrl;
    private final boolean portalEnabled;

    public PortalDemoSeeder(CourseRepository courses, BatchRepository batches, LeadRepository leads, UserRepository users,
                            StaffScopeRepository scopes, ExemptionRepository exemptions, StudentAccounts accounts,
                            TestBuilder builder, TestOperations operations, AttemptService attemptService,
                            PasswordEncoder passwordEncoder,
                            @Value("${spring.datasource.url:}") String databaseUrl,
                            @Value("${app.portal.enabled:false}") boolean portalEnabled) {
        this.courses = courses;
        this.batches = batches;
        this.leads = leads;
        this.users = users;
        this.scopes = scopes;
        this.exemptions = exemptions;
        this.accounts = accounts;
        this.builder = builder;
        this.operations = operations;
        this.attemptService = attemptService;
        this.passwordEncoder = passwordEncoder;
        this.databaseUrl = databaseUrl;
        this.portalEnabled = portalEnabled;
    }

    /** Demo data belongs on a developer's machine. A hosted database is refused outright. */
    static boolean isLocal(String url) {
        return url != null && (url.contains("localhost") || url.contains("127.0.0.1") || url.startsWith("jdbc:h2:"));
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!portalEnabled) return;
        if (!isLocal(databaseUrl)) {
            log.error("PORTAL_DEMO_DATA is set but the database is not local. No demo data was written.");
            return;
        }
        if (courses.findById(COURSE_ID).isPresent()) {
            log.info("Portal demo data is already present.");
        } else {
            try {
                seed();
            } catch (RuntimeException e) {
                log.error("Could not write the portal demo data", e);
                return;
            }
        }
        try {
            seedLoadStudents();
        } catch (RuntimeException e) {
            log.error("Could not write the load-test students", e);
        }
    }

    /** Synthetic students 9100000001 onwards, for the load test. Only ever on a local database. */
    private void seedLoadStudents() {
        if (loadStudents <= 0) return;
        Course course = courses.findById(COURSE_ID).orElse(null);
        if (course == null) return;
        Batch batch = batches.findAll().stream().filter(b -> COURSE_ID.equals(b.getCourseId())).findFirst().orElse(null);
        String by = users.findByEmailIgnoreCase("instructor@demo.local").map(User::getId).orElse("demo");
        int made = 0;
        for (int i = 1; i <= Math.min(loadStudents, 1000); i++) {
            String mobile = String.valueOf(9100000000L + i);
            if (profiles.findFirstByPhone(mobile).isPresent()) continue;
            student(String.format("Load Student %03d", i), mobile, course, batch, by);
            made++;
        }
        if (made > 0) log.warn("Portal demo: {} load-test student(s) written, 9100000001 onwards, password {}", made, STUDENT_PASSWORD);
    }

    private void seed() {
        Course course = courses.save(Course.builder().id(COURSE_ID).name("Demo: Python Programming")
                .description("Synthetic course for trying the student portal.").duration("3 Months")
                .category("Programming").level("Beginner").slug("demo-python-programming").build());
        Batch morning = batch(course, "Demo Morning");
        Batch evening = batch(course, "Demo Evening");

        User instructor = staff("instructor@demo.local", "Demo Instructor", Role.INSTRUCTOR);
        scopes.save(StaffScope.builder().id(UUID.randomUUID().toString()).userId(instructor.getId()).courseId(course.getId()).build());
        staff("admin@demo.local", "Demo Admin", Role.ADMIN);
        String by = instructor.getId();

        User asha = student("Demo Asha", "9000000001", course, morning, by);
        User bala = student("Demo Bala", "9000000002", course, morning, by);
        User chitra = student("Demo Chitra", "9000000003", course, evening, by);
        User dev = student("Demo Dev", "9000000004", course, evening, by);
        User esha = student("Demo Esha", "9000000005", course, evening, by);

        // ---- the ranked series, already sat
        TestSeries weekly = builder.saveSeries(null, new TestBuilder.SeriesInput(course.getId(), null,
                "Weekly tests", "One short test a week. Counts towards your course rank.", "Core Python", null, "MEDIUM", "DRAFT"), by);
        Question a1 = choice(course, "List indexing", "Lists", "What does [10, 20, 30][-1] give?",
                new String[]{"10", "30", "An error"}, "b", "A negative index counts from the end.", by);
        Question a2 = choice(course, "Loop count", "Loops", "How many times does `for i in range(2, 8, 2)` run?",
                new String[]{"3", "4", "6"}, "a", "It visits 2, 4 and 6.", by);
        Question b1 = choice(course, "Dictionary lookup", "Dictionaries", "Which call returns None instead of raising for a missing key?",
                new String[]{"d.get(k)", "d[k]", "d.pop(k)"}, "a", "get() takes an optional default.", by);
        Question b2 = choice(course, "String method", "Strings", "Which gives 'Hello'?",
                new String[]{"'hello'.capitalize()", "'hello'.upper()", "'hello'.title()"}, "a",
                "capitalize() upper-cases the first letter only.", by);
        Instant now = Instant.now();
        Assessment t1 = published(weekly, "Week 1: lists and loops", "STANDARD", now.plusSeconds(600), null, 900, by, a1, a2);
        Assessment t2 = published(weekly, "Week 2: dictionaries and strings", "STANDARD", now.plusSeconds(600), null, 900, by, b1, b2);

        sit(asha, t1, a1, "b", a2, "a");
        sit(bala, t1, a1, "b", a2, "c");
        sit(chitra, t1, a1, "b", a2, "b");
        sit(dev, t1, a1, "b", a2, "a");
        // Esha misses week 1.
        sit(asha, t2, b1, "a", b2, "b");
        sit(bala, t2, b1, "a", b2, "a");
        sit(chitra, t2, b1, "a", b2, "c");
        sit(esha, t2, b1, "a", b2, "a");
        exemptions.save(Exemption.builder().id(UUID.randomUUID().toString()).testId(t2.getId()).userId(dev.getId())
                .reason("Medical appointment, letter on file").createdById(by).createdAt(now).build());
        operations.close(t1.getId());
        operations.release(t1.getId());
        operations.close(t2.getId());
        operations.release(t2.getId());
        // The approved regrade: 'hello'.title() also gives 'Hello', so option C is accepted.
        attemptService.regradeQuestion(t2.getId(), b2.getId(),
                new Paper.Key(List.of("c"), null, null, null, null,
                        "Both capitalize() and title() give 'Hello' for a single word; the key was corrected to C after review.", null, null),
                "Answer key corrected after a student's review request: option C is right.", by);

        // ---- an open mixed test
        TestSeries mixed = builder.saveSeries(null, new TestBuilder.SeriesInput(course.getId(), null,
                "Mixed assessments", "Every question type in one paper.", "Core Python", null, "MEDIUM", "DRAFT"), by);
        List<Question> paper = new ArrayList<>();
        paper.add(choice(course, "Mutable types", "Data types", "Which of these is mutable?",
                new String[]{"tuple", "list", "str"}, "b", "Lists can be changed in place.", by));
        paper.add(builder.saveQuestion(null, new TestBuilder.QuestionInput(course.getId(), "MULTIPLE_CHOICE", "Falsy values", "Core Python",
                "Data types", "truthiness", "MEDIUM", "ACTIVE",
                new Paper.Body("Select every value that is falsy in Python.", List.of(new Paper.Option("a", "0"),
                        new Paper.Option("b", "[]"), new Paper.Option("c", "'0'"), new Paper.Option("d", "None")), null, null, null, null),
                new Paper.Key(List.of("a", "b", "d"), null, null, null, null, "A non-empty string is truthy, even '0'.", null, null), 6.0), by));
        paper.add(builder.saveQuestion(null, new TestBuilder.QuestionInput(course.getId(), "NUMERIC", "Floor division", "Core Python",
                "Operators", null, "EASY", "ACTIVE",
                new Paper.Body("What is the value of 17 // 5 + 17 % 5?", null, null, null, null, null),
                new Paper.Key(null, 5.0, 0.0, null, null, "17 // 5 is 3 and 17 % 5 is 2.", null, null), 2.0), by));
        paper.add(builder.saveQuestion(null, new TestBuilder.QuestionInput(course.getId(), "OUTPUT_PREDICTION", "Slicing output", "Core Python",
                "Strings", null, "MEDIUM", "ACTIVE",
                new Paper.Body("What does this print?", null, "word = 'Parbhani'\nprint(word[:3])\nprint(len(word))", "python", null, null),
                new Paper.Key(null, null, null, List.of("Par\n8"), true, "Slicing stops before index 3; the word has 8 letters.",
                        "word[:3] is the first three letters. Then count every letter in the word.", null), 3.0), by));
        paper.add(builder.saveQuestion(null, new TestBuilder.QuestionInput(course.getId(), "SHORT_ANSWER", "Keyword", "Core Python",
                "Functions", null, "EASY", "ACTIVE",
                new Paper.Body("Which keyword sends a value back from a function?", null, null, null, null, null),
                new Paper.Key(null, null, null, List.of("return"), false, "return ends the function and gives the value to the caller.", null, null), 2.0), by));
        paper.add(builder.saveQuestion(null, new TestBuilder.QuestionInput(course.getId(), "DEBUGGING", "Fix the average", "Core Python",
                "Debugging", null, "HARD", "ACTIVE",
                new Paper.Body("This function should return the average of a list but crashes on an empty list. Explain the bug and write the fix.",
                        null, "def average(numbers):\n    return sum(numbers) / len(numbers)", "python", null, null),
                new Paper.Key(null, null, null, null, null, "Dividing by len([]) is a ZeroDivisionError. Return 0 (or None) when the list is empty.",
                        null, "2 marks for naming the error, 3 for a working guard."), 5.0), by));
        Paper.Config mixedConfig = new Paper.Config("Data types, operators, strings, functions and debugging.",
                "A pen and paper. No other websites or apps.", "Stay on this page until you submit.",
                40.0, "FIRST", false, false, 3, false, true, true,
                List.of(new Paper.Section("s1", "Quick questions", null, true, paper.subList(0, 5).stream()
                                .map(q -> new Paper.Item(q.getId(), q.getDefaultMarks(), 0.5, "MULTIPLE_CHOICE".equals(q.getType()) ? "PROPORTIONAL" : null)).toList()),
                        new Paper.Section("s2", "Written", null, false,
                                List.of(new Paper.Item(paper.get(5).getId(), 5.0, 0.0, null)))));
        builder.publish(builder.saveTest(null, new TestBuilder.TestInput(mixed.getId(), "Week 3: mixed quiz", "TOPIC_QUIZ", "STANDARD",
                now.minusSeconds(3600), now.plusSeconds(7 * 86400L), 1200, 1, null, 1.0, true, false, mixedConfig), by).getId());

        // ---- a strict mock that opens tomorrow
        Paper.Config strict = new Paper.Config("Everything from weeks 1 to 3.", "None.",
                "Fullscreen is required. Leaving the page is recorded and reviewed by your instructor.",
                50.0, "FIRST", true, true, 3, false, true, true,
                List.of(new Paper.Section("s1", "Section A", null, true, List.of(
                        new Paper.Item(a1.getId(), 4.0, 1.0, null), new Paper.Item(b1.getId(), 4.0, 1.0, null),
                        new Paper.Item(paper.get(2).getId(), 2.0, 0.5, null)))));
        builder.publish(builder.saveTest(null, new TestBuilder.TestInput(mixed.getId(), "Mock exam 1", "MOCK", "STRICT",
                now.plusSeconds(86400), now.plusSeconds(2 * 86400L), 1800, 1, now.plusSeconds(3 * 86400L), 2.0, true, false, strict), by).getId());

        // ---- a sectional test whose first section has its own two-minute clock
        Paper.Config sectional = new Paper.Config("Operators, functions, data types.", "A pen and paper.", "Stay on this page until you submit.",
                40.0, "FIRST", false, false, 3, false, true, true,
                List.of(new Paper.Section("s1", "Speed round", 120, true, List.of(
                                new Paper.Item(paper.get(2).getId(), 2.0, 0.0, null), new Paper.Item(paper.get(4).getId(), 2.0, 0.0, null))),
                        new Paper.Section("s2", "Main section", null, true, List.of(
                                new Paper.Item(paper.get(0).getId(), 4.0, 0.0, null), new Paper.Item(paper.get(1).getId(), 6.0, 0.0, "PROPORTIONAL")))));
        builder.publish(builder.saveTest(null, new TestBuilder.TestInput(mixed.getId(), "Sectional: speed round", "SECTIONAL", "STANDARD",
                now.minusSeconds(3600), now.plusSeconds(7 * 86400L), 900, 1, null, 1.0, false, false, sectional), by).getId());

        // ---- practice
        TestSeries practice = builder.saveSeries(null, new TestBuilder.SeriesInput(course.getId(), null,
                "Daily practice", "Short, unranked, with explanations.", "Core Python", null, "EASY", "DRAFT"), by);
        Paper.Config practiceConfig = new Paper.Config("Lists and strings.", "Anything you like.", null, 40.0, "FIRST",
                true, true, 3, false, true, true,
                List.of(new Paper.Section("s1", "Strings", null, false, List.of(
                        new Paper.Item(a1.getId(), 1.0, 0.0, null), new Paper.Item(b2.getId(), 1.0, 0.0, null),
                        new Paper.Item(paper.get(3).getId(), 1.0, 0.0, null)))));
        builder.publish(builder.saveTest(null, new TestBuilder.TestInput(practice.getId(), "Practice: lists and strings", "DAILY_PRACTICE", "PRACTICE",
                null, null, 600, 20, null, 1.0, false, true, practiceConfig), by).getId());

        seedLabs(course, by, now);

        log.warn("""

                ---------------------------------------------------------------
                 PORTAL DEMO DATA WRITTEN (development only)
                 Students  9000000001 .. 9000000005   password  {}
                 Staff     instructor@demo.local      password  {}
                           admin@demo.local           password  {}
                ---------------------------------------------------------------""",
                STUDENT_PASSWORD, STAFF_PASSWORD, STAFF_PASSWORD);
    }

    /**
     * The lab examples: a programming challenge with sample, hidden and timeout cases, and a
     * PostgreSQL exercise on customers and orders with nobody's-orders, duplicate amounts and
     * NULLs. Written only when a runner is there to check them, as any lab question must be.
     */
    private void seedLabs(Course course, String by, Instant now) {
        Runner.Health health = runner.health();
        if (!health.reachable()) {
            log.warn("Portal demo: no code runner, so the lab examples were not written. Start runner/ and reseed.");
            return;
        }
        Question sum = builder.saveQuestion(null, new TestBuilder.QuestionInput(course.getId(), "CODING", "Sum to n", "Core Python", "Loops",
                "speed", "MEDIUM", "ACTIVE",
                new Paper.Body("Read a whole number n and print 1 + 2 + … + n.", null, null, null, null, null,
                        new Paper.CodeSpec(List.of("python", "cpp", "java", "javascript", "c"),
                                java.util.Map.of("python", "n = int(input())\n# your code here\n",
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
                                "EXACT", null, java.util.Map.of("python", "n = int(input())\nprint(n * (n + 1) // 2)\n"), 10), null, null), 10.0), by);
        builder.verify(sum.getId());

        String sample = """
                create table customers (id int primary key, name text not null, city text);
                create table orders (id int primary key, customer_id int references customers(id), amount numeric(10,2), note text);
                insert into customers values (1,'Asha','Parbhani'),(2,'Bala','Nanded'),(3,'Chitra',null),(4,'Dev','Parbhani');
                insert into orders values (1,1,100.00,'first'),(2,1,100.00,''),(3,2,250.50,null),(4,2,null,'unpriced'),(5,1,75.25,null);
                """;
        String hidden = sample.replace("(4,'Dev','Parbhani')", "(4,'Dev','Parbhani'),(5,'Esha','Latur')")
                .replace("(5,1,75.25,null)", "(5,1,75.25,null),(6,5,10.00,null),(7,5,10.00,null)");
        Question totals = builder.saveQuestion(null, new TestBuilder.QuestionInput(course.getId(), "SQL", "Total per customer", "SQL", "Joins",
                "left join,aggregate", "MEDIUM", "ACTIVE",
                new Paper.Body("List every customer's name with the total amount of their orders, in a column called total. "
                        + "A customer with no orders, or only unpriced ones, shows 0.", null, null, null, null, null,
                        null, new Paper.SqlSpec("read", null), null),
                new Paper.Key(null, null, null, null, null, "A LEFT JOIN keeps customers with no orders, and COALESCE turns their NULL total into 0.",
                        null, null, null,
                        new Paper.SqlKey(List.of(new Paper.Fixture("sample", "Sample data", sample), new Paper.Fixture("hidden", "Other data", hidden)),
                                "select c.name, coalesce(sum(o.amount), 0) as total from customers c left join orders o on o.customer_id = c.id group by c.id, c.name",
                                false, false, 2, null), null), 8.0), by);
        builder.verify(totals.getId());

        seedDataScience(course, by, now, health);

        TestSeries labs = builder.saveSeries(null, new TestBuilder.SeriesInput(course.getId(), null,
                "Coding and SQL labs", "Write and run real code and queries.", "Labs", null, "MEDIUM", "DRAFT"), by);
        for (String[] spec : new String[][]{{"Lab practice: sum and totals", "PRACTICE"}, {"Lab test 1", "STANDARD"}}) {
            boolean practice = "PRACTICE".equals(spec[1]);
            Paper.Config config = new Paper.Config("Loops and joins.", "This page only.", null, 40.0, "FIRST", false, false, 3, false, true, true,
                    List.of(new Paper.Section("s1", "Labs", null, true, List.of(
                            new Paper.Item(sum.getId(), 10.0, 0.0, null), new Paper.Item(totals.getId(), 8.0, 0.0, null)))));
            Assessment t = builder.saveTest(null, new TestBuilder.TestInput(labs.getId(), spec[0], "CODING_CHALLENGE", spec[1],
                    null, practice ? null : now.plusSeconds(7 * 86400L), 2700, practice ? 20 : 1, null, 1.0, !practice, practice, config), by);
            try {
                builder.publish(t.getId());
            } catch (RuntimeException e) {
                log.warn("Portal demo: {} was left as a draft: {}", spec[0], e.getMessage());
            }
        }
    }

    @org.springframework.beans.factory.annotation.Autowired private Datasets datasets;

    /**
     * The data science example: a browsable training sheet, a starter notebook with a baseline
     * model, private labels, and a score that comes out the same every time.
     */
    private void seedDataScience(Course course, String by, Instant now, Runner.Health health) {
        if (!health.ds()) {
            log.warn("Portal demo: no data science image, so that example was not written.");
            return;
        }
        // Synthetic and deterministic: passing depends mostly on hours studied, a little on attendance, with a few exceptions.
        StringBuilder csv = new StringBuilder("student,hours_per_day,attendance_pct,previous_score,city,passed\n");
        java.util.Random r = new java.util.Random(7);
        String[] cities = {"Parbhani", "Nanded", "Latur", "Hingoli"};
        for (int i = 1; i <= 200; i++) {
            double hours = Math.round(r.nextDouble() * 80) / 10.0;
            int attendance = 45 + r.nextInt(55);
            int previous = 30 + r.nextInt(65);
            double signal = hours * 1.1 + attendance * 0.05 + previous * 0.03 + r.nextGaussian() * 1.2;
            csv.append("S").append(String.format("%03d", i)).append(',').append(hours).append(',')
                    .append(i % 23 == 0 ? "" : String.valueOf(attendance)).append(',').append(previous).append(',')
                    .append(cities[r.nextInt(cities.length)]).append(',').append(signal > 9.2 ? 1 : 0).append('\n');
        }
        Dataset d = datasets.create(new Datasets.Input(course.getId(), "Demo: exam results", "200 made-up students. Predict who passes the final exam.",
                "classification", "passed", "student", List.of(
                new Datasets.Field("student", "Row id. Use it in your predictions.", null),
                new Datasets.Field("hours_per_day", "Hours of study on a normal day", "hours"),
                new Datasets.Field("attendance_pct", "Classes attended. A few are missing.", "%"),
                new Datasets.Field("previous_score", "Score in the previous exam", "out of 100"),
                new Datasets.Field("city", "Home city", null),
                new Datasets.Field("passed", "1 if the student passed, 0 if not. This is what you predict.", null)),
                csv.toString(), 0.25, 42), by);
        Question q = builder.saveQuestion(null, new TestBuilder.QuestionInput(course.getId(), "DATA_SCIENCE", "Predict who passes", "Machine learning",
                "Classification", "sklearn", "MEDIUM", "ACTIVE",
                new Paper.Body("Build a model that predicts whether a student passes. The training data is in df, and the students to predict are in test. "
                        + "Finish with a table called predictions that has two columns: student and passed.", null, null, null, null, null, null, null,
                        new Paper.DsSpec(d.getId(), "passed", "student", "classification", "accuracy", true, true, List.of(
                                "# The training data is already loaded as df, and the rows to predict as test.\ndf.head()",
                                "# A baseline to beat: predict that nobody passes.\npredictions = pd.DataFrame({'student': test['student'], 'passed': 0})\n(df['passed'] == 0).mean()"), 10)),
                new Paper.Key(null, null, null, null, null, "hours_per_day carries most of the signal. Fill the missing attendance values before training.",
                        null, null, null, null, new Paper.DsKey(0.6, 0.9, true)), 20.0), by);
        builder.verify(q.getId());
        TestSeries series = builder.saveSeries(null, new TestBuilder.SeriesInput(course.getId(), null,
                "Data science projects", "Explore a dataset, train a model, submit predictions.", "Machine learning", null, "MEDIUM", "DRAFT"), by);
        Paper.Config config = new Paper.Config("Classification with scikit-learn.", "This page only.", null, 40.0, "FIRST", false, false, 3, false, true, true,
                List.of(new Paper.Section("s1", "Project", null, true, List.of(new Paper.Item(q.getId(), 20.0, 0.0, null)))));
        Assessment t = builder.saveTest(null, new TestBuilder.TestInput(series.getId(), "Project practice: who passes?", "DATA_SCIENCE_PROJECT", "PRACTICE",
                null, null, 3600, 20, null, 1.0, false, true, config), by);
        try {
            builder.publish(t.getId());
        } catch (RuntimeException e) {
            log.warn("Portal demo: the data science practice was left as a draft: {}", e.getMessage());
        }
    }

    private Batch batch(Course course, String name) {
        return batches.save(Batch.builder().id(UUID.randomUUID().toString()).courseId(course.getId()).courseName(course.getName())
                .name(name).startDate(LocalDate.now().plusDays(30)).timing("7:00 to 8:30").status("OPEN").build());
    }

    private User staff(String email, String name, Role role) {
        User u = users.findByEmailIgnoreCase(email).orElseGet(() -> User.builder().id(UUID.randomUUID().toString())
                .email(email).displayName(name).active(true).build());
        u.setPassword(passwordEncoder.encode(STAFF_PASSWORD));
        u.setRole(role);
        return users.save(u);
    }

    private User student(String name, String mobile, Course course, Batch batch, String by) {
        Lead lead = leads.save(Lead.builder().id(UUID.randomUUID().toString()).fullName(name).mobileNumber(mobile)
                .stage(Stage.ENROLLED).courseId(course.getId()).courseInterested(course.getName()).build());
        User user = accounts.createFromLead(lead.getId(), null, by).user();
        user.setPassword(passwordEncoder.encode(STUDENT_PASSWORD));
        users.save(user);
        accounts.enrol(user.getId(), course.getId(), batch.getId(), "PAID", "ACTIVE", null, by);
        return user;
    }

    private Question choice(Course course, String title, String topic, String prompt, String[] options, String correct,
                            String explanation, String by) {
        List<Paper.Option> list = new ArrayList<>();
        for (int i = 0; i < options.length; i++) list.add(new Paper.Option(String.valueOf((char) ('a' + i)), options[i]));
        return builder.saveQuestion(null, new TestBuilder.QuestionInput(course.getId(), "SINGLE_CHOICE", title, "Core Python", topic,
                null, "EASY", "ACTIVE", new Paper.Body(prompt, list, null, null, null, null),
                new Paper.Key(List.of(correct), null, null, null, null, explanation, null, null), 4.0), by);
    }

    private Assessment published(TestSeries series, String title, String policy, Instant closesAt, Instant opensAt,
                                 int seconds, String by, Question... qs) {
        List<Paper.Item> items = new ArrayList<>();
        for (Question q : qs) items.add(new Paper.Item(q.getId(), 4.0, 0.0, null));
        Paper.Config config = new Paper.Config(null, "None.", "Stay on this page until you submit.", 40.0, "FIRST",
                false, false, 3, false, true, true, List.of(new Paper.Section("s1", "Section A", null, true, items)));
        Assessment t = builder.saveTest(null, new TestBuilder.TestInput(series.getId(), title, "TOPIC_QUIZ", policy,
                opensAt, closesAt, seconds, 1, null, 1.0, true, false, config), by);
        return builder.publish(t.getId());
    }

    private void sit(User student, Assessment t, Question q1, String a1, Question q2, String a2) {
        Attempt a = attemptService.start(student, t.getId(), false).attempt();
        attemptService.save(student, a.getId(), a.getLeaseId(), List.of(
                new AttemptService.SaveItem(q1.getId(), 1, new Paper.Response(List.of(a1), null, null), false, true),
                new AttemptService.SaveItem(q2.getId(), 1, new Paper.Response(List.of(a2), null, null), false, true)));
        attemptService.submit(student, a.getId(), a.getLeaseId());
    }
}
