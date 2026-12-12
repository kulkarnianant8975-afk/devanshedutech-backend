package com.devanshedutech.controller;

import com.devanshedutech.config.ApiErrorHandler;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(PaidDemoAvailabilityController.class)
@ContextConfiguration(classes = {PaidDemoAvailabilityController.class, ApiErrorHandler.class,
        PaidDemoAvailabilityControllerTest.Security.class})
class PaidDemoAvailabilityControllerTest {
    @Autowired MockMvc mvc;

    @TestConfiguration
    @EnableMethodSecurity
    static class Security {
        @Bean
        SecurityFilterChain chain(HttpSecurity http) throws Exception {
            return http.authorizeHttpRequests(auth -> auth
                            .requestMatchers("/api/public/**").permitAll().anyRequest().authenticated())
                    .exceptionHandling(errors -> errors.authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
                    .build();
        }
    }

    @Test void anonymousCallerCannotReadAdminBoard() throws Exception {
        mvc.perform(get("/api/demo-registrations")).andExpect(status().isUnauthorized());
    }

    @Test void signedInCallerStillNeedsLeadPermission() throws Exception {
        mvc.perform(get("/api/demo-registrations").with(user("viewer").authorities(() -> "PERM_CONTENT_MANAGE")))
                .andExpect(status().isForbidden());
    }

    @Test void authorisedBoardGetsActionableUnavailableResponse() throws Exception {
        mvc.perform(get("/api/demo-registrations").with(user("counsellor").authorities(() -> "PERM_LEAD_VIEW_OWN")))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("message", containsString("install and configure the payment integration")));
    }

    @Test void publicTermsExplainUnavailabilityWithoutInventingPayments() throws Exception {
        mvc.perform(get("/api/public/demo-registrations/terms"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("message", containsString("If you already paid")));
    }

    @Test void confirmationAndRefundNeverClaimSuccess() throws Exception {
        mvc.perform(post("/api/public/demo-registrations/confirm").with(csrf())
                        .contentType("application/json").content("{\"razorpayPaymentId\":\"unverified\"}"))
                .andExpect(status().isServiceUnavailable());
        mvc.perform(post("/api/demo-registrations/unknown/refund").with(csrf())
                        .with(user("admin").authorities(() -> "PERM_SETTINGS_MANAGE")))
                .andExpect(status().isServiceUnavailable());
    }
}
