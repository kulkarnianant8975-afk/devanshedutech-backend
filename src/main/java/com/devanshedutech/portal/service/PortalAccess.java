package com.devanshedutech.portal.service;

import com.devanshedutech.model.Permission;
import com.devanshedutech.model.Role;
import com.devanshedutech.model.User;
import com.devanshedutech.portal.model.Enrolment;
import com.devanshedutech.portal.model.StaffScope;
import com.devanshedutech.portal.repo.EnrolmentRepository;
import com.devanshedutech.portal.repo.StaffScopeRepository;
import com.devanshedutech.security.AccessService;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Who may touch what in the portal.
 *
 * <p>A student's reach is their enrolments and nothing else. A member of staff's reach is their
 * permission, narrowed to the courses they are assigned when they are an instructor or a
 * reviewer. Every controller asks here; none decides for itself.</p>
 */
@Service
public class PortalAccess {

    private final AccessService access;
    private final EnrolmentRepository enrolments;
    private final StaffScopeRepository scopes;
    private final ZoneId zone;
    private Clock clock = Clock.systemUTC();

    public PortalAccess(AccessService access, EnrolmentRepository enrolments, StaffScopeRepository scopes,
                        @org.springframework.beans.factory.annotation.Value("${app.crm.timezone:Asia/Kolkata}") String zone) {
        this.access = access;
        this.enrolments = enrolments;
        this.scopes = scopes;
        this.zone = ZoneId.of(zone);
    }

    /** Tests move time by replacing the clock. */
    public void setClock(Clock clock) { this.clock = clock; }
    public Clock clock() { return clock; }
    public ZoneId zone() { return zone; }
    public LocalDate today() { return LocalDate.now(clock.withZone(zone)); }

    // ------------------------------------------------------------------ students

    public User requireStudent(Authentication auth) {
        User user = access.requireUser(auth);
        if (access.roleOf(auth) != Role.STUDENT) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "This area is for students. Staff manage tests from the admin panel.");
        }
        return user;
    }

    public List<Enrolment> enrolmentsOf(String userId) {
        return enrolments.findByUserId(userId).stream()
                .filter(e -> !"REVOKED".equals(e.getStatus()))
                .toList();
    }

    /** The student's enrolment in a course, or a refusal that does not reveal what the course holds. */
    public Enrolment requireEnrolment(String userId, String courseId) {
        return enrolments.findByUserIdAndCourseId(userId, courseId)
                .filter(e -> !"REVOKED".equals(e.getStatus()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN,
                        "You are not enrolled in this course."));
    }

    // ------------------------------------------------------------------ staff

    public User requireStaff(Authentication auth, Permission permission) {
        User user = access.requireUser(auth);
        access.require(auth, permission);
        return user;
    }

    /** Courses this member of staff is limited to, or null when they may see every course. */
    public Set<String> courseScope(Authentication auth) {
        Role role = access.roleOf(auth);
        if (role != Role.INSTRUCTOR && role != Role.REVIEWER) return null;
        String userId = access.requireUser(auth).getId();
        return scopes.findByUserId(userId).stream().map(StaffScope::getCourseId).collect(Collectors.toSet());
    }

    public boolean inScope(Authentication auth, String courseId) {
        Set<String> scope = courseScope(auth);
        return scope == null || scope.contains(courseId);
    }

    public User requireCourse(Authentication auth, Permission permission, String courseId) {
        User user = requireStaff(auth, permission);
        if (!inScope(auth, courseId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You are not assigned to this course.");
        }
        return user;
    }

    /**
     * Batches of a course an instructor is limited to, or null for all of them. An assignment
     * with no batch covers the whole course.
     */
    public Set<String> batchScope(Authentication auth, String courseId) {
        Role role = access.roleOf(auth);
        if (role != Role.INSTRUCTOR && role != Role.REVIEWER) return null;
        List<StaffScope> mine = scopes.findByUserId(access.requireUser(auth).getId()).stream()
                .filter(s -> s.getCourseId().equals(courseId)).toList();
        if (mine.stream().anyMatch(s -> s.getBatchId() == null)) return null;
        return mine.stream().map(StaffScope::getBatchId).collect(Collectors.toSet());
    }
}
