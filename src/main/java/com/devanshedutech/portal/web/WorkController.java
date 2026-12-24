package com.devanshedutech.portal.web;

import com.devanshedutech.controller.RateLimiter;
import com.devanshedutech.model.User;
import com.devanshedutech.portal.service.PortalAccess;
import com.devanshedutech.portal.service.PortalProblem;
import com.devanshedutech.portal.service.WorkService;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;
import java.util.Map;

/** Daily tests and assignments, as a student sees and hands them in. Each call acts on the signed-in student's own work. */
@RestController
@RequestMapping("/api/portal/work")
@PreAuthorize("hasRole('STUDENT')")
public class WorkController {

    private final PortalAccess access;
    private final WorkService work;
    private final RateLimiter rateLimiter;

    public WorkController(PortalAccess access, WorkService work, RateLimiter rateLimiter) {
        this.access = access;
        this.work = work;
        this.rateLimiter = rateLimiter;
    }

    /**
     * A file is always sent as a download of unknown type, never shown in the page: whatever a
     * student uploaded cannot run as part of this website.
     */
    public static ResponseEntity<Resource> send(WorkService.Download d) {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(d.name(), StandardCharsets.UTF_8).build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .cacheControl(CacheControl.noStore())
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .contentLength(d.size())
                .body(new FileSystemResource(d.path()));
    }

    @GetMapping
    public Map<String, Object> mine(Authentication auth) {
        return work.mine(access.requireStudent(auth));
    }

    @GetMapping("/{id}")
    public Map<String, Object> one(@PathVariable String id, Authentication auth) {
        return work.one(access.requireStudent(auth), id);
    }

    @PostMapping("/{id}/submit")
    public Map<String, Object> submit(@PathVariable String id, @RequestParam(required = false) String text, @RequestParam(required = false) String link,
                                      @RequestParam(required = false) MultipartFile file, @RequestParam(defaultValue = "false") boolean keepFile,
                                      Authentication auth) {
        User student = access.requireStudent(auth);
        if (rateLimiter.exceeded("portal-work-submit", student.getId(), 10)) {
            throw new PortalProblem(HttpStatus.TOO_MANY_REQUESTS, "SLOW_DOWN", "Too many submissions in one minute. Wait a few seconds and try again.");
        }
        return work.submit(student, id, text, link, file, keepFile);
    }

    @GetMapping("/{id}/file")
    public ResponseEntity<Resource> myFile(@PathVariable String id, Authentication auth) {
        return send(work.myFile(access.requireStudent(auth), id));
    }

    @GetMapping("/{id}/attachment")
    public ResponseEntity<Resource> attachment(@PathVariable String id, Authentication auth) {
        return send(work.attachmentFor(access.requireStudent(auth), id));
    }
}
