package com.devanshedutech.portal;

import com.devanshedutech.model.Course;
import com.devanshedutech.model.Lead;
import com.devanshedutech.model.Role;
import com.devanshedutech.model.User;
import com.devanshedutech.model.crm.Stage;
import com.devanshedutech.portal.model.Assessment;
import com.devanshedutech.portal.model.Paper;
import com.devanshedutech.portal.model.Question;
import com.devanshedutech.portal.model.TestSeries;
import com.devanshedutech.portal.service.StudentAccounts;
import com.devanshedutech.portal.service.TestBuilder;
import com.devanshedutech.repository.CourseRepository;
import com.devanshedutech.repository.LeadRepository;
import com.devanshedutech.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The portal through its real HTTP surface: sign-in, the security chain, and what reaches the browser. */
@SpringBootTest(properties = "app.portal.enabled=true")
@AutoConfigureMockMvc
class PortalHttpTest {

    @Autowired MockMvc mvc;
    @Autowired UserRepository users;
    @Autowired LeadRepository leads;
    @Autowired CourseRepository courses;
    @Autowired StudentAccounts accounts;
    @Autowired TestBuilder builder;

    Course course;
    User admin;
    String mobile;
    String password;
    Assessment test;
    Question question;

    @BeforeEach
    void setUp() {
        String id = UUID.randomUUID().toString();
        course = courses.save(Course.builder().id(id).name("Java " + id.substring(0, 6)).slug("j-" + id).build());
        admin = User.builder().id(UUID.randomUUID().toString()).email(UUID.randomUUID() + "@admin.test")
                .displayName("Admin").active(true).build();
        admin.setRole(Role.ADMIN);
        users.save(admin);

        mobile = "98" + String.format("%08d", Math.abs(System.nanoTime() % 100000000L));
        Lead lead = leads.save(Lead.builder().id(UUID.randomUUID().toString()).fullName("Gauri Patil")
                .mobileNumber(mobile).stage(Stage.ENROLLED).courseId(course.getId()).build());
        StudentAccounts.Created created = accounts.createFromLead(lead.getId(), null, admin.getId());
        password = created.oneTimePassword();
        accounts.enrol(created.user().getId(), course.getId(), null, "PAID", "ACTIVE", null, admin.getId());

        question = builder.saveQuestion(null, new TestBuilder.QuestionInput(course.getId(), "SINGLE_CHOICE", "JVM", null, "Basics",
                null, "EASY", "ACTIVE",
                new Paper.Body("What runs bytecode?", List.of(new Paper.Option("a", "JVM"), new Paper.Option("b", "JDK")), null, null, null, null),
                new Paper.Key(List.of("a"), null, null, null, null, "SECRET-EXPLANATION", null, null), 4.0), admin.getId());
        TestSeries series = builder.saveSeries(null, new TestBuilder.SeriesInput(course.getId(), null, "Core Java", null, null, null, null, "DRAFT"), admin.getId());
        Paper.Config config = new Paper.Config("Basics", "None", null, 40.0, "FIRST", false, false, 3, false, true, true,
                List.of(new Paper.Section("s1", "A", null, true, List.of(new Paper.Item(question.getId(), 4.0, 1.0, null)))));
        test = builder.publish(builder.saveTest(null, new TestBuilder.TestInput(series.getId(), "Java quiz", "TOPIC_QUIZ", "STANDARD",
                null, Instant.now().plusSeconds(3600), 600, 1, null, 1.0, true, false, config), admin.getId()).getId());
    }

