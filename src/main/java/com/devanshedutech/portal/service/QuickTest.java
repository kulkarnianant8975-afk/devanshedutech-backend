package com.devanshedutech.portal.service;

import com.devanshedutech.portal.model.Assessment;
import com.devanshedutech.portal.model.Kinds;
import com.devanshedutech.portal.model.Paper;
import com.devanshedutech.portal.model.Question;
import com.devanshedutech.portal.model.TestSeries;
import com.devanshedutech.portal.repo.TestSeriesRepository;
import com.devanshedutech.portal.runner.Runner;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A whole test from one screen: its questions are written with it and everything is saved
 * together, or not at all.
 *
 * <p>The full path (a question bank, then a series, then a test with sections and rules) is
 * still there for an exam that needs it. This is for the instructor who wants to type six
 * questions and give them to the class, and should not have to learn that path to do it.</p>
 */
@Service
public class QuickTest {

    public static final String SERIES_TITLE = "Class tests";

    private final TestBuilder builder;
    private final TestSeriesRepository seriesRepo;
    private final Runner runner;
    private final TransactionTemplate tx;
    private final Map<String, List<Paper.TableInfo>> described = new ConcurrentHashMap<>();

    public QuickTest(TestBuilder builder, TestSeriesRepository seriesRepo, Runner runner, PlatformTransactionManager txManager) {
        this.builder = builder;
        this.seriesRepo = seriesRepo;
        this.runner = runner;
        this.tx = new TransactionTemplate(txManager);
    }

    private static ResponseStatusException refuse(HttpStatus status, String message) {
        return new ResponseStatusException(status, message);
    }

    private static ResponseStatusException bad(String message) {
        return refuse(HttpStatus.BAD_REQUEST, message);
    }

    /** The group a teacher's own tests go into: one for each batch of a course, and one for the whole course. Made when first needed. */
    public TestSeries classTests(String courseId, String batchId, String by) {
        return seriesRepo.findByCourseIdOrderByCreatedAtAsc(courseId).stream()
                .filter(s -> SERIES_TITLE.equals(s.getTitle()) && Objects.equals(s.getBatchId(), batchId) && !"ARCHIVED".equals(s.getStatus()))
                .findFirst()
                .orElseGet(() -> builder.saveSeries(null, new TestBuilder.SeriesInput(courseId, batchId, SERIES_TITLE,
                        "Tests and practice set by your teacher.", null, null, "MEDIUM", "PUBLISHED"), by));
    }

    // ------------------------------------------------------------------ making the test

    /** A question written on the test screen. */
    public record NewQuestion(String type, String title, Paper.Body body, Paper.Key key) {}

    /** Either a question from the bank ({@code questionId}) or a new one ({@code create}). */
    public record Item(String questionId, NewQuestion create, Double marks) {}

    /** @param mode PRACTICE (several tries, results at once) or EXAM (leaving the page is recorded; needs a closing time) */
    /** One part of a paper. {@code countBest} makes it "solve any N": only the N best answers count. */
    public record Part(String title, Integer countBest, List<Item> questions) {}

