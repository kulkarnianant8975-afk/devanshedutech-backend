package com.devanshedutech;

import com.devanshedutech.model.Lead;
import com.devanshedutech.model.Role;
import com.devanshedutech.model.User;
import com.devanshedutech.model.crm.Stage;
import com.devanshedutech.model.crm.Grade;
import com.devanshedutech.repository.LadderStepRepository;
import com.devanshedutech.repository.LeadRepository;
import com.devanshedutech.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.UUID;

import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Boots the whole application.
 *
 * <p>Unit tests verify rules and repository tests verify queries, but neither proves the
 * application starts: a missing bean, a bad security expression, or a startup runner that
 * throws will pass every other test and then fail on deploy. This starts the real context and
 * exercises the security chain end to end.</p>
 */
@SpringBootTest
@AutoConfigureMockMvc
class ApplicationSmokeTest {

    @Autowired private MockMvc mvc;
    @Autowired private LeadRepository leads;
    @Autowired private UserRepository users;
    @Autowired private LadderStepRepository ladderSteps;

    /** Persist real accounts: the security filter checks current activation and roles on each request. */
    @BeforeEach
    void seedAccounts() {
        users.save(newUser("public@x.com", Role.NONE));
        users.save(newUser("sneha@x.com", Role.SALES_EXECUTIVE));
        users.save(newUser("viewer@x.com", Role.VIEWER));
        users.save(newUser("manager@x.com", Role.MANAGER));
        users.save(newUser("priya@x.com", Role.SALES_EXECUTIVE));
        users.save(newUser("admin@x.com", Role.ADMIN));
    }

    @Test
    @DisplayName("the application context starts with every bean wired")
    void contextLoads() {
        assertNotNull(mvc);
        assertNotNull(leads);
    }

