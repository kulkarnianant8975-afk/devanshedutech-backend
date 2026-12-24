package com.devanshedutech.portal.web;

import com.devanshedutech.model.Permission;
import com.devanshedutech.model.User;
import com.devanshedutech.portal.model.Enrolment;
import com.devanshedutech.portal.model.WorkSubmission;
import com.devanshedutech.portal.model.WorkTask;
import com.devanshedutech.portal.repo.EnrolmentRepository;
import com.devanshedutech.portal.service.PortalAccess;
import com.devanshedutech.portal.service.StudentAccounts;
import com.devanshedutech.portal.service.WorkService;
import com.devanshedutech.service.AuditService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Daily tests and assignments, for staff: set the work, see who handed it in, check it.
 * Also the editing of a student's own details. Scoped to the courses a member of staff teaches.
 */
@RestController
@RequestMapping("/api/portal/admin")
@PreAuthorize("hasAuthority('PERM_ASSESSMENT_VIEW')")
public class StaffWorkController {

    private final PortalAccess access;
    private final WorkService work;
    private final StudentAccounts accounts;
    private final EnrolmentRepository enrolments;
    private final AuditService audit;

    public StaffWorkController(PortalAccess access, WorkService work, StudentAccounts accounts, EnrolmentRepository enrolments, AuditService audit) {
        this.access = access;
        this.work = work;
        this.accounts = accounts;
        this.enrolments = enrolments;
        this.audit = audit;
    }

    private WorkTask workFor(Authentication auth, Permission permission, String id) {
        WorkTask t = work.require(id);
        access.requireCourse(auth, permission, t.getCourseId());
        return t;
    }

    @GetMapping("/work")
    public List<Map<String, Object>> list(@RequestParam String courseId, Authentication auth) {
        access.requireCourse(auth, Permission.ASSESSMENT_VIEW, courseId);
        return work.forCourse(courseId, access.batchScope(auth, courseId));
    }

    @PostMapping("/work")
    public Map<String, Object> create(@RequestBody WorkService.Input body, Authentication auth, HttpServletRequest request) {
        User actor = access.requireCourse(auth, Permission.ASSESSMENT_MANAGE, body.courseId() == null ? "" : body.courseId());
        WorkTask t = work.save(null, body, actor.getId());
        audit.record(actor, "PORTAL_WORK_SAVED", "WORK", t.getId(), t.getKind() + ": " + t.getTitle(), request);
        return Map.of("id", t.getId());
    }

    @PutMapping("/work/{id}")
    public Map<String, Object> update(@PathVariable String id, @RequestBody WorkService.Input body, Authentication auth, HttpServletRequest request) {
        WorkTask existing = workFor(auth, Permission.ASSESSMENT_MANAGE, id);
        User actor = access.requireCourse(auth, Permission.ASSESSMENT_MANAGE, existing.getCourseId());
        WorkTask t = work.save(id, body, actor.getId());
        audit.record(actor, "PORTAL_WORK_SAVED", "WORK", t.getId(), t.getKind() + ": " + t.getTitle(), request);
        return Map.of("id", t.getId());
    }

    @PostMapping("/work/{id}/attachment")
    public Map<String, Object> attach(@PathVariable String id, @RequestParam MultipartFile file, Authentication auth) {
        workFor(auth, Permission.ASSESSMENT_MANAGE, id);
        WorkTask t = work.attach(id, file);
        return Map.of("id", t.getId(), "attachmentName", t.getAttachmentName());
    }

    @DeleteMapping("/work/{id}/attachment")
    public Map<String, Object> detach(@PathVariable String id, Authentication auth) {
        workFor(auth, Permission.ASSESSMENT_MANAGE, id);
        work.removeAttachment(id);
        return Map.of("id", id);
    }

    @GetMapping("/work/{id}/attachment")
    public ResponseEntity<Resource> attachment(@PathVariable String id, Authentication auth) {
        return WorkController.send(work.attachment(workFor(auth, Permission.ASSESSMENT_VIEW, id)));
    }