    /**
     * @param questions the questions, for a paper in one part; or
     * @param sections  the parts of a longer paper (then {@code questions} is not used)
     * @param syllabus  what the paper covers, shown to the student before starting
     */
    public record Input(String courseId, String seriesId, String batchId, String title, String mode, Integer minutes,
                        Integer attempts, Instant closesAt, Boolean publish, List<Item> questions,
                        List<Part> sections, String syllabus, Boolean shuffleQuestions, Boolean shuffleOptions, Double passPercent,
                        Instant opensAt, List<String> batchIds, Boolean strict, String instructions, Boolean camera) {

        public Input(String courseId, String seriesId, String batchId, String title, String mode, Integer minutes,
                     Integer attempts, Instant closesAt, Boolean publish, List<Item> questions,
                     List<Part> sections, String syllabus, Boolean shuffleQuestions, Boolean shuffleOptions, Double passPercent, Instant opensAt,
                     List<String> batchIds, Boolean strict, String instructions) {
            this(courseId, seriesId, batchId, title, mode, minutes, attempts, closesAt, publish, questions, sections, syllabus, shuffleQuestions,
                    shuffleOptions, passPercent, opensAt, batchIds, strict, instructions, null);
        }

        public Input(String courseId, String seriesId, String batchId, String title, String mode, Integer minutes,
                     Integer attempts, Instant closesAt, Boolean publish, List<Item> questions,
                     List<Part> sections, String syllabus, Boolean shuffleQuestions, Boolean shuffleOptions, Double passPercent, Instant opensAt) {
            this(courseId, seriesId, batchId, title, mode, minutes, attempts, closesAt, publish, questions, sections, syllabus, shuffleQuestions,
                    shuffleOptions, passPercent, opensAt, null, null, null, null);
        }

        public Input(String courseId, String seriesId, String batchId, String title, String mode, Integer minutes,
                     Integer attempts, Instant closesAt, Boolean publish, List<Item> questions) {
            this(courseId, seriesId, batchId, title, mode, minutes, attempts, closesAt, publish, questions, null, null, null, null, null, null, null, null, null, null);
        }

        public Input(String courseId, String seriesId, String batchId, String title, String mode, Integer minutes,
                     Integer attempts, Instant closesAt, Boolean publish, List<Item> questions,
                     List<Part> sections, String syllabus, Boolean shuffleQuestions, Boolean shuffleOptions, Double passPercent) {
            this(courseId, seriesId, batchId, title, mode, minutes, attempts, closesAt, publish, questions, sections, syllabus, shuffleQuestions, shuffleOptions, passPercent, null, null, null, null, null);
        }
    }

    /** @param tests how many tests were made: one, or one for each batch that was ticked */
    public record Made(String testId, String title, String status, int questions, double marks, int tests) {

        public Made(String testId, String title, String status, int questions, double marks) {
            this(testId, title, status, questions, marks, 1);
        }
    }

    private static String shortTitle(String prompt) {
        String line = prompt == null ? "" : prompt.strip().lines().findFirst().orElse("").strip();
        return line.length() <= 70 ? line : line.substring(0, 67).strip() + "...";
    }

    /** The examples a student sees are the tests marked as samples, so the two can never disagree. */
    private static Paper.Body withSamples(Paper.Body body, Paper.Key key) {
        if (body == null || body.code() == null || key == null || key.code() == null || key.code().tests() == null) return body;
        Paper.CodeSpec c = body.code();
        List<Paper.Sample> samples = key.code().tests().stream().filter(t -> Boolean.TRUE.equals(t.visible()))
                .map(t -> new Paper.Sample(t.input(), t.expected(), null)).toList();
        return new Paper.Body(body.prompt(), body.options(), body.snippet(), body.snippetLanguage(), body.unit(), body.passage(),
                new Paper.CodeSpec(c.languages(), c.starter(), samples, c.constraints(), c.timeLimitMs(), c.memoryMb()), body.sql(), body.ds());
    }

    private static String kindOf(List<String> types, boolean practice) {
        if (!types.isEmpty() && types.stream().allMatch("CODING"::equals)) return "CODING_CHALLENGE";
        if (!types.isEmpty() && types.stream().allMatch("SQL"::equals)) return "SQL_LAB";
        if (!types.isEmpty() && types.stream().allMatch("DATA_SCIENCE"::equals)) return "DATA_SCIENCE_PROJECT";
        return practice ? "DAILY_PRACTICE" : "TOPIC_QUIZ";
    }

