package com.devanshedutech.portal.service;

import com.devanshedutech.portal.model.Assessment;
import com.devanshedutech.portal.model.Dataset;
import com.devanshedutech.portal.model.Paper;
import com.devanshedutech.portal.model.Question;
import com.devanshedutech.portal.model.TestSeries;
import com.devanshedutech.portal.repo.TestSeriesRepository;
import com.devanshedutech.portal.runner.Runner;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Practice built on the institute's own "30-day" datasets: a theory check, two SQL labs
 * (customers / orders / employees, then messy orders and an A/B test), and two prediction
 * projects (house rent, telecom churn).
 *
 * <p>The data files are the institute's teaching material. They are packed into the
 * application at build time from {@code resources/portal-packs/thirty-day} and are not in the
 * public source repository, so a build without them simply does not offer this pack.</p>
 *
 * <p>Everything is created through the ordinary builder, and every lab question is checked in
 * the runner against its own reference answer, on the visible data and on a second, altered
 * copy, before its test is published.</p>
 */
@Slf4j
@Service
public class ThirtyDayPack {

    public static final String SERIES_TITLE = "30-day data practice";
    private static final String DIR = "portal-packs/thirty-day/";
    private static final String TAG = "30-day";

    private final TestBuilder builder;
    private final Datasets datasets;
    private final TestSeriesRepository seriesRepo;
    private final Runner runner;

    public ThirtyDayPack(TestBuilder builder, Datasets datasets, TestSeriesRepository seriesRepo, Runner runner) {
        this.builder = builder;
        this.datasets = datasets;
        this.seriesRepo = seriesRepo;
        this.runner = runner;
    }

    /** Whether the data files were packed into this build. */
    public boolean available() {
        return new ClassPathResource(DIR + "practice_dataset.sql").exists() && new ClassPathResource(DIR + "telecom_churn.csv").exists();
    }

    private static String read(String name) {
        try (var in = new ClassPathResource(DIR + name).getInputStream()) {
            String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            return text.startsWith("\uFEFF") ? text.substring(1) : text;
        } catch (IOException e) {
            throw new IllegalStateException("The 30-day data file " + name + " is not in this build.", e);
        }
    }

    /** Whether the data files were packed into this build (usable without an instance). */
    public static boolean dataAvailable() {
        return new ClassPathResource(DIR + "practice_dataset.sql").exists() && new ClassPathResource(DIR + "orders_messy.csv").exists()
                && new ClassPathResource(DIR + "ab_test.csv").exists();
    }

    /**
     * customers, orders and employees, exactly as in the course's practice_dataset.sql, and a
     * second copy that differs enough that an answer typed in by hand, rather than queried,
     * does not pass.
     */
    public static List<Paper.Fixture> shopData() {
        String visible = read("practice_dataset.sql");
        String hidden = visible + """

                delete from orders where order_id % 9 = 0;
                update orders set sales_amount = sales_amount + 100 where order_id % 5 = 0;
                update customers set city = 'Parbhani' where customer_id in (3, 9, 27);
                update employees set salary = salary + 7000 where emp_id in (4, 7, 9);
                insert into customers values (201, 'Zoya Khan', 'divya.gupta@example.com', 'Latur', 27, 'Consumer', '2025-01-05');
                """;
        return List.of(new Paper.Fixture("course", "Course practice data", visible), new Paper.Fixture("other", "A second set of data", hidden));
    }