    private jakarta.servlet.http.Cookie signIn() throws Exception {
        MvcResult result = mvc.perform(post("/api/auth/student/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"identifier\":\"" + mobile + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Gauri Patil"))
                .andExpect(jsonPath("$.mustChangePassword").value(true))
                .andReturn();
        // Sessions live in the database; the browser holds only this cookie.
        jakarta.servlet.http.Cookie cookie = result.getResponse().getCookie("SESSION");
        assertNotNull(cookie, "sign-in must set the session cookie");
        return cookie;
    }

    @Test
    @DisplayName("nothing in the portal answers without a sign-in")
    void requiresSignIn() throws Exception {
        mvc.perform(get("/api/portal/dashboard")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/portal/admin/overview")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/public/portal/status")).andExpect(status().isOk()).andExpect(jsonPath("$.enabled").value(true));
    }

    @Test
    @DisplayName("a wrong password, an unknown number and a staff account all get the same refusal")
    void loginRefusals() throws Exception {
        String refused = "That mobile number or password is not right.";
        for (String body : List.of(
                "{\"identifier\":\"" + mobile + "\",\"password\":\"not-the-password\"}",
                "{\"identifier\":\"9000000001\",\"password\":\"whatever-it-is\"}",
                "{\"identifier\":\"" + admin.getEmail() + "\",\"password\":\"whatever-it-is\"}")) {
            MvcResult r = mvc.perform(post("/api/auth/student/login").contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isUnauthorized()).andReturn();
            assertEquals(refused, r.getResponse().getContentAsString());
        }
    }

    @Test
    @DisplayName("a student signs in with a mobile number and sits a test; the browser never receives the key")
    void studentJourneyOverHttp() throws Exception {
        jakarta.servlet.http.Cookie session = signIn();

        mvc.perform(get("/api/portal/dashboard").cookie(session)).andExpect(status().isOk())
                .andExpect(jsonPath("$.courses[0].courseId").value(course.getId()))
                .andExpect(jsonPath("$.next.id").value(test.getId()));
        // Staff endpoints are closed to a student.
        mvc.perform(get("/api/portal/admin/overview").cookie(session)).andExpect(status().isForbidden());
        mvc.perform(get("/api/portal/admin/attempts/anything").cookie(session)).andExpect(status().isForbidden());
        mvc.perform(get("/api/leads").cookie(session)).andExpect(status().isForbidden());

        MvcResult started = mvc.perform(post("/api/portal/tests/" + test.getId() + "/attempts").cookie(session).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.lease").isNotEmpty()).andReturn();
        String paper = started.getResponse().getContentAsString();
        assertFalse(paper.contains("SECRET-EXPLANATION"));
        assertFalse(paper.contains("\"correct\""));
        assertFalse(paper.contains("keySnapshot"));
        String attemptId = com.jayway.jsonpath.JsonPath.read(paper, "$.attemptId");
        String lease = com.jayway.jsonpath.JsonPath.read(paper, "$.lease");

        // Without the lease, or without the CSRF token, a write is refused.
        String save = "{\"items\":[{\"questionId\":\"" + question.getId() + "\",\"revision\":1,\"response\":{\"selected\":[\"a\"]},\"flagged\":false}]}";
        mvc.perform(put("/api/portal/attempts/" + attemptId + "/answers").cookie(session).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(save))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SESSION_CONFLICT"));
        mvc.perform(put("/api/portal/attempts/" + attemptId + "/answers").cookie(session).header("X-Attempt-Lease", lease)
                        .contentType(MediaType.APPLICATION_JSON).content(save))
                .andExpect(status().isForbidden());
        mvc.perform(put("/api/portal/attempts/" + attemptId + "/answers").cookie(session).with(csrf()).header("X-Attempt-Lease", lease)
                        .contentType(MediaType.APPLICATION_JSON).content(save))
                .andExpect(status().isOk()).andExpect(jsonPath("$.saved[0].accepted").value(true));

        // Opening it in a second tab is refused with a code the page can act on.
        mvc.perform(post("/api/portal/tests/" + test.getId() + "/attempts").cookie(session).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ACTIVE_ELSEWHERE"));

        MvcResult receipt = mvc.perform(post("/api/portal/attempts/" + attemptId + "/submit").cookie(session).with(csrf())
                        .header("X-Attempt-Lease", lease))
                .andExpect(status().isOk()).andExpect(jsonPath("$.receiptId").isNotEmpty())
                .andExpect(jsonPath("$.resultsReleased").value(false)).andReturn();
        String receiptId = com.jayway.jsonpath.JsonPath.read(receipt.getResponse().getContentAsString(), "$.receiptId");
        // A retry of the submit returns the same receipt.
        mvc.perform(post("/api/portal/attempts/" + attemptId + "/submit").cookie(session).with(csrf()).header("X-Attempt-Lease", lease))
                .andExpect(status().isOk()).andExpect(jsonPath("$.receiptId").value(receiptId));

        // Until release the result holds no score and no answers.
        MvcResult held = mvc.perform(get("/api/portal/attempts/" + attemptId + "/result").cookie(session))
                .andExpect(status().isOk()).andExpect(jsonPath("$.released").value(false)).andReturn();
        assertFalse(held.getResponse().getContentAsString().contains("SECRET-EXPLANATION"));
        assertFalse(held.getResponse().getContentAsString().contains("\"score\""));
    }

    @Test
    @DisplayName("staff run the test from their side and cannot use the student endpoints")
    void staffSide() throws Exception {
        var asAdmin = user(admin.getEmail());
        mvc.perform(get("/api/portal/admin/overview").with(asAdmin)).andExpect(status().isOk())
                .andExpect(jsonPath("$.canManage").value(true));
        mvc.perform(get("/api/portal/admin/tests/" + test.getId()).with(asAdmin)).andExpect(status().isOk())
                .andExpect(jsonPath("$.problems").isEmpty());
        // Preview as student: the paper, and still no key.
        MvcResult preview = mvc.perform(get("/api/portal/admin/tests/" + test.getId() + "/preview").with(asAdmin))
                .andExpect(status().isOk()).andReturn();
        assertFalse(preview.getResponse().getContentAsString().contains("SECRET-EXPLANATION"));
        mvc.perform(get("/api/portal/dashboard").with(asAdmin)).andExpect(status().isForbidden());

        // A counsellor has no part in assessments.
        User counsellor = User.builder().id(UUID.randomUUID().toString()).email(UUID.randomUUID() + "@c.test").active(true).build();
        counsellor.setRole(Role.SALES_EXECUTIVE);
        users.save(counsellor);
        mvc.perform(get("/api/portal/admin/overview").with(user(counsellor.getEmail()))).andExpect(status().isForbidden());
        mvc.perform(post("/api/portal/admin/tests/" + test.getId() + "/close").with(user(counsellor.getEmail())).with(csrf()))
                .andExpect(status().isForbidden());
    }
}