    public Made make(Input in, String by) {
        if (in.title() == null || in.title().isBlank()) throw bad("Give the test a name.");
        if (in.title().length() > 150) throw bad("Keep the test name under 150 letters.");
        boolean practice = !"EXAM".equalsIgnoreCase(in.mode()) && !"STRICT".equalsIgnoreCase(in.mode());
        int minutes = in.minutes() == null ? 30 : in.minutes();
        if (minutes < 1 || minutes > 600) throw bad("The time must be between 1 and 600 minutes.");
        int attempts = in.attempts() == null ? (practice ? 3 : 1) : in.attempts();
        if (attempts < 1 || attempts > 50) throw bad("The number of tries must be between 1 and 50.");
        List<Part> parts = in.sections() != null && !in.sections().isEmpty() ? in.sections()
                : List.of(new Part("Questions", null, in.questions() == null ? List.of() : in.questions()));
        List<Item> items = new ArrayList<>();
        if (parts.size() == 1 && (parts.get(0).questions() == null || parts.get(0).questions().isEmpty())) throw bad("Add at least one question.");
        for (Part part : parts) {
            if (part.questions() == null || part.questions().isEmpty()) throw bad("The part \"" + part.title() + "\" has no questions.");
            items.addAll(part.questions());
        }
        if (items.isEmpty()) throw bad("Add at least one question.");
        if (items.size() > 200) throw bad("A test can hold up to 200 questions.");
        double pass = in.passPercent() == null ? 40.0 : in.passPercent();
        if (pass < 0 || pass > 100) throw bad("The pass mark must be between 0 and 100 percent.");
        boolean publish = Boolean.TRUE.equals(in.publish());
        if (!practice && publish && (in.closesAt() == null || !in.closesAt().isAfter(Instant.now()))) {
            throw bad("An exam needs a closing time in the future, so that it can be ranked when it ends.");
        }
        if (in.opensAt() != null && in.closesAt() != null && !in.closesAt().isAfter(in.opensAt())) {
            throw bad("The closing time must be after the time students can start.");
        }
        // One batch, several batches, or (an empty list) every student of the course. Several
        // batches each get their own copy of the test, built on the same questions, so each
        // batch has its own results and ranks.
        List<String> batches = new ArrayList<>();
        if (in.batchIds() != null) for (String b : in.batchIds()) if (b != null && !b.isBlank() && !batches.contains(b)) batches.add(b);
        if (batches.isEmpty()) batches.add(in.batchId() == null || in.batchId().isBlank() ? null : in.batchId());
        if (batches.size() > 1 && in.seriesId() != null && !in.seriesId().isBlank()) throw bad("A test started from a group of tests goes to that group's batch only.");
        boolean strict = !practice && (Boolean.TRUE.equals(in.strict()) || "STRICT".equalsIgnoreCase(in.mode()));
        String instructions = in.instructions() == null || in.instructions().isBlank() ? null : in.instructions().trim();
        if (instructions != null && instructions.length() > 2000) throw bad("Keep the instructions under 2000 letters.");

        return tx.execute(status -> {
            List<Paper.Section> sections = new ArrayList<>();
            List<String> types = new ArrayList<>();
            double total = 0;
            int number = 0, count = 0;
            for (int p = 0; p < parts.size(); p++) {
              Part part = parts.get(p);
              List<Paper.Item> paper = new ArrayList<>();
              double partMarks = 0;
              for (Item item : part.questions()) {
                String label = "Question " + (++number) + (parts.size() > 1 ? " (" + part.title() + ")" : "") + ": ";
                Question q;
                try {
                    if (item.create() != null) {
                        NewQuestion n = item.create();
                        String type = n.type() == null ? "" : n.type().toUpperCase(Locale.ROOT);
                        double marks = item.marks() == null ? 1 : item.marks();
                        String title = n.title() == null || n.title().isBlank() ? shortTitle(n.body() == null ? null : n.body().prompt()) : n.title().trim();
                        q = builder.saveQuestion(null, new TestBuilder.QuestionInput(in.courseId(), type, title, null, null, "quick test",
                                "MEDIUM", "ACTIVE", withSamples(n.body(), n.key()), n.key(), marks), by);
                        if (Kinds.LAB_TYPES.contains(type)) {
                            Question checked = builder.verify(q.getId());
                            if (!Objects.equals(checked.getVerifiedVersion(), checked.getVersion())) {
                                throw refuse(HttpStatus.CONFLICT, checked.getVerifyNote() == null ? "it did not pass its check." : checked.getVerifyNote());
                            }
                        }
                    } else {
                        q = builder.requireQuestion(item.questionId() == null ? "" : item.questionId());
                        if (!q.getCourseId().equals(in.courseId())) throw bad("it belongs to another course.");
                    }
                } catch (ResponseStatusException e) {
                    throw refuse(HttpStatus.CONFLICT, label + (e.getReason() == null ? "it could not be saved." : e.getReason()));
                }
                double marks = item.marks() == null ? (q.getDefaultMarks() == null ? 1 : q.getDefaultMarks()) : item.marks();
                if (marks <= 0 || marks > 1000) throw refuse(HttpStatus.CONFLICT, label + "marks must be more than 0.");
                paper.add(new Paper.Item(q.getId(), marks, 0.0, null));
                types.add(q.getType());
                partMarks += marks;
                count++;
              }
              Paper.Section section = new Paper.Section("s" + (p + 1), part.title() == null || part.title().isBlank() ? "Part " + (p + 1) : part.title().trim(),
                      null, true, paper, part.countBest());
              // A "solve any N" part is worth N questions.
              total += section.best() > 0 ? partMarks / paper.size() * section.best() : partMarks;
              sections.add(section);
            }
            final int questionCount = count;

            Paper.Config config = new Paper.Config(in.syllabus() == null || in.syllabus().isBlank() ? null : in.syllabus().trim(),
                    practice ? "Your notes. This is practice." : null, instructions, pass, practice ? "BEST" : "FIRST",
                    Boolean.TRUE.equals(in.shuffleQuestions()), Boolean.TRUE.equals(in.shuffleOptions()), 3, false, true, true, sections, null,
                    !practice && Boolean.TRUE.equals(in.camera()) ? Boolean.TRUE : null);
            // A paper in several parts that mixes kinds of question is a sectional test.
            String kind = sections.size() > 1 && types.stream().distinct().count() > 1 ? "SECTIONAL" : kindOf(types, practice);
            Assessment first = null;
            for (String batchId : batches) {
                TestSeries series;
                if (in.seriesId() != null && !in.seriesId().isBlank()) {
                    series = builder.requireSeries(in.seriesId());
                    if (!series.getCourseId().equals(in.courseId())) throw bad("That group of tests belongs to another course.");
                } else {
                    series = classTests(in.courseId(), batchId, by);
                }
                Assessment t = builder.saveTest(null, new TestBuilder.TestInput(series.getId(), in.title().trim(), kind,
                        practice ? "PRACTICE" : strict ? "STRICT" : "STANDARD", in.opensAt(), practice ? null : in.closesAt(), minutes * 60, attempts, null, 1.0,
                        !practice, false, config), by);
                if (publish) t = builder.publish(t.getId());
                if (first == null) first = t;
            }
            final Assessment t = first;
            return new Made(t.getId(), t.getTitle(), t.getStatus(), questionCount, Scoring.round(total), batches.size());
        });
    }