    /** orders_messy.csv and ab_test.csv as tables. The mess is kept exactly: cleaning it is the exercise. */
    public static List<Paper.Fixture> analysisData() {
        StringBuilder sqlText = new StringBuilder("create table orders_messy (order_id int, order_date text, customer_id int, category text, quantity int, "
                + "unit_price text, discount_pct int, payment_mode text, rating numeric);\n");
        List<List<String>> messy = Csv.parse(read("orders_messy.csv"));
        for (List<String> r : messy.subList(1, messy.size())) {
            if (r.size() < 9) continue;
            sqlText.append("insert into orders_messy values (").append(number(r.get(0))).append(',').append(quote(r.get(1))).append(',').append(number(r.get(2))).append(',')
                    .append(quote(r.get(3))).append(',').append(number(r.get(4))).append(',').append(quote(r.get(5))).append(',').append(number(r.get(6))).append(',')
                    .append(quote(r.get(7))).append(',').append(number(r.get(8))).append(");\n");
        }
        sqlText.append("create table ab_test (visitor_id int primary key, test_group text, device text, converted int, order_value int);\n");
        List<List<String>> ab = Csv.parse(read("ab_test.csv"));
        for (int i = 1; i < ab.size(); i += 200) {
            sqlText.append("insert into ab_test values ");
            List<String> rows = new ArrayList<>();
            for (List<String> r : ab.subList(i, Math.min(ab.size(), i + 200))) {
                if (r.size() >= 5) rows.add("(" + number(r.get(0)) + "," + quote(r.get(1)) + "," + quote(r.get(2)) + "," + number(r.get(3)) + "," + number(r.get(4)) + ")");
            }
            sqlText.append(String.join(",", rows)).append(";\n");
        }
        String visible = sqlText.toString();
        String hidden = visible + "delete from ab_test where visitor_id % 11 = 0;\ndelete from orders_messy where order_id % 13 = 0;\n"
                + "insert into orders_messy values (2001, '14/02/2025', 7, ' STATIONERY ', -4, '\u20B92,250', 5, NULL, NULL);\n";
        return List.of(new Paper.Fixture("course", "Messy orders and the A/B test", visible), new Paper.Fixture("other", "A second set of data", hidden));
    }

    private TestSeries find(String courseId) {
        return seriesRepo.findByCourseIdOrderByCreatedAtAsc(courseId).stream()
                .filter(s -> SERIES_TITLE.equals(s.getTitle())).findFirst().orElse(null);
    }

    public String state(String courseId) {
        TestSeries s = find(courseId);
        return s == null ? "NONE" : "ARCHIVED".equals(s.getStatus()) ? "HIDDEN" : "SHOWN";
    }

    public void hide(String courseId, String by) {
        TestSeries s = find(courseId);
        if (s == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "This course does not have the 30-day practice.");
        setStatus(s, "ARCHIVED", by);
    }

    private void setStatus(TestSeries s, String status, String by) {
        builder.saveSeries(s.getId(), new TestBuilder.SeriesInput(s.getCourseId(), s.getBatchId(), s.getTitle(), s.getDescription(),
                s.getModule(), s.getTopic(), s.getDifficulty(), status), by);
    }

    // ------------------------------------------------------------------ small builders

    private static Paper.Config config(String syllabus, List<Paper.Item> items) {
        return new Paper.Config(syllabus, "Your notes and the internet. This is practice.", null, 40.0, "FIRST", false, false, 3, false, true, true,
                List.of(new Paper.Section("s1", "Questions", null, false, items)));
    }

    private Question theory(String courseId, String type, String title, String topic, Paper.Body body, Paper.Key key, double marks, String by) {
        return builder.saveQuestion(null, new TestBuilder.QuestionInput(courseId, type, title, "30-day data", topic, TAG, "EASY", "ACTIVE", body, key, marks), by);
    }

    private static Paper.Body choice(String prompt, String... options) {
        List<Paper.Option> list = new ArrayList<>();
        for (int i = 0; i < options.length; i++) list.add(new Paper.Option(String.valueOf((char) ('a' + i)), options[i]));
        return new Paper.Body(prompt, list, null, null, null, null);
    }

    private static Paper.Key answer(List<String> correct, String explanation, String hint) {
        return new Paper.Key(correct, null, null, null, null, explanation, hint, null);
    }