    @PostMapping("/work/{id}/publish")
    public Map<String, Object> publish(@PathVariable String id, Authentication auth, HttpServletRequest request) {
        WorkTask t = workFor(auth, Permission.ASSESSMENT_MANAGE, id);
        work.publish(id);
        audit.record(access.requireStaff(auth, Permission.ASSESSMENT_MANAGE), "PORTAL_WORK_PUBLISHED", "WORK", id, t.getTitle(), request);
        return Map.of("id", id, "status", "PUBLISHED");
    }

    @PostMapping("/work/{id}/close")
    public Map<String, Object> close(@PathVariable String id, Authentication auth, HttpServletRequest request) {
        WorkTask t = workFor(auth, Permission.ASSESSMENT_MANAGE, id);
        work.close(id);
        audit.record(access.requireStaff(auth, Permission.ASSESSMENT_MANAGE), "PORTAL_WORK_CLOSED", "WORK", id, t.getTitle(), request);
        return Map.of("id", id, "status", "CLOSED");
    }

    @DeleteMapping("/work/{id}")
    public Map<String, Object> delete(@PathVariable String id, Authentication auth, HttpServletRequest request) {
        WorkTask t = workFor(auth, Permission.ASSESSMENT_MANAGE, id);
        work.delete(id);
        audit.record(access.requireStaff(auth, Permission.ASSESSMENT_MANAGE), "PORTAL_WORK_DELETED", "WORK", id, t.getTitle(), request);
        return Map.of("id", id);
    }

    /** Who was given the work and what each has handed in. */
    @GetMapping("/work/{id}/submissions")
    public Map<String, Object> submissions(@PathVariable String id, Authentication auth) {
        WorkTask t = workFor(auth, Permission.ASSESSMENT_VIEW, id);
        return work.submissionsOf(id, access.batchScope(auth, t.getCourseId()));
    }

    public record CheckRequest(Double marks, String feedback, Boolean redo) {}

    @PostMapping("/work/submissions/{submissionId}/check")
    public Map<String, Object> check(@PathVariable String submissionId, @RequestBody CheckRequest body, Authentication auth, HttpServletRequest request) {
        WorkSubmission s = work.requireSubmission(submissionId);
        WorkTask t = workFor(auth, Permission.ASSESSMENT_GRADE, s.getWorkId());
        User actor = access.requireCourse(auth, Permission.ASSESSMENT_GRADE, t.getCourseId());
        WorkSubmission done = work.check(submissionId, body.marks(), body.feedback(), Boolean.TRUE.equals(body.redo()), actor.getId());
        audit.record(actor, "PORTAL_WORK_CHECKED", "WORK", t.getId(), done.getStatus() + " for student " + done.getUserId(), request);
        return Map.of("id", done.getId(), "status", done.getStatus());
    }

    @GetMapping("/work/submissions/{submissionId}/file")
    public ResponseEntity<Resource> file(@PathVariable String submissionId, Authentication auth) {
        WorkSubmission s = work.requireSubmission(submissionId);
        workFor(auth, Permission.ASSESSMENT_VIEW, s.getWorkId());
        return WorkController.send(work.staffFile(submissionId));
    }

    // ------------------------------------------------------------------ a student's own details

    public record StudentDetails(String name, String mobile, String email) {}

    /** Corrects a student's name, mobile number or email. They keep their password and everything they have done. */
    @PutMapping("/students/{userId}")
    public Map<String, Object> editStudent(@PathVariable String userId, @RequestBody StudentDetails body, Authentication auth, HttpServletRequest request) {
        User actor = access.requireStaff(auth, Permission.ASSESSMENT_MANAGE);
        accounts.requireStudentUser(userId);
        Set<String> scope = access.courseScope(auth);
        if (scope != null && enrolments.findByUserId(userId).stream().map(Enrolment::getCourseId).noneMatch(scope::contains)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "This student is not in a course you teach.");
        }
        User saved = accounts.updateDetails(userId, body.name(), body.mobile(), body.email());
        audit.record(actor, "PORTAL_STUDENT_EDITED", "USER", userId, "Details changed", request);
        return Map.of("userId", saved.getId(), "name", saved.displayNameOrEmail());
    }
}
