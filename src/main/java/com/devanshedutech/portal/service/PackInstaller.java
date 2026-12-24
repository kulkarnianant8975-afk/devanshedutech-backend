package com.devanshedutech.portal.service;

import com.devanshedutech.repository.CourseRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Adds ready-made practice to named courses once, when the server starts.
 *
 * <p>{@code PORTAL_INSTALL_PACKS=sample@<courseId>,thirty-day@<courseId>}. It does what the
 * button in the staff panel does, through the same code, and only when the course does not
 * have the set yet: starting the server again adds nothing twice and never brings back a set
 * that staff have hidden. It runs after start-up, in the background, so a slow lab check
 * never delays the website.</p>
 */
@Slf4j
@Component
public class PackInstaller {

    private final SampleContent samples;
    private final ThirtyDayPack thirtyDay;
    private final CourseRepository courses;
    private final boolean enabled;
    private final String wanted;

    public PackInstaller(SampleContent samples, ThirtyDayPack thirtyDay, CourseRepository courses,
                         @Value("${app.portal.enabled:false}") boolean enabled,
                         @Value("${app.portal.install-packs:}") String wanted) {
        this.samples = samples;
        this.thirtyDay = thirtyDay;
        this.courses = courses;
        this.enabled = enabled;
        this.wanted = wanted == null ? "" : wanted.trim();
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onReady() {
        if (!enabled || wanted.isEmpty()) return;
        Thread t = new Thread(this::run, "portal-pack-installer");
        t.setDaemon(true);
        t.start();
    }

    void run() {
        for (String entry : wanted.split(",")) {
            String[] parts = entry.trim().split("@", 2);
            if (parts.length != 2 || parts[1].isBlank()) continue;
            String pack = parts[0].trim(), courseId = parts[1].trim();
            try {
                if (courses.findById(courseId).isEmpty()) {
                    log.warn("Portal packs: there is no course {}, so {} was not added.", courseId, pack);
                    continue;
                }
                String state = "sample".equals(pack) ? samples.state(courseId) : "thirty-day".equals(pack) ? thirtyDay.state(courseId) : null;
                if (state == null) {
                    log.warn("Portal packs: unknown set {}.", pack);
                    continue;
                }
                if (!"NONE".equals(state)) continue;   // already there, shown or hidden: leave it as staff left it
                List<String> made = "sample".equals(pack) ? samples.add(courseId, "portal-setup") : thirtyDay.add(courseId, "portal-setup");
                log.info("Portal packs: {} added to course {}: {}", pack, courseId, String.join("; ", made));
            } catch (RuntimeException e) {
                log.error("Portal packs: {} could not be added to course {}", pack, courseId, e);
            }
        }
    }
}