    /** One SQL question, checked in the runner. Returns its paper item, or null when the check did not pass. */
    private Paper.Item sql(String courseId, String by, List<Paper.Fixture> fixtures, String title, String topic, String difficulty, double marks,
                           String prompt, String reference, boolean orderMatters, int scale, String explanation, String hint, List<String> notes) {
        Question q = builder.saveQuestion(null, new TestBuilder.QuestionInput(courseId, "SQL", title, "30-day data", topic, TAG, difficulty, "ACTIVE",
                new Paper.Body(prompt, null, null, null, null, null, null, new Paper.SqlSpec("read", null), null),
                new Paper.Key(null, null, null, null, null, explanation, hint, null, null,
                        new Paper.SqlKey(fixtures, reference, orderMatters, false, scale, null), null), marks), by);
        Question checked = builder.verify(q.getId());
        if (checked.getVerifiedVersion() == null) {
            notes.add("\"" + title + "\" was left out: " + checked.getVerifyNote());
            return null;
        }
        return new Paper.Item(q.getId(), marks, 0.0, null);
    }

    private String publish(TestSeries series, String title, String kind, int minutes, Paper.Config config, String by, List<String> notes) {
        Assessment t = builder.saveTest(null, new TestBuilder.TestInput(series.getId(), title, kind, "PRACTICE",
                null, null, minutes * 60, 20, null, 1.0, false, true, config), by);
        try {
            builder.publish(t.getId());
            return title;
        } catch (RuntimeException e) {
            notes.add("\"" + title + "\" was saved as a draft: " + e.getMessage());
            return null;
        }
    }

    // ------------------------------------------------------------------ the pack

    /** @return what was added, followed by anything that was left out and why */
    public List<String> add(String courseId, String by) {
        if (!available()) throw new ResponseStatusException(HttpStatus.CONFLICT, "The 30-day data files are not part of this installation.");
        TestSeries existing = find(courseId);
        if (existing != null) {
            if ("ARCHIVED".equals(existing.getStatus())) {
                setStatus(existing, "PUBLISHED", by);
                return List.of("The 30-day practice was already there and is shown again.");
            }
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This course already has the 30-day practice.");
        }
        List<String> made = new ArrayList<>(), notes = new ArrayList<>();
        TestSeries series = builder.saveSeries(null, new TestBuilder.SeriesInput(courseId, null, SERIES_TITLE,
                "Practice on the course datasets: customers and orders, messy data, an A/B test, house rent and telecom churn.",
                "30-day data", null, "MEDIUM", "DRAFT"), by);

        String quiz = theoryQuiz(courseId, series, by, notes);
        if (quiz != null) made.add(quiz);

        Runner.Health health = runner.health();
        if (!health.configured() || !health.reachable()) {
            notes.add("The SQL labs and projects were not added because the code runner is not available. Add the pack again when it is.");
        } else {
            if (health.sql()) {
                String a = shopLab(courseId, series, by, notes);
                if (a != null) made.add(a);
                String b = cleaningLab(courseId, series, by, notes);
                if (b != null) made.add(b);
            } else {
                notes.add("The SQL labs were not added: the lab database is not available.");
            }
            if (health.ds()) {
                String r = rentProject(courseId, series, by, notes);
                if (r != null) made.add(r);
                String c = churnProject(courseId, series, by, notes);
                if (c != null) made.add(c);
            } else {
                notes.add("The two projects were not added: the notebook environment is not available.");
            }
        }
        notes.forEach(n -> log.warn("30-day pack, course {}: {}", courseId, n));
        made.addAll(notes);
        return made;
    }

