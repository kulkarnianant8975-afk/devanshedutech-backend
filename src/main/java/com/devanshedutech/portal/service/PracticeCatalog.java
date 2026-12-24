package com.devanshedutech.portal.service;

import com.devanshedutech.portal.model.Paper;
import com.devanshedutech.portal.runner.Runner;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The practice area's content: tracks (one per language, and SQL), their stages and problems.
 *
 * <p>Coding problems are written once and offered in every language: a program reads standard
 * input and prints standard output, so the same tests judge C, C++, Java, Python and JavaScript.
 * They come from {@code portal-practice/coding.json}, which is generated together with its
 * expected outputs by {@code tools/practice/build_catalogue.py}. SQL problems come from
 * {@code portal-practice/sql.json} and run on the institute's own practice data, so the SQL
 * track exists only in a build that carries that data.</p>
 */
@Slf4j
@Component
public class PracticeCatalog {

    public record Track(String id, String title, String kind, String language, String about) {
        public boolean sql() { return "SQL".equals(kind); }
    }

    public record Stage(int number, String title, String about) {}

    /** One problem as stored. {@code tests} and {@code reference} never leave the server. */
    public record Problem(String key, int stage, String title, String difficulty, int points, String prompt, String constraints,
                          List<Paper.Sample> samples, List<Paper.TestCase> tests, String reference, String hint, String explanation,
                          String data, Boolean orderMatters) {}

    record File(List<Stage> stages, List<Problem> problems) {}

    private static final Map<String, String> STARTER = Map.of(
            "python", "# Read input with input() and print your answer.\n",
            "c", "#include <stdio.h>\n\nint main(void) {\n    /* read with scanf, print with printf */\n\n    return 0;\n}\n",
            "cpp", "#include <iostream>\n#include <string>\n#include <vector>\nusing namespace std;\n\nint main() {\n    // read with cin, print with cout\n\n    return 0;\n}\n",
            "java", "import java.util.*;\n\npublic class Main {\n    public static void main(String[] args) {\n        Scanner in = new Scanner(System.in);\n        // read with in.nextInt(), in.nextLine() ... and print with System.out.println\n\n    }\n}\n",
            "javascript", "const lines = require('fs').readFileSync(0, 'utf8').split('\\n');\n// lines[0] is the first line of input. Print with console.log\n");

    private final Runner runner;
    private final List<Track> tracks = new ArrayList<>();
    private final Map<String, File> files = new LinkedHashMap<>();
    private final Map<String, List<Paper.Fixture>> data = new ConcurrentHashMap<>();
    private final Map<String, List<Paper.TableInfo>> described = new ConcurrentHashMap<>();

    public PracticeCatalog(Runner runner) {
        this.runner = runner;
        File coding = load("portal-practice/coding.json");
        if (coding != null) {
            files.put("CODE", coding);
            tracks.add(new Track("python", "Python", "CODE", "python", "The language of data, automation and AI. A gentle first language."));
            tracks.add(new Track("java", "Java", "CODE", "java", "The language of large applications and of most campus interviews."));
            tracks.add(new Track("c", "C", "CODE", "c", "Where programming fundamentals are learned: memory, loops and logic."));
            tracks.add(new Track("cpp", "C++", "CODE", "cpp", "C with classes and a rich standard library. The choice for competitive programming."));
            tracks.add(new Track("javascript", "JavaScript", "CODE", "javascript", "The language of the web, here used for problem solving."));
        }
        File sql = ThirtyDayPack.dataAvailable() ? load("portal-practice/sql.json") : null;
        if (sql != null) {
            files.put("SQL", sql);
            tracks.add(new Track("sql", "SQL", "SQL", "sql", "Ask questions of real tables: customers, orders, employees, messy data and an A/B test."));
        }
        log.info("Practice catalogue: {} track(s), {} coding and {} SQL problem(s)", tracks.size(),
                coding == null ? 0 : coding.problems().size(), sql == null ? 0 : sql.problems().size());
    }

    private static File load(String path) {
        ClassPathResource resource = new ClassPathResource(path);
        if (!resource.exists()) return null;
        try (var in = resource.getInputStream()) {
            File f = Json.read(new String(in.readAllBytes(), StandardCharsets.UTF_8), File.class);
            if (f == null || f.problems() == null || f.stages() == null) return null;
            List<Problem> ordered = new ArrayList<>(f.problems());
            // Within a stage the order of the file is the order students meet the problems in.
            ordered.sort(Comparator.comparingInt(Problem::stage));
            return new File(f.stages(), ordered);
        } catch (IOException e) {
            log.error("Could not read {}", path, e);
            return null;
        }
    }

