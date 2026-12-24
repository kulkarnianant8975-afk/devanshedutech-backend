package com.devanshedutech.portal.service;

import com.devanshedutech.model.Lead;
import com.devanshedutech.model.Role;
import com.devanshedutech.model.User;
import com.devanshedutech.portal.model.Enrolment;
import com.devanshedutech.portal.model.StudentProfile;
import com.devanshedutech.portal.repo.EnrolmentRepository;
import com.devanshedutech.portal.repo.StudentProfileRepository;
import com.devanshedutech.repository.BatchRepository;
import com.devanshedutech.repository.CourseRepository;
import com.devanshedutech.repository.LeadRepository;
import com.devanshedutech.repository.UserRepository;
import com.devanshedutech.security.PasswordPolicy;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Student logins and enrolments.
 *
 * <p>A student is an enrolled lead in the CRM. Giving them a login adds a row to the same
 * {@code users} table the staff use, with the role {@code STUDENT}, so there is one sign-in,
 * one session store and one audit trail. What they may open is decided by enrolment rows.</p>
 */
@Service
public class StudentAccounts {

    /** No 0/O, 1/l/I: these are read out over the phone and typed on a mobile keyboard. */
    private static final String ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZabcdefghjkmnpqrstuvwxyz23456789";
    private static final String NO_EMAIL_DOMAIN = "@students.devanshedutech.invalid";
    private static final Set<String> ENROLMENT_STATUSES = Set.of("ACTIVE", "PAUSED", "REVOKED");
    private static final Set<String> ACCESS_TYPES = Set.of("FREE", "PAID");

    private final UserRepository users;
    private final LeadRepository leads;
    private final CourseRepository courses;
    private final BatchRepository batches;
    private final StudentProfileRepository profiles;
    private final EnrolmentRepository enrolments;
    private final PasswordEncoder passwordEncoder;
    private final SecureRandom random = new SecureRandom();

    public StudentAccounts(UserRepository users, LeadRepository leads, CourseRepository courses,
                           BatchRepository batches, StudentProfileRepository profiles,
                           EnrolmentRepository enrolments, PasswordEncoder passwordEncoder) {
        this.users = users;
        this.leads = leads;
        this.courses = courses;
        this.batches = batches;
        this.profiles = profiles;
        this.enrolments = enrolments;
        this.passwordEncoder = passwordEncoder;
    }

    public record Created(User user, StudentProfile profile, String oneTimePassword) {}

    /** Turns what a student typed at sign-in (mobile number or email) into the account's email. */
    public Optional<String> resolveLogin(String identifier) {
        if (identifier == null || identifier.isBlank()) return Optional.empty();
        String typed = identifier.trim();
        if (typed.contains("@")) return Optional.of(typed.toLowerCase(Locale.ROOT));
        String phone = Lead.normalizePhone(typed);
        if (phone == null || phone.length() < 10) return Optional.empty();
        return profiles.findFirstByPhone(phone)
                .flatMap(p -> users.findById(p.getUserId()))
                .map(User::getEmail);
    }