    private String theoryQuiz(String courseId, TestSeries series, String by, List<String> notes) {
        List<Question> qs = List.of(
                theory(courseId, "SINGLE_CHOICE", "30-day: always \"No\"", "Model evaluation",
                        choice("In the telecom churn data, about 78 of every 100 customers stayed. A model that answers \"will not leave\" for everybody gets what accuracy?",
                                "About 22%", "About 50%", "About 78%", "100%"),
                        answer(List.of("c"), "It is right for every customer who stayed, about 78%, and wrong for every customer who left. A high accuracy can hide a useless model.",
                                "How many customers is \"will not leave\" the right answer for?"), 2.0, by),
                theory(courseId, "SINGLE_CHOICE", "30-day: a fairer score", "Model evaluation",
                        choice("You want to know how well a model finds the customers who will leave, when leavers are few. Which score tells you most?",
                                "Accuracy", "F1 score for the \"leave\" class", "The number of rows in the data", "The time the model took to train"),
                        answer(List.of("b"), "F1 combines precision and recall for the class you care about, so a model that never says \"leave\" scores 0.", null), 2.0, by),
                theory(courseId, "MULTIPLE_CHOICE", "30-day: what makes data messy", "Data cleaning",
                        choice("Which of these are data-quality problems you should fix before analysing an orders file?",
                                "The same order appearing twice", "\"Clothing\", \"CLOTHING\" and \" clothing \" all used for one category",
                                "Prices written as \u20B91,499 in a number column", "The file having more than 300 rows", "A quantity of -2"),
                        answer(List.of("a", "b", "c", "e"), "Duplicates, inconsistent spelling, numbers stored as text and impossible values all distort results. Having many rows is not a problem.",
                                "One of the five is simply a fact about the file's size."), 4.0, by),
                builder.saveQuestion(null, new TestBuilder.QuestionInput(courseId, "NUMERIC", "30-day: conversion rate", "30-day data", "A/B testing", TAG, "EASY", "ACTIVE",
                        new Paper.Body("In an A/B test, version A was shown to 2,000 visitors and 221 of them bought. What is A's conversion rate, in percent?",
                                null, null, null, "%", null),
                        new Paper.Key(null, 11.05, 0.06, null, null, "221 \u00F7 2,000 = 0.1105, which is 11.05%.", "Buyers divided by visitors, times 100.", null), 2.0), by),
                theory(courseId, "SINGLE_CHOICE", "30-day: LEFT JOIN", "SQL joins",
                        choice("customers LEFT JOIN orders: which customers appear in the result?",
                                "Only customers who have at least one order", "Every customer, with empty order columns for those who never ordered",
                                "Only customers who never ordered", "Every order, even one with no customer"),
                        answer(List.of("b"), "A LEFT JOIN keeps every row of the left table. Where there is no match, the right table's columns are NULL.", null), 2.0, by),
                theory(courseId, "SINGLE_CHOICE", "30-day: rent is a number", "Machine learning",
                        choice("Predicting the monthly rent of a flat from its area, locality and age is what kind of problem?",
                                "Classification", "Regression", "Clustering", "Sorting"),
                        answer(List.of("b"), "The answer is a number on a continuous scale, so it is regression. Predicting yes/no, such as churn, is classification.", null), 2.0, by),
                builder.saveQuestion(null, new TestBuilder.QuestionInput(courseId, "SHORT_ANSWER", "30-day: filter the groups", "30-day data", "SQL group by", TAG, "EASY", "ACTIVE",
                        new Paper.Body("Which SQL keyword filters groups after GROUP BY, for example to keep only customers with 10 or more orders?", null, null, null, null, null),
                        new Paper.Key(null, null, null, List.of("having", "having clause"), false, "WHERE filters rows before grouping; HAVING filters the groups afterwards.",
                                "It is not WHERE.", null), 2.0), by));
        List<Paper.Item> items = new ArrayList<>();
        for (Question q : qs) items.add(new Paper.Item(q.getId(), q.getDefaultMarks(), 0.0, "MULTIPLE_CHOICE".equals(q.getType()) ? "PROPORTIONAL" : null));
        return publish(series, "Check: data basics", "TOPIC_QUIZ", 15, config("Accuracy and F1, messy data, conversion rate, joins, regression and classification.", items), by, notes);
    }

