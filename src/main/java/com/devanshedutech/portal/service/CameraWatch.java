package com.devanshedutech.portal.service;

import com.devanshedutech.model.User;
import com.devanshedutech.portal.model.CameraPhoto;
import com.devanshedutech.portal.repo.CameraPhotoRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * The photos of a camera-watched exam.
 *
 * <p>The watching itself happens on the student's own computer: a model in the browser looks
 * at the camera picture and decides that a phone, a second person or an empty seat is in view.
 * Live video never reaches this server. What arrives here is a single photo of such a moment,
 * and a routine photo every few minutes, so that a person can look at what the machine saw.</p>
 *
 * <p>The owner's rule (26 Dec 2026) is that a phone, a second person and an empty seat count
 * like leaving the test. Looking away is only noted: everyone looks down at the keyboard, and
 * counting it would end honest students' exams.</p>
 */
@Service
public class CameraWatch {

    private static final Logger log = LoggerFactory.getLogger(CameraWatch.class);

    /** What the browser may report with a photo, and whether it counts. */
    public static final Set<String> COUNTED = Set.of("PHONE", "PEOPLE", "NO_FACE");
    public static final Set<String> NOTED = Set.of("LOOKING_AWAY", "START", "ROUTINE");
    static final long MAX_BYTES = 300_000;
    static final int MAX_PHOTOS = 600;

    private final AttemptService attempts;
    private final CameraPhotoRepository photos;
    private final PortalAccess access;
    private final Path folder;
    private final int retentionDays;

    public CameraWatch(AttemptService attempts, CameraPhotoRepository photos, PortalAccess access,
                       @Value("${app.crm.media-dir:/var/lib/devansh/media}") String mediaDir,
                       @Value("${app.portal.camera-retention-days:30}") int retentionDays) {
        this.attempts = attempts;
        this.photos = photos;
        this.access = access;
        this.folder = Path.of(mediaDir, "portal-camera");
        this.retentionDays = retentionDays;
    }

    private static ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    /**
     * Keeps a photo the student's browser took during a watched exam, and counts the moment
     * when it is one that counts.
     */
    public AttemptService.EventResult photo(User student, String attemptId, String lease, String rawKind, MultipartFile file) {
        String kind = rawKind == null ? "" : rawKind.trim().toUpperCase(Locale.ROOT);
        if (!COUNTED.contains(kind) && !NOTED.contains(kind)) throw bad("Unknown kind of camera photo.");
        // Checks that the attempt is this student's, still running, held by this browser, and watched.
        attempts.requireWatched(student, attemptId, lease);
        if (file == null || file.isEmpty()) throw bad("The photo is missing.");
        if (file.getSize() > MAX_BYTES) throw bad("The photo is too large.");
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException e) {
            throw bad("The photo could not be read.");
        }
        // A JPEG and nothing else: it starts FF D8 FF and ends FF D9.
        if (bytes.length < 200 || (bytes[0] & 0xFF) != 0xFF || (bytes[1] & 0xFF) != 0xD8 || (bytes[2] & 0xFF) != 0xFF
                || (bytes[bytes.length - 2] & 0xFF) != 0xFF || (bytes[bytes.length - 1] & 0xFF) != 0xD9) {
            throw bad("The photo is not a JPEG picture.");
        }
        Instant now = access.clock().instant();
        boolean counts = COUNTED.contains(kind);
        CameraPhoto last = photos.findFirstByAttemptIdOrderByTakenAtDesc(attemptId).orElse(null);
        // Routine photos are spaced out; a flood of them is refused without fuss.
        if (!counts && last != null && Duration.between(last.getTakenAt(), now).getSeconds() < 20) {
            return attempts.cameraEvent(student, attemptId, lease, null, null);
        }
        if (photos.countByAttemptId(attemptId) >= MAX_PHOTOS) return attempts.cameraEvent(student, attemptId, lease, counts ? "CAMERA_" + kind : null, null);

        String id = UUID.randomUUID().toString();
        String stored = id + ".jpg";
        try {
            Files.createDirectories(folder);
            Files.write(folder.resolve(stored), bytes);
        } catch (IOException e) {
            log.warn("A camera photo could not be stored: {}", e.getMessage());
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "The photo could not be stored.");
        }
        photos.save(CameraPhoto.builder().id(id).attemptId(attemptId).kind(kind).counted(counts).takenAt(now).stored(stored).size((long) bytes.length).build());
        String type = counts ? "CAMERA_" + kind : "LOOKING_AWAY".equals(kind) ? "CAMERA_LOOKING_AWAY" : null;
        return attempts.cameraEvent(student, attemptId, lease, type, "photo:" + id);
    }

    public List<CameraPhoto> of(String attemptId) {
        return photos.findByAttemptIdOrderByTakenAtAsc(attemptId);
    }

    public CameraPhoto require(String photoId) {
        return photos.findById(photoId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "That photo no longer exists."));
    }

    public Path fileOf(CameraPhoto photo) {
        Path p = folder.resolve(photo.getStored()).normalize();
        if (!p.startsWith(folder) || !Files.isRegularFile(p)) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "That photo no longer exists.");
        return p;
    }

    /** Once a day: photos older than the retention period are deleted, the files first. */
    @Scheduled(cron = "${app.portal.camera-retention-cron:0 50 3 * * *}", zone = "${app.crm.timezone:Asia/Kolkata}")
    public void retention() {
        if (retentionDays <= 0) return;
        purge(access.clock().instant().minus(Duration.ofDays(retentionDays)));
    }

    public int purge(Instant before) {
        List<CameraPhoto> old = photos.findByTakenAtBefore(before);
        for (CameraPhoto p : old) {
            try {
                Files.deleteIfExists(folder.resolve(p.getStored()));
            } catch (IOException e) {
                log.warn("An old camera photo could not be deleted: {}", e.getMessage());
            }
        }
        photos.deleteAll(old);
        if (!old.isEmpty()) log.info("Deleted {} camera photo(s) older than {} days.", old.size(), retentionDays);
        return old.size();
    }
}
