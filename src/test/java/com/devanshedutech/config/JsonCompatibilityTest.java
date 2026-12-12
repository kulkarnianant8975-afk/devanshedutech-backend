package com.devanshedutech.config;

import java.time.LocalDate;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;

/** API compatibility checks for the Jackson 2 to Jackson 3 migration. */
class JsonCompatibilityTest {
    private final ApplicationContextRunner context = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(JacksonAutoConfiguration.class))
            .withUserConfiguration(JacksonConfig.class)
            .withPropertyValues("spring.jackson.use-jackson2-defaults=true");

    record Payload(LocalDate date, LocalDateTime createdAt, String note) {}

    @Test
    void datesKeepTheirIsoFormatAndNullFieldsRemainPresent() {
        context.run(app -> {
            assertNull(app.getStartupFailure());
            var mapper = app.getBean(JsonMapper.class);
            var value = new Payload(LocalDate.of(2026, 12, 11),
                    LocalDateTime.of(2026, 12, 11, 14, 30), null);
            var json = mapper.readTree(mapper.writeValueAsString(value));
            assertEquals("2026-12-11", json.get("date").asString());
            assertEquals("2026-12-11T14:30:00", json.get("createdAt").asString());
            assertTrue(json.has("note"));
            assertTrue(json.get("note").isNull());
        });
    }

    @Test
    void existingClientsCanSendUnknownFieldsAndBase64ProfilePhotos() {
        context.run(app -> {
            assertNull(app.getStartupFailure());
            var mapper = app.getBean(JsonMapper.class);
            // Profile photos already stored inline can exceed Jackson's normal string limit.
            var photo = "a".repeat(21_000_000);
            var value = mapper.readValue("{\"note\":\"" + photo
                    + "\",\"futureClientField\":true}", Payload.class);
            assertEquals(photo, value.note());
        });
    }
}