    // ------------------------------------------------------------------ trying things before they are saved

    public record CodeTry(String input, boolean ok, String output, String problem) {}

    /** Runs the teacher's own program on each input, so the expected answers come from it and are never typed. */
    public List<CodeTry> tryCode(String language, String source, List<String> inputs) {
        if (source == null || source.isBlank()) throw bad("Write the correct program first.");
        if (inputs == null || inputs.isEmpty()) throw bad("Add at least one example input.");
        if (inputs.size() > 30) throw bad("Up to 30 examples.");
        List<Runner.CaseInput> cases = new ArrayList<>();
        for (int i = 0; i < inputs.size(); i++) cases.add(new Runner.CaseInput(String.valueOf(i + 1), inputs.get(i) == null ? "" : inputs.get(i)));
        Runner.CodeResult r;
        try {
            r = runner.code(language == null ? "python" : language, source, cases, 3000, 256);
        } catch (Runner.Unavailable e) {
            throw refuse(HttpStatus.SERVICE_UNAVAILABLE, "The code runner is not answering just now. Try again in a minute.");
        }
        if (r.compile() != null && r.compile().stderr() != null && !r.compile().stderr().isBlank() && (r.cases() == null || r.cases().isEmpty())) {
            throw refuse(HttpStatus.CONFLICT, "The program does not compile: " + lastLines(r.compile().stderr()));
        }
        if (r.cases() == null || r.cases().isEmpty()) throw refuse(HttpStatus.CONFLICT, r.message() == null ? "The program could not be run." : r.message());
        List<CodeTry> out = new ArrayList<>();
        for (int i = 0; i < inputs.size(); i++) {
            Runner.CaseResult c = i < r.cases().size() ? r.cases().get(i) : null;
            boolean ok = c != null && c.exitCode() != null && c.exitCode() == 0 && !"TIMEOUT".equalsIgnoreCase(c.status()) && !"TLE".equalsIgnoreCase(c.status());
            String problem = ok ? null : c == null ? "It did not run." : c.stderr() != null && !c.stderr().isBlank() ? lastLines(c.stderr())
                    : "It stopped with status " + c.status() + ".";
            out.add(new CodeTry(inputs.get(i), ok, c == null || c.stdout() == null ? "" : c.stdout().stripTrailing(), problem));
        }
        return out;
    }