    /**
     * Creates the login for an enrolled lead and, when a course is given, the first enrolment.
     * The password is returned once and stored only as a hash.
     */
    @Transactional
    public Created createFromLead(String leadId, String emailOverride, String actorId) {
        Lead lead = leads.findById(leadId).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "That student is not in the CRM."));
        if (profiles.findFirstByLeadId(leadId).isPresent()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This student already has a portal login.");
        }
        String phone = Lead.normalizePhone(lead.getMobileNumber());
        if (phone == null || phone.length() < 10) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Add a 10-digit mobile number to this student first. They sign in with it.");
        }
        if (profiles.findFirstByPhone(phone).isPresent()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Another student already signs in with this mobile number.");
        }
        String email = firstNonBlank(emailOverride, lead.getEmail());
        email = email == null ? phone + NO_EMAIL_DOMAIN : email.trim().toLowerCase(Locale.ROOT);
        if (!email.matches("[^\\s@]+@[^\\s@]+\\.[^\\s@]+") || email.length() > 254) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "That email address is not valid.");
        }
        if (users.findByEmailIgnoreCase(email).isPresent()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "An account with this email already exists. Use a different email for the student.");
        }

        String password = newPassword();
        User user = User.builder()
                .id(UUID.randomUUID().toString())
                .email(email)
                .password(passwordEncoder.encode(password))
                .displayName(lead.getFullName() == null || lead.getFullName().isBlank() ? "Student" : lead.getFullName().trim())
                .phone(phone)
                .active(true)
                .createdById(actorId)
                .build();
        user.setRole(Role.STUDENT);
        users.save(user);

        StudentProfile profile = profiles.save(StudentProfile.builder()
                .userId(user.getId())
                .leadId(leadId)
                .phone(phone)
                .alias(newAlias())
                .mustChangePassword(true)
                .createdById(actorId)
                .createdAt(Instant.now())
                .build());
        return new Created(user, profile, password);
    }

    /** A fresh one-time password, for a student who has forgotten theirs. */
    @Transactional
    public String resetPassword(String userId) {
        User user = requireStudentUser(userId);
        String password = newPassword();
        user.setPassword(passwordEncoder.encode(password));
        users.save(user);
        profiles.findById(userId).ifPresent(p -> {
            p.setMustChangePassword(true);
            profiles.save(p);
        });
        return password;
    }

    @Transactional
    public void changeOwnPassword(User user, String current, String next) {
        if (user.getPassword() == null || !passwordEncoder.matches(current == null ? "" : current, user.getPassword())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Your current password is not right.");
        }
        PasswordPolicy.requireNewPassword(next);
        if (passwordEncoder.matches(next, user.getPassword())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a password different from the current one.");
        }
        user.setPassword(passwordEncoder.encode(next));
        users.save(user);
        profiles.findById(user.getId()).ifPresent(p -> {
            p.setMustChangePassword(false);
            profiles.save(p);
        });
    }

    /** Adds or updates the student's place in one course. One row per student and course. */
    @Transactional
    public Enrolment enrol(String userId, String courseId, String batchId, String accessType,
                           String status, LocalDate expiresOn, String actorId) {
        requireStudentUser(userId);
        if (courseId == null || courses.findById(courseId).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a course from the catalogue.");
        }
        if (batchId != null && !batchId.isBlank()) {
            var batch = batches.findById(batchId).orElseThrow(() ->
                    new ResponseStatusException(HttpStatus.BAD_REQUEST, "That batch does not exist."));
            if (!courseId.equals(batch.getCourseId())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "That batch belongs to a different course.");
            }
        } else {
            batchId = null;
        }
        String access = accessType == null || accessType.isBlank() ? "PAID" : accessType.toUpperCase(Locale.ROOT);
        String state = status == null || status.isBlank() ? "ACTIVE" : status.toUpperCase(Locale.ROOT);
        if (!ACCESS_TYPES.contains(access) || !ENROLMENT_STATUSES.contains(state)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown access type or status.");
        }
        Enrolment enrolment = enrolments.findByUserIdAndCourseId(userId, courseId).orElseGet(() ->
                Enrolment.builder().id(UUID.randomUUID().toString()).userId(userId).courseId(courseId)
                        .createdById(actorId).createdAt(Instant.now()).build());
        enrolment.setBatchId(batchId);
        enrolment.setAccessType(access);
        enrolment.setStatus(state);
        enrolment.setExpiresOn(expiresOn);
        return enrolments.save(enrolment);
    }

    public User requireStudentUser(String userId) {
        User user = users.findById(userId).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "That student login does not exist."));
        if (user.role() != Role.STUDENT) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "That account is not a student login.");
        }
        return user;
    }

    private String newPassword() {
        StringBuilder out = new StringBuilder(10);
        for (int i = 0; i < 10; i++) out.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
        return out.toString();
    }

    private String newAlias() {
        StringBuilder out = new StringBuilder("Learner-");
        for (int i = 0; i < 4; i++) out.append("ABCDEFGHJKMNPQRSTUVWXYZ23456789".charAt(random.nextInt(31)));
        return out.toString();
    }

    private static String firstNonBlank(String a, String b) {
        if (a != null && !a.isBlank()) return a;
        return b != null && !b.isBlank() ? b : null;
    }
}