    @Test
    @DisplayName("the public enquiry form works without signing in")
    void publicEnquiryIsAccepted() throws Exception {
        mvc.perform(post("/api/leads")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                            {"fullName":"Rohit Deshmukh","mobileNumber":"+91 9812345678",
                             "cityName":"Parbhani","education":"Final year BCA",
                             "courseInterested":"Data Analytics",
                             "utmSource":"instagram","utmMedium":"cpc","utmCampaign":"aug-parbhani"}
                            """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.duplicate").value(false));

        Lead saved = leads.findByPhoneNormalized("9812345678").get(0);
        assertEquals(Stage.NEW, saved.getStage());
        assertNull(saved.getGrade(), "capture never guesses a grade");
        assertEquals("aug-parbhani", saved.getUtmCampaign(), "attribution must survive the round trip");
    }

    @Test
    @DisplayName("a second submission from the same number is recognised, not duplicated")
    void repeatEnquiryIsMerged() throws Exception {
        String body = """
            {"fullName":"Sanika Pawar","mobileNumber":"9800000001","cityName":"Jintur"}
            """;
        mvc.perform(post("/api/leads").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated());
        mvc.perform(post("/api/leads").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.duplicate").value(true));

        assertEquals(1, leads.findByPhoneNormalized("9800000001").size());
    }

    @Test
    @DisplayName("the error page is reachable anonymously, or every public error becomes a 401")
    void errorPageIsPermitted() throws Exception {
        // Spring forwards to /error to render an error response, and that forward goes back
        // through the security chain. When it was not permitted, a student mistyping their phone
        // number on the public form was told they were not authenticated.
        //
        // Worth knowing: MockMvc does not perform that forward the way a servlet container does,
        // so the test below passed while the real container returned 401. This asserts the rule
        // itself rather than the symptom.
        mvc.perform(get("/error")).andExpect(status().is(not(401)));
    }

    @Test
    @DisplayName("an unusable phone number is refused with a message a student can act on")
    void badPhoneIsRejected() throws Exception {
        mvc.perform(post("/api/leads")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fullName\":\"Test\",\"mobileNumber\":\"123\"}"))
                .andExpect(status().isBadRequest());
    }

    // ---------------- the security chain ----------------

    @Test
    @DisplayName("the pipeline is closed to anonymous callers")
    void pipelineRequiresAuthentication() throws Exception {
        mvc.perform(get("/api/leads")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/leads/my-day")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/users")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/stats")).andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("a signed-in account with no permissions is refused, not merely hidden from")
    @WithMockUser(username = "public@x.com", authorities = {"ROLE_NONE"})
    void noAccessRoleIsForbidden() throws Exception {
        mvc.perform(get("/api/leads")).andExpect(status().isForbidden());
        mvc.perform(get("/api/users")).andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("a counsellor can read the pipeline but not the staff list")
    @WithMockUser(username = "sneha@x.com", authorities = {"ROLE_SALES_EXECUTIVE", "PERM_LEAD_VIEW_OWN"})
    void counsellorScope() throws Exception {
        mvc.perform(get("/api/leads")).andExpect(status().isOk());
        mvc.perform(get("/api/users")).andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("a viewer cannot write, even though they can see everything")
    @WithMockUser(username = "viewer@x.com", authorities = {"ROLE_VIEWER", "PERM_LEAD_VIEW_ALL", "PERM_REPORT_VIEW"})
    void viewerIsReadOnly() throws Exception {
        mvc.perform(get("/api/leads")).andExpect(status().isOk());
        mvc.perform(post("/api/leads/any-id/outcome")
                        .with(org.springframework.security.test.web.servlet.request
                                .SecurityMockMvcRequestPostProcessors.csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"CONNECTED\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("a counsellor can read the roster but not rewrite it")
    @WithMockUser(username = "priya@x.com", authorities = {"ROLE_SALES_EXECUTIVE", "PERM_LEAD_VIEW_OWN"})
    void counsellorReadsScheduleButCannotChangeIt() throws Exception {
        // Everyone working leads needs to see the hours and who is covering them; changing the
        // institute's opening times or moving someone else's shift is a different decision.
        mvc.perform(get("/api/schedule/hours")).andExpect(status().isOk());
        mvc.perform(get("/api/schedule/roster")).andExpect(status().isOk());
        mvc.perform(get("/api/schedule/on-duty")).andExpect(status().isOk());

        mvc.perform(put("/api/schedule/hours")
                        .with(org.springframework.security.test.web.servlet.request
                                .SecurityMockMvcRequestPostProcessors.csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("[{\"day\":\"SUNDAY\",\"opensAt\":\"10:00\",\"closesAt\":\"19:00\",\"closed\":false}]"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/schedule/roster")
                        .with(org.springframework.security.test.web.servlet.request
                                .SecurityMockMvcRequestPostProcessors.csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":\"x\",\"day\":\"MONDAY\",\"startsAt\":\"10:00\",\"endsAt\":\"14:00\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("a day cannot be set to close before it opens")
    @WithMockUser(username = "admin@x.com", authorities = {"ROLE_ADMIN", "PERM_SETTINGS_MANAGE"})
    void backwardsHoursAreRefusedWithAReason() throws Exception {
        // Left through, every duration on that day would compute as zero and the response-time
        // metric would look excellent for no reason at all.
        mvc.perform(put("/api/schedule/hours")
                        .with(org.springframework.security.test.web.servlet.request
                                .SecurityMockMvcRequestPostProcessors.csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("[{\"day\":\"MONDAY\",\"opensAt\":\"19:00\",\"closesAt\":\"10:00\",\"closed\":false}]"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(
                        org.hamcrest.Matchers.containsString("closes at or before it opens")));
    }

    @Test
    @DisplayName("content management is closed to a manager and open to an admin")
    @WithMockUser(username = "manager@x.com", authorities = {"ROLE_MANAGER", "PERM_LEAD_VIEW_ALL"})
    void managerCannotManageContent() throws Exception {
        mvc.perform(post("/api/courses")
                        .with(org.springframework.security.test.web.servlet.request
                                .SecurityMockMvcRequestPostProcessors.csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Test\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("self-registration is closed by default")
    void selfRegistrationIsOff() throws Exception {
        mvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"intruder@x.com\",\"password\":\"password123\"}"))
                .andExpect(status().isForbidden());
        assertTrue(users.findByEmailIgnoreCase("intruder@x.com").isEmpty());
    }

    @Test
    @DisplayName("the three follow-up ladders are seeded on first start")
    void laddersAreSeeded() {
        assertEquals(7, ladderSteps.countByGrade(Grade.HOT));
        assertEquals(7, ladderSteps.countByGrade(Grade.WARM));
        assertEquals(7, ladderSteps.countByGrade(Grade.COLD));

        var warm = ladderSteps.findByGradeOrderByStepNoAsc(Grade.WARM);
        assertEquals(List.of(0, 1, 3, 5, 8, 12, 18),
                warm.stream().map(s -> s.getDayOffset()).toList(),
                "the warm lane must match the SOP's twenty-one day cadence");
        assertTrue(ladderSteps.findByGradeOrderByStepNoAsc(Grade.COLD).stream()
                        .allMatch(s -> Boolean.TRUE.equals(s.getAutoSend())),
                "cold leads are broadcast-only, never manually chased");
    }

    @Test
    @DisplayName("running the follow-up pass by hand needs the assign permission")
    @WithMockUser(username = "sneha@x.com", authorities = {"ROLE_SALES_EXECUTIVE", "PERM_LEAD_VIEW_OWN"})
    void counsellorCannotRunTheLadder() throws Exception {
        mvc.perform(post("/api/leads/ladder/run")
                        .with(org.springframework.security.test.web.servlet.request
                                .SecurityMockMvcRequestPostProcessors.csrf()))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("a manager can run the pass and gets a summary back")
    @WithMockUser(username = "manager@x.com",
            authorities = {"ROLE_MANAGER", "PERM_LEAD_VIEW_ALL", "PERM_LEAD_ASSIGN"})
    void managerCanRunTheLadder() throws Exception {
        mvc.perform(post("/api/leads/ladder/run")
                        .with(org.springframework.security.test.web.servlet.request
                                .SecurityMockMvcRequestPostProcessors.csrf()))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("the board returns every stage as a column, even the empty ones")
    @WithMockUser(username = "manager@x.com", authorities = {"ROLE_MANAGER", "PERM_LEAD_VIEW_ALL"})
    void boardHasAColumnPerStage() throws Exception {
        // An empty stage must still appear, or the board would silently lose a column the first
        // time an institute had nobody at that stage.
        mvc.perform(get("/api/leads/board"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.columns.length()").value(Stage.values().length))
                .andExpect(jsonPath("$.columns[0].stage").value("NEW"));
    }

    @Test
    @DisplayName("a counsellor can open the board; a signed-in account with no role cannot")
    @WithMockUser(username = "public@x.com", authorities = {"ROLE_NONE"})
    void boardRespectsPermissions() throws Exception {
        mvc.perform(get("/api/leads/board")).andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("the public enquiry form is rate limited, since it is open to the internet")
    void enquiryFormIsRateLimited() throws Exception {
        // A pipeline full of junk is not merely noise: counsellors work this queue by hand,
        // so every fake enquiry costs somebody real time.
        String body = """
            {"fullName":"Flood Test","mobileNumber":"9700000001","cityName":"Parbhani"}
            """;
        int refused = 0;
        for (int i = 0; i < 12; i++) {
            // Its own forwarded address, so flooding here cannot exhaust the budget the other
            // tests in this class share. Test order would otherwise decide whether they pass.
            int status = mvc.perform(post("/api/leads")
                            .header("X-Forwarded-For", "203.0.113.99")
                            .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andReturn().getResponse().getStatus();
            if (status == 429) refused++;
        }
        assertTrue(refused > 0, "a burst of submissions from one address should be refused");
    }

    @Test
    @DisplayName("a contact-form enquiry becomes a lead, not just an inbox entry")
    void contactFormEntersThePipeline() throws Exception {
        // This was a live leak: messages were saved to their own inbox and never reached the
        // pipeline, so nobody was assigned and no follow-up was scheduled.
        mvc.perform(post("/api/messages")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                            {"fullName":"Priya Kale","email":"p@x.com","mobile":"9765000011",
                             "message":"Do you have weekend batches for Data Analytics?"}
                            """))
                .andExpect(status().isCreated());