    public List<Track> tracks() { return tracks; }

    public Track track(String id) {
        return tracks.stream().filter(t -> t.id().equals(id)).findFirst().orElse(null);
    }

    public List<Stage> stages(Track t) { return files.get(t.kind()).stages(); }

    public List<Problem> problems(Track t) { return files.get(t.kind()).problems(); }

    public Problem problem(Track t, String key) {
        return problems(t).stream().filter(p -> p.key().equals(key)).findFirst().orElse(null);
    }

    /** Which tracks suit a course, from its name. The first is the most relevant. */
    public List<String> recommendedFor(String courseName) {
        String n = courseName == null ? "" : courseName.toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<>();
        if (n.contains("c++") || n.contains("foundation using c") || n.matches(".*\\bc\\b.*")) { out.add("c"); out.add("cpp"); }
        if (n.contains("java")) { out.add("java"); out.add("sql"); out.add("javascript"); }
        if (n.contains("python")) { out.add("python"); out.add("sql"); out.add("javascript"); }
        if (n.contains("data") || n.contains("analytics")) { out.add("sql"); out.add("python"); }
        if (n.contains("machine learning") || n.contains(" ai") || n.startsWith("ai") || n.contains("agentic")) out.add("python");
        if (n.contains("testing")) { out.add("java"); out.add("sql"); out.add("python"); }
        return out.stream().distinct().filter(id -> track(id) != null).toList();
    }

    // ------------------------------------------------------------------ a problem as the graders see it

    private List<Paper.Fixture> fixtures(String name) {
        return data.computeIfAbsent(name == null ? "shop" : name, k -> "analysis".equals(k) ? ThirtyDayPack.analysisData() : ThirtyDayPack.shopData());
    }

    /** The tables of a practice database, as the schema explorer shows them. Null while the runner is away. */
    private List<Paper.TableInfo> tables(String name) {
        String key = name == null ? "shop" : name;
        List<Paper.TableInfo> known = described.get(key);
        if (known != null) return known;
        try {
            Runner.Describe d = runner.sqlDescribe(fixtures(key).get(0).setup());
            if (d != null && d.ok() && d.tables() != null) {
                described.put(key, d.tables());
                return d.tables();
            }
        } catch (RuntimeException e) {
            log.warn("The practice database {} could not be described yet: {}", key, e.getMessage());
        }
        return null;
    }

    /** What the student is shown. Carries no test's expected output beyond the samples, and no reference. */
    public Paper.Body body(Track t, Problem p) {
        if (t.sql()) {
            return new Paper.Body(p.prompt(), null, null, null, null, null, null, new Paper.SqlSpec("read", tables(p.data())), null);
        }
        return new Paper.Body(p.prompt(), null, null, null, null, null,
                new Paper.CodeSpec(List.of(t.language()), Map.of(t.language(), STARTER.getOrDefault(t.language(), "")), p.samples(),
                        p.constraints(), "java".equals(t.language()) ? 4000 : 3000, 256), null, null);
    }

    public Paper.Key key(Track t, Problem p) {
        if (t.sql()) {
            return new Paper.Key(null, null, null, null, null, p.explanation(), p.hint(), null, null,
                    new Paper.SqlKey(fixtures(p.data()), p.reference(), Boolean.TRUE.equals(p.orderMatters()), false, 2, null), null);
        }
        return new Paper.Key(null, null, null, null, null, p.explanation(), p.hint(), null,
                new Paper.CodeKey(p.tests(), "TOKENS", null, Map.of("python", p.reference() == null ? "" : p.reference()), null), null, null);
    }

    public Paper.FrozenQuestion question(Track t, Problem p) {
        return new Paper.FrozenQuestion(t.id() + ":" + p.key(), 1, t.sql() ? "SQL" : "CODING", p.title(), stageTitle(t, p.stage()), body(t, p), p.points(), 0, null);
    }

    public String stageTitle(Track t, int number) {
        return stages(t).stream().filter(s -> s.number() == number).map(Stage::title).findFirst().orElse("Stage " + number);
    }

    public String setup(Problem p) { return fixtures(p.data()).get(0).setup(); }
}