    private static String lastLines(String text) {
        List<String> lines = text.strip().lines().filter(l -> !l.isBlank()).toList();
        return String.join(" / ", lines.subList(Math.max(0, lines.size() - 2), lines.size()));
    }

    public record SqlTry(boolean ok, List<String> columns, List<List<String>> rows, Integer rowCount, String problem) {}

    /** Runs a query on the first set of tables and shows what comes back. */
    public SqlTry trySql(List<Paper.Fixture> fixtures, String query) {
        if (query == null || query.isBlank()) throw bad("Write the query first.");
        if (fixtures == null || fixtures.isEmpty()) throw bad("Choose the tables first.");
        List<Runner.SqlGradeEntry> entries;
        try {
            entries = runner.sqlGrade(fixtures.subList(0, 1), "read", query, query, null, 50);
        } catch (Runner.Unavailable e) {
            throw refuse(HttpStatus.SERVICE_UNAVAILABLE, "The SQL lab is not answering just now. Try again in a minute.");
        }
        Runner.SqlResult r = entries == null || entries.isEmpty() ? null : entries.get(0).reference();
        if (r == null) return new SqlTry(false, List.of(), List.of(), 0, "The query could not be run.");
        if (!r.ok()) {
            String message = r.error() == null ? "The query failed." : r.error().message() + (r.error().hint() == null ? "" : " Hint: " + r.error().hint());
            return new SqlTry(false, List.of(), List.of(), 0, message);
        }
        return new SqlTry(true, r.columns() == null ? List.of() : r.columns().stream().map(Runner.SqlColumn::name).toList(),
                r.rows() == null ? List.of() : r.rows(), r.rowCount(), null);
    }

    // ------------------------------------------------------------------ tables for SQL questions

    public record TableSet(String id, String name, String about, List<Paper.Fixture> fixtures, List<Paper.TableInfo> tables) {}

    static final String COLLEGE = """
            create table students (roll_no int primary key, name text not null, city text, branch text, admission_year int);
            create table marks (roll_no int references students(roll_no), subject text, marks int);
            create table fees (roll_no int references students(roll_no), total_fee int, paid int, last_paid_on date);
            insert into students values
              (1,'Asha Patil','Parbhani','Computer',2024),(2,'Bala Shinde','Nanded','IT',2024),(3,'Chitra Joshi','Parbhani','Computer',2025),
              (4,'Dev More','Latur','Electronics',2024),(5,'Esha Kale','Parbhani','IT',2025),(6,'Farhan Shaikh','Hingoli','Computer',2025),
              (7,'Gauri Deshmukh','Nanded','Electronics',2024),(8,'Harsh Jadhav','Parbhani','Mechanical',2025),(9,'Isha Pawar','Latur','Computer',2024),
              (10,'Jay Kulkarni','Parbhani','IT',2025),(11,'Kiran Gaikwad',null,'Mechanical',2024),(12,'Lata Bhosale','Hingoli','Computer',2025);
            insert into marks values
              (1,'Python',82),(1,'SQL',74),(1,'Maths',68),(2,'Python',55),(2,'SQL',61),(2,'Maths',47),(3,'Python',91),(3,'SQL',88),(3,'Maths',79),
              (4,'Python',38),(4,'SQL',52),(4,'Maths',41),(5,'Python',77),(5,'SQL',69),(5,'Maths',85),(6,'Python',64),(6,'SQL',70),(6,'Maths',58),
              (7,'Python',49),(7,'SQL',33),(7,'Maths',62),(8,'Python',72),(8,'SQL',81),(8,'Maths',66),(9,'Python',95),(9,'SQL',90),(9,'Maths',93),
              (10,'Python',58),(10,'SQL',45),(10,'Maths',51),(11,'Python',67),(11,'SQL',null),(11,'Maths',73);
            insert into fees values
              (1,30000,30000,'2026-07-10'),(2,30000,15000,'2026-06-02'),(3,35000,35000,'2026-08-01'),(4,30000,10000,'2026-05-20'),
              (5,35000,20000,'2026-08-15'),(6,35000,35000,'2026-07-28'),(7,30000,0,null),(8,35000,17500,'2026-09-03'),
              (9,30000,30000,'2026-06-18'),(10,35000,5000,'2026-08-22'),(11,30000,30000,'2026-07-01');
            """;