    /** customers, orders and employees, exactly as in the course's practice_dataset.sql. */
    private String shopLab(String courseId, TestSeries series, String by, List<String> notes) {
        List<Paper.Fixture> data = shopData();
        List<Paper.Item> items = new ArrayList<>();
        add(items, sql(courseId, by, data, "30-day SQL: customers in Parbhani", "SQL where", "EASY", 4,
                "Show the customer_name and age of every customer whose city is Parbhani.",
                "select customer_name, age from customers where city = 'Parbhani'", false, 2,
                "WHERE keeps only the rows that match: where city = 'Parbhani'.", "Text values go in single quotes.", notes));
        add(items, sql(courseId, by, data, "30-day SQL: revenue by category", "SQL group by", "EASY", 4,
                "For each category in orders, show the category and the total of sales_amount in a column called revenue.",
                "select category, sum(sales_amount) as revenue from orders group by category", false, 2,
                "GROUP BY category makes one row per category, and SUM adds up the sales in each.", "One row per category: which clause does that?", notes));
        add(items, sql(courseId, by, data, "30-day SQL: busy customers", "SQL having", "MEDIUM", 6,
                "Show customer_name and the number of orders, in a column called orders, for customers who have 10 or more orders.",
                "select c.customer_name, count(*) as orders from customers c join orders o on o.customer_id = c.customer_id group by c.customer_id, c.customer_name having count(*) >= 10", false, 2,
                "Join the two tables, group by customer, and use HAVING to keep the groups with 10 or more rows.", "WHERE cannot see a count. Which keyword can?", notes));
        add(items, sql(courseId, by, data, "30-day SQL: never ordered", "SQL joins", "MEDIUM", 6,
                "Show the customer_name and city of customers who have never placed an order.",
                "select c.customer_name, c.city from customers c left join orders o on o.customer_id = c.customer_id where o.order_id is null", false, 2,
                "A LEFT JOIN keeps customers without orders; for them the order columns are NULL. NOT EXISTS works as well.", "Keep every customer, then look for the ones with nothing on the orders side.", notes));
        add(items, sql(courseId, by, data, "30-day SQL: returned card orders", "SQL order by", "EASY", 5,
                "Show order_id, product and sales_amount for orders paid by Card that were returned (returned is 'Yes'). "
                        + "Put the largest sales_amount first; if two are equal, the smaller order_id first.",
                "select order_id, product, sales_amount from orders where payment_mode = 'Card' and returned = 'Yes' order by sales_amount desc, order_id", true, 2,
                "Two conditions joined with AND, then ORDER BY sales_amount DESC, order_id.", "The order of rows is checked in this question.", notes));
        add(items, sql(courseId, by, data, "30-day SQL: who reports to whom", "SQL self join", "MEDIUM", 6,
                "Show every employee's emp_name and their manager's name in a column called manager. An employee with no manager still appears, with an empty manager.",
                "select e.emp_name, m.emp_name as manager from employees e left join employees m on m.emp_id = e.manager_id", false, 2,
                "Join employees to itself: one copy is the employee, the other the manager. LEFT JOIN keeps the person at the top.", "The manager is also a row in employees.", notes));
        add(items, sql(courseId, by, data, "30-day SQL: paid more than the manager", "SQL self join", "MEDIUM", 6,
                "Show emp_name, salary and the manager's salary (as manager_salary) for employees who earn more than their own manager.",
                "select e.emp_name, e.salary, m.salary as manager_salary from employees e join employees m on m.emp_id = e.manager_id where e.salary > m.salary", false, 2,
                "The same self join, with the comparison e.salary > m.salary.", null, notes));
        add(items, sql(courseId, by, data, "30-day SQL: above the department average", "SQL subqueries", "HARD", 8,
                "Show emp_name, department and salary for employees who earn more than the average salary of their own department.",
                "select emp_name, department, salary from employees e where salary > (select avg(salary) from employees d where d.department = e.department)", false, 2,
                "A subquery that works out the average for the same department, or AVG(salary) OVER (PARTITION BY department) in a subquery.", "The average must be per department, not for the whole company.", notes));
        add(items, sql(courseId, by, data, "30-day SQL: repeated email addresses", "SQL having", "MEDIUM", 5,
                "Some customers share an email address. Show each email that is used by more than one customer, with the number of customers in a column called customers.",
                "select email, count(*) as customers from customers group by email having count(*) > 1", false, 2,
                "GROUP BY email, then HAVING COUNT(*) > 1. This is the standard way to find duplicates.", null, notes));
        add(items, sql(courseId, by, data, "30-day SQL: best product in each category", "SQL window functions", "HARD", 10,
                "For each category, show the category, the product with the highest total sales_amount, and that total in a column called revenue.",
                "select category, product, revenue from (select category, product, sum(sales_amount) as revenue, rank() over (partition by category order by sum(sales_amount) desc) as r from orders group by category, product) t where r = 1", false, 2,
                "Total per category and product first, then RANK() OVER (PARTITION BY category ORDER BY revenue DESC) and keep rank 1.", "First get one row per category and product.", notes));
        if (items.isEmpty()) return null;
        return publish(series, "SQL lab 1: customers, orders and employees", "SQL_LAB", 90,
                config("WHERE, GROUP BY, HAVING, joins, self joins, subqueries and window functions on the course's practice database.", items), by, notes);
    }