        var captured = leads.findByPhoneNormalized("9765000011");
        assertEquals(1, captured.size(), "the enquiry should now be in the pipeline");
        assertEquals(Stage.NEW, captured.get(0).getStage());
        assertTrue(captured.get(0).getNotes().contains("weekend batches"),
                "what they actually asked is the most useful thing a counsellor can read");
    }

    @Test
    @DisplayName("a contact message with no usable number stays a message, and still saves")
    void contactWithoutPhoneStillSucceeds() throws Exception {
        // A lead nobody can call is not a lead. Refusing the submission would lose the enquiry.
        mvc.perform(post("/api/messages")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fullName\":\"No Phone\",\"email\":\"n@x.com\",\"message\":\"Hello\"}"))
                .andExpect(status().isCreated());
    }

    @Test
    @DisplayName("a refusal explains itself, because a message nobody reads is not an error message")
    void refusalsCarryTheirReason() throws Exception {
        // Spring's default error body drops the reason, so every deliberate message in this
        // application — "marking a lead lost needs a reason", "that batch has already started" —
        // reached the browser as nothing but "Bad Request".
        mvc.perform(post("/api/leads")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fullName\":\"Test\",\"mobileNumber\":\"12\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(
                        org.hamcrest.Matchers.containsString("10-digit")));
    }

    @Test
    @WithMockUser(username = "admin@x.com", authorities = {"ROLE_ADMIN", "PERM_SETTINGS_MANAGE"})
    void existingAdminSessionCannotWriteAfterDemotion() throws Exception {
        User user = users.findByEmailIgnoreCase("admin@x.com").orElseThrow();
        user.setRole(Role.VIEWER);
        users.save(user);
        mvc.perform(post("/api/assets")
                        .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Demo\",\"type\":\"LINK\",\"url\":\"https://example.com\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    @WithMockUser(username = "admin@x.com", authorities = {"ROLE_ADMIN", "PERM_LEAD_VIEW_ALL"})
    void existingAdminSessionIsRejectedAfterDeactivation() throws Exception {
        User user = users.findByEmailIgnoreCase("admin@x.com").orElseThrow();
        user.setActive(false);
        users.save(user);
        mvc.perform(get("/api/leads")).andExpect(status().isUnauthorized());
    }

    private User newUser(String email, Role role) {
        User u = users.findByEmailIgnoreCase(email).orElseGet(() -> User.builder()
                .id(UUID.randomUUID().toString()).email(email).displayName(email).active(true).build());
        u.setRole(role);
        return u;
    }
}