    /** The same tables with other rows, so an answer that only fits the first set is caught. */
    static final String COLLEGE_OTHER = COLLEGE + """
            insert into students values (13,'Mahesh Rathod','Parbhani','IT',2025),(14,'Neha Salunke','Jalna','Computer',2024);
            insert into marks values (13,'Python',88),(13,'SQL',36),(13,'Maths',59),(14,'Python',44),(14,'SQL',97),(14,'Maths',71);
            insert into fees values (13,35000,35000,'2026-09-12'),(14,30000,12000,'2026-06-30');
            update students set city = 'Nanded' where roll_no = 8;
            update marks set marks = marks - 9 where roll_no in (3, 9) and subject = 'SQL';
            delete from marks where roll_no = 6 and subject = 'Maths';
            """;

    private List<Paper.TableInfo> describe(String key, String setup) {
        List<Paper.TableInfo> known = described.get(key);
        if (known != null) return known;
        try {
            Runner.Describe d = runner.sqlDescribe(setup);
            if (d != null && d.ok() && d.tables() != null) {
                described.put(key, d.tables());
                return d.tables();
            }
        } catch (Runner.Unavailable ignored) {
            // The list is still useful without the column details.
        }
        return List.of();
    }

    /** Tables a teacher can ask questions about without preparing anything. */
    public List<TableSet> tableSets() {
        List<TableSet> out = new ArrayList<>();
        out.add(new TableSet("college", "College: students, marks, fees", "12 students of a college, their marks in three subjects and their fees. Small enough to check an answer by eye.",
                List.of(new Paper.Fixture("college", "College data", COLLEGE), new Paper.Fixture("other", "A second set of data", COLLEGE_OTHER)),
                describe("college", COLLEGE)));
        if (ThirtyDayPack.dataAvailable()) {
            List<Paper.Fixture> shop = ThirtyDayPack.shopData();
            out.add(new TableSet("shop", "Shop: customers, orders, employees", "The course practice data: 200 customers, their orders and the employees. Good for joins and group by.",
                    shop, describe("shop", shop.get(0).setup())));
        }
        return out;
    }

    public record CsvTable(String name, String csv) {}

    private static String identifier(String raw, String fallback) {
        String s = raw == null ? "" : raw.strip().toLowerCase(Locale.ROOT).replaceAll("\\.csv$", "").replaceAll("[^a-z0-9_]+", "_").replaceAll("^_+|_+$", "");
        if (s.isEmpty()) s = fallback;
        if (!Character.isLetter(s.charAt(0))) s = "t_" + s;
        return s.length() > 40 ? s.substring(0, 40) : s;
    }

    private static String typeOf(List<List<String>> rows, int column) {
        boolean whole = true, number = true, date = true, any = false;
        for (List<String> r : rows) {
            String v = r.get(column).strip();
            if (Csv.isMissing(v)) continue;
            any = true;
            if (!v.matches("-?\\d{1,9}")) whole = false;
            if (!v.matches("-?\\d+(\\.\\d+)?")) number = false;
            if (!v.matches("\\d{4}-\\d{2}-\\d{2}")) date = false;
        }
        return !any ? "text" : whole ? "int" : number ? "numeric" : date ? "date" : "text";
    }