    private static void add(List<Paper.Item> items, Paper.Item item) {
        if (item != null) items.add(item);
    }

    private static String quote(String v) {
        return v == null || v.isEmpty() ? "NULL" : "'" + v.replace("'", "''") + "'";
    }

    private static String number(String v) {
        return v == null || v.isBlank() ? "NULL" : v.trim();
    }

    /** orders_messy.csv and ab_test.csv as tables. The mess is kept exactly: cleaning it is the exercise. */
    private String cleaningLab(String courseId, TestSeries series, String by, List<String> notes) {
        List<Paper.Fixture> data = analysisData();
        List<Paper.Item> items = new ArrayList<>();
        add(items, sql(courseId, by, data, "30-day cleaning: repeated orders", "Data cleaning", "EASY", 4,
                "The table orders_messy has some orders entered twice. Show each order_id that appears more than once, with the number of times in a column called times.",
                "select order_id, count(*) as times from orders_messy group by order_id having count(*) > 1", false, 2,
                "GROUP BY order_id and keep the groups with more than one row.", null, notes));
        add(items, sql(courseId, by, data, "30-day cleaning: one spelling per category", "Data cleaning", "MEDIUM", 6,
                "In orders_messy the category is written in many ways (\"Clothing\", \"CLOTHING\", \" clothing \"). Show each category cleaned up, "
                        + "with no spaces around it and only the first letter capital, and the number of rows for it in a column called rows.",
                "select initcap(trim(category)) as category, count(*) as rows from orders_messy group by initcap(trim(category))", false, 2,
                "TRIM removes the spaces and INITCAP fixes the capitals. Group by the cleaned value, not the original.", "Two functions: one for the spaces, one for the capitals.", notes));
        add(items, sql(courseId, by, data, "30-day cleaning: prices as numbers", "Data cleaning", "MEDIUM", 6,
                "unit_price is text, and some values look like \u20B91,499. For the rows whose unit_price starts with \u20B9, show order_id and the price as a number in a column called price.",
                "select order_id, replace(replace(unit_price, '\u20B9', ''), ',', '')::numeric as price from orders_messy where unit_price like '\u20B9%'", false, 2,
                "REPLACE takes out the \u20B9 sign and the commas; then the text can be cast to a number.", "Remove two things from the text, then cast it.", notes));
        add(items, sql(courseId, by, data, "30-day cleaning: impossible quantities", "Data cleaning", "EASY", 4,
                "Show order_id and quantity for the rows of orders_messy where the quantity is missing or below zero.",
                "select order_id, quantity from orders_messy where quantity is null or quantity < 0", false, 2,
                "A missing value is found with IS NULL, never with = NULL.", "Missing is not the same as zero.", notes));
        add(items, sql(courseId, by, data, "30-day cleaning: one date format", "Data cleaning", "HARD", 8,
                "order_date is text in two formats: 2025-07-26 and 26/07/2025 (day/month/year). Show order_id and the order date as a real date, in a column called order_day, for every row.",
                "select order_id, case when order_date like '%/%' then to_date(order_date, 'DD/MM/YYYY') else order_date::date end as order_day from orders_messy", false, 2,
                "CASE picks the format: TO_DATE(order_date, 'DD/MM/YYYY') for the ones with slashes, a plain cast for the rest.", "The two formats need two different conversions.", notes));
        add(items, sql(courseId, by, data, "30-day A/B: conversion by group", "A/B testing", "MEDIUM", 6,
                "The table ab_test has one row per visitor: test_group is A or B, and converted is 1 if they bought. For each test_group show the number of visitors (visitors), "
                        + "the number who bought (conversions), and the conversion rate in percent (rate). Do not round.",
                "select test_group, count(*) as visitors, sum(converted) as conversions, 100.0 * sum(converted) / count(*) as rate from ab_test group by test_group", false, 2,
                "COUNT(*) is the visitors, SUM(converted) the buyers. Multiply by 100.0, not 100, so the division is not done in whole numbers.",
                "If your rate is 0, you divided two whole numbers.", notes));
        add(items, sql(courseId, by, data, "30-day A/B: by device", "A/B testing", "MEDIUM", 6,
                "Does B win on both kinds of device? For each device and test_group show device, test_group and the conversion rate in percent (rate).",
                "select device, test_group, 100.0 * sum(converted) / count(*) as rate from ab_test group by device, test_group", false, 2,
                "The same calculation, grouped by two columns.", null, notes));
        add(items, sql(courseId, by, data, "30-day A/B: what buyers spend", "A/B testing", "MEDIUM", 5,
                "Among visitors who bought (converted is 1), show each test_group and the average order_value in a column called average_order.",
                "select test_group, avg(order_value) as average_order from ab_test where converted = 1 group by test_group", false, 2,
                "Filter to the buyers first with WHERE, then average. Including the non-buyers' zeros would give a different, much lower number.", "Visitors who did not buy have an order value of 0.", notes));
        if (items.isEmpty()) return null;
        return publish(series, "SQL lab 2: clean messy orders, read an A/B test", "SQL_LAB", 90,
                config("Finding duplicates, fixing text, numbers and dates, and measuring an A/B test.", items), by, notes);
    }

