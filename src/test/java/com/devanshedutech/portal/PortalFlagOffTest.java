package com.devanshedutech.portal;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** With the switch off, which is the default, the portal is not there at all. */
@SpringBootTest
@AutoConfigureMockMvc
class PortalFlagOffTest {

    @Autowired MockMvc mvc;

    @Test
    @DisplayName("every portal address answers 404 while the feature is off")
    void off() throws Exception {
        mvc.perform(get("/api/portal/dashboard")).andExpect(status().isNotFound());
        mvc.perform(get("/api/portal/admin/overview")).andExpect(status().isNotFound());
        mvc.perform(post("/api/auth/student/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"identifier\":\"9000000000\",\"password\":\"x\"}")).andExpect(status().isNotFound());
        mvc.perform(get("/api/public/portal/status")).andExpect(status().isOk()).andExpect(jsonPath("$.enabled").value(false));
        // The rest of the site is unaffected.
        mvc.perform(get("/api/courses")).andExpect(status().isOk());
    }
}