    /** Turns spreadsheets saved as CSV into tables: one file, one table. */
    public TableSet fromCsv(List<CsvTable> files) {
        if (files == null || files.isEmpty()) throw bad("Choose at least one CSV file.");
        if (files.size() > 6) throw bad("Up to 6 tables in one set.");
        StringBuilder visible = new StringBuilder(), hidden = new StringBuilder();
        Map<String, Integer> names = new LinkedHashMap<>();
        int total = 0;
        for (CsvTable f : files) {
            String table = identifier(f.name(), "table" + (names.size() + 1));
            if (names.containsKey(table)) throw bad("Two files would both become the table \"" + table + "\". Rename one of them.");
            if (f.csv() == null || f.csv().isBlank()) throw bad("The file for \"" + table + "\" is empty.");
            total += f.csv().length();
            if (total > 600_000) throw bad("These files are too large together (over 600 KB). Use a sample of the rows.");
            List<List<String>> rows = Csv.parse(f.csv());
            if (rows.size() < 2) throw bad("\"" + table + "\" needs a first row of column names and at least one row of data.");
            List<String> columns = new ArrayList<>();
            for (int c = 0; c < rows.get(0).size(); c++) {
                String column = identifier(rows.get(0).get(c), "column" + (c + 1));
                if (columns.contains(column)) throw bad("\"" + table + "\" has two columns called \"" + column + "\".");
                columns.add(column);
            }
            if (columns.size() > 40) throw bad("\"" + table + "\" has more than 40 columns.");
            List<List<String>> data = rows.subList(1, rows.size());
            if (data.size() > 3000) throw bad("\"" + table + "\" has more than 3000 rows. Use a sample.");
            for (int r = 0; r < data.size(); r++) {
                if (data.get(r).size() != columns.size()) throw bad("\"" + table + "\": row " + (r + 2) + " has " + data.get(r).size() + " values, but there are " + columns.size() + " columns.");
            }
            List<String> types = new ArrayList<>();
            for (int c = 0; c < columns.size(); c++) types.add(typeOf(data, c));
            StringBuilder create = new StringBuilder("create table ").append(table).append(" (");
            for (int c = 0; c < columns.size(); c++) create.append(c == 0 ? "" : ", ").append(columns.get(c)).append(' ').append(types.get(c));
            create.append(");\n");
            visible.append(create);
            hidden.append(create);
            for (int r = 0; r < data.size(); r++) {
                StringBuilder insert = new StringBuilder("insert into ").append(table).append(" values (");
                for (int c = 0; c < columns.size(); c++) {
                    String v = data.get(r).get(c).strip();
                    insert.append(c == 0 ? "" : ", ");
                    if (Csv.isMissing(v)) insert.append("null");
                    else if (types.get(c).equals("int") || types.get(c).equals("numeric")) insert.append(v);
                    else insert.append('\'').append(v.replace("'", "''")).append('\'');
                }
                insert.append(");\n");
                visible.append(insert);
                // The second set leaves out some rows, so a made-to-fit answer does not also fit it.
                if (data.size() < 12 || r % 6 != 3) hidden.append(insert);
            }
            names.put(table, data.size());
        }
        Runner.Describe d;
        try {
            d = runner.sqlDescribe(visible.toString());
        } catch (Runner.Unavailable e) {
            throw refuse(HttpStatus.SERVICE_UNAVAILABLE, "The SQL lab is not answering just now. Try again in a minute.");
        }
        if (d == null || !d.ok()) {
            throw refuse(HttpStatus.CONFLICT, "These files could not be made into tables: " + (d == null || d.error() == null ? "unknown reason" : d.error().message()));
        }
        return new TableSet("own", "My own tables: " + String.join(", ", names.keySet()), null,
                List.of(new Paper.Fixture("own", "The tables", visible.toString()), new Paper.Fixture("other", "A second set of data", hidden.toString())), d.tables());
    }
}