    private String rentProject(String courseId, TestSeries series, String by, List<String> notes) {
        Dataset d = datasets.create(new Datasets.Input(courseId, "30-day: house rent in Pune", "500 flats in four Pune localities. Predict the monthly rent.",
                "regression", "rent", "house_id", List.of(
                new Datasets.Field("house_id", "Row id. Use it in your predictions.", null),
                new Datasets.Field("locality", "Hadapsar, Wakad, Kothrud or Baner", null),
                new Datasets.Field("bhk", "Bedrooms", "rooms"),
                new Datasets.Field("area_sqft", "Carpet area", "sq ft"),
                new Datasets.Field("building_age", "Age of the building", "years"),
                new Datasets.Field("furnishing", "Unfurnished, Semi or Full", null),
                new Datasets.Field("rent", "Monthly rent. This is what you predict.", "\u20B9")),
                read("house_rent.csv"), 0.25, 42), by);
        Question q = builder.saveQuestion(null, new TestBuilder.QuestionInput(courseId, "DATA_SCIENCE", "30-day project: predict house rent", "30-day data",
                "Regression", TAG, "MEDIUM", "ACTIVE",
                new Paper.Body("Build a model that predicts the monthly rent of a flat. The training data is in df and the flats to predict are in test. "
                        + "Finish with a table called predictions that has two columns: house_id and rent. "
                        + "You are scored on R\u00B2 on flats you have not seen: the starter model uses only the area, so use the other columns to beat it.",
                        null, null, null, null, null, null, null,
                        new Paper.DsSpec(d.getId(), "rent", "house_id", "regression", "r2", true, true, List.of(
                                "# The training data is already loaded as df, and the flats to predict as test.\ndf.head()",
                                "# How does rent change with locality and furnishing?\ndf.groupby(['locality', 'furnishing'])['rent'].mean().round(0).unstack()",
                                "# A first model: rent from the area alone. Beat it by also using locality, bhk, furnishing and building_age.\n"
                                        + "from sklearn.linear_model import LinearRegression\n"
                                        + "model = LinearRegression().fit(df[['area_sqft']], df['rent'])\n"
                                        + "predictions = pd.DataFrame({'house_id': test['house_id'], 'rent': model.predict(test[['area_sqft']])})\n"
                                        + "predictions.head()"), 10)),
                new Paper.Key(null, null, null, null, null,
                        "Area alone explains a good part of the rent. Turning locality and furnishing into columns with pd.get_dummies (or a OneHotEncoder) and adding bhk and building_age lifts a plain linear regression to an R\u00B2 of about 0.9.",
                        "locality and furnishing are words. A model needs them as numbers: try pd.get_dummies.", null, null, null, new Paper.DsKey(0.55, 0.85, true)), 20.0), by);
        Question checked = builder.verify(q.getId());
        if (checked.getVerifiedVersion() == null) {
            notes.add("The house rent project was left out: " + checked.getVerifyNote());
            return null;
        }
        return publish(series, "Project: predict house rent", "DATA_SCIENCE_PROJECT", 120,
                config("Regression with scikit-learn: features, encoding categories, R\u00B2.", List.of(new Paper.Item(q.getId(), 20.0, 0.0, null))), by, notes);
    }

    private String churnProject(String courseId, TestSeries series, String by, List<String> notes) {
        Dataset d = datasets.create(new Datasets.Input(courseId, "30-day: telecom churn", "1,000 telecom customers. Predict who will leave.",
                "classification", "churn", "customer_id", List.of(
                new Datasets.Field("customer_id", "Row id. Use it in your predictions.", null),
                new Datasets.Field("tenure_months", "How long they have been a customer", "months"),
                new Datasets.Field("contract", "Monthly, One year or Two year", null),
                new Datasets.Field("monthly_charge", "Monthly bill", "\u20B9"),
                new Datasets.Field("support_calls", "Calls to customer support", "calls"),
                new Datasets.Field("data_gb", "Data used in a month. A few are missing.", "GB"),
                new Datasets.Field("payment_method", "UPI AutoPay, Card or Cash", null),
                new Datasets.Field("churn", "Yes if the customer left, No if they stayed. This is what you predict.", null)),
                read("telecom_churn.csv"), 0.25, 42), by);
        Question q = builder.saveQuestion(null, new TestBuilder.QuestionInput(courseId, "DATA_SCIENCE", "30-day project: who will leave?", "30-day data",
                "Classification", TAG, "HARD", "ACTIVE",
                new Paper.Body("Build a model that predicts which telecom customers will leave. The training data is in df and the customers to predict are in test. "
                        + "Finish with a table called predictions that has two columns: customer_id and churn, where churn is Yes or No. "
                        + "Only about 1 customer in 5 leaves, so you are scored on the F1 score for \"Yes\", not on accuracy: a model that says No for everyone scores 0.",
                        null, null, null, null, null, null, null,
                        new Paper.DsSpec(d.getId(), "churn", "customer_id", "classification", "f1", true, true, List.of(
                                "# The training data is already loaded as df, and the customers to predict as test.\ndf.head()",
                                "# How many leave? And does the contract matter?\nprint(df['churn'].value_counts(normalize=True).round(2))\ndf.groupby('contract')['churn'].apply(lambda s: (s == 'Yes').mean()).round(2)",
                                "# A first rule, no model: anyone who called support 3 or more times will leave. Beat it with a model.\n"
                                        + "predictions = pd.DataFrame({'customer_id': test['customer_id'], 'churn': np.where(test['support_calls'] >= 3, 'Yes', 'No')})\n"
                                        + "predictions['churn'].value_counts()"), 10)),
                new Paper.Key(null, null, null, null, null,
                        "Contract type and tenure carry most of the signal. Fill the missing data_gb values, encode the text columns, and tell the model the classes are unequal (class_weight='balanced'), or it will rarely say Yes.",
                        "If your model almost never predicts Yes, look up class_weight='balanced'.", null, null, null, new Paper.DsKey(0.35, 0.52, true)), 20.0), by);
        Question checked = builder.verify(q.getId());
        if (checked.getVerifiedVersion() == null) {
            notes.add("The churn project was left out: " + checked.getVerifyNote());
            return null;
        }
        return publish(series, "Project: who will leave? (telecom churn)", "DATA_SCIENCE_PROJECT", 120,
                config("Classification with unequal classes: encoding, missing values, F1.", List.of(new Paper.Item(q.getId(), 20.0, 0.0, null))), by, notes);
    }
}
