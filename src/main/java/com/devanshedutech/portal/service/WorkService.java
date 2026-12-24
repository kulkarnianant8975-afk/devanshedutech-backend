package com.devanshedutech.portal.service;

import com.devanshedutech.model.Batch;
import com.devanshedutech.model.User;
import com.devanshedutech.portal.model.Enrolment;
import com.devanshedutech.portal.model.WorkSubmission;
import com.devanshedutech.portal.model.WorkTask;
import com.devanshedutech.portal.repo.EnrolmentRepository;
import com.devanshedutech.portal.repo.WorkSubmissionRepository;
import com.devanshedutech.portal.repo.WorkTaskRepository;
import com.devanshedutech.repository.BatchRepository;
import com.devanshedutech.repository.CourseRepository;
import com.devanshedutech.repository.UserRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Daily tests and assignments: work a teacher sets, students hand in, and the teacher checks.
 *
 * <p>A student may hand in text, a link or a file, as the teacher allowed. A file is kept in
 * the media folder under a name made here, never the name it arrived with, and is only ever
 * sent back as a download to its owner or to staff of the course. It can be replaced until
 * the teacher has checked it; after that it is settled unless the teacher sends it back.</p>
 */
@Slf4j
@Service
public class WorkService {

    static final long MAX_STUDENT_FILE = 10L * 1024 * 1024;
    static final long MAX_STAFF_FILE = 20L * 1024 * 1024;
    /** What may be uploaded. Nothing that a browser or a computer would run when opened. */
    static final Set<String> ALLOWED = Set.of("pdf", "zip", "png", "jpg", "jpeg", "webp", "txt", "md", "csv", "doc", "docx", "xls", "xlsx",
            "ppt", "pptx", "py", "java", "c", "cpp", "h", "js", "ts", "sql", "ipynb", "json");

    private final WorkTaskRepository tasks;
    private final WorkSubmissionRepository submissions;
    private final EnrolmentRepository enrolments;
    private final CourseRepository courses;
    private final BatchRepository batches;
    private final UserRepository users;
    private final PortalAccess access;
    private final Notifier notifier;
    private final Path folder;

    public WorkService(WorkTaskRepository tasks, WorkSubmissionRepository submissions, EnrolmentRepository enrolments,
                       CourseRepository courses, BatchRepository batches, UserRepository users, PortalAccess access, Notifier notifier,
                       @Value("${app.crm.media-dir:/var/lib/devansh/media}") String mediaDir) {
        this.tasks = tasks;
        this.submissions = submissions;
        this.enrolments = enrolments;
        this.courses = courses;
        this.batches = batches;
        this.users = users;
        this.access = access;
        this.notifier = notifier;
        this.folder = Paths.get(mediaDir).resolve("portal-work");
    }

    private static Map<String, Object> obj(Object... pairs) {
        return StudentViews.obj(pairs);
    }

    private static ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    private Instant now() { return access.clock().instant(); }

    // ------------------------------------------------------------------ files

    public record Stored(String name, String stored, long size) {}

    public record Download(String name, Path path, long size) {}

    static String extension(String name) {
        int dot = name == null ? -1 : name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    /** A file name safe to show and to put in a download header: no folders, no control characters. */
    static String cleanName(String name) {
        String base = name == null ? "file" : name.replace('\\', '/');
        base = base.substring(base.lastIndexOf('/') + 1).replaceAll("[\\p{Cntrl}\"<>|:*?]", "_").strip();
        if (base.isEmpty() || base.startsWith(".")) base = "file" + base;
        return base.length() > 120 ? base.substring(base.length() - 120) : base;
    }

    private Stored store(MultipartFile file, long limit) {
        if (file == null || file.isEmpty()) return null;
        String name = cleanName(file.getOriginalFilename());
        String ext = extension(name);
        if (!ALLOWED.contains(ext)) {
            throw bad("That kind of file cannot be uploaded. Use a PDF, ZIP, picture, document, spreadsheet or code file.");
        }
        if (file.getSize() > limit) {
            throw bad("That file is too large. The limit is " + (limit / (1024 * 1024)) + " MB; for something bigger, share a link instead.");
        }
        String stored = UUID.randomUUID() + "." + ext;
        try {
            Files.createDirectories(folder);
            file.transferTo(folder.resolve(stored));
        } catch (IOException e) {
            log.error("Could not store an uploaded file in {}", folder, e);
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "The file could not be saved. Please try again, or share a link instead.");
        }
        return new Stored(name, stored, file.getSize());
    }

    private void forget(String stored) {
        if (stored == null) return;
        try {
            Files.deleteIfExists(folder.resolve(stored));
        } catch (IOException e) {
            log.warn("Could not remove the old file {}", stored);
        }
    }

    private Download download(String name, String stored) {
        if (stored == null || !stored.matches("[0-9a-f-]{36}\\.[a-z0-9]{1,5}")) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "There is no file here.");
        Path path = folder.resolve(stored);
        try {
            if (!Files.isRegularFile(path)) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "That file is no longer on the server.");
            return new Download(cleanName(name), path, Files.size(path));
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "That file is no longer on the server.");
        }
    }

    static String checkLink(String link) {
        if (link == null || link.isBlank()) return null;
        String value = link.strip();
        if (value.length() > 500) throw bad("That link is too long.");
        try {
            URI uri = URI.create(value);
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            if (!(scheme.equals("https") || scheme.equals("http")) || uri.getHost() == null) throw new IllegalArgumentException();
        } catch (IllegalArgumentException e) {
            throw bad("Paste the full link, starting with https://");
        }
        return value;
    }

    // ------------------------------------------------------------------ staff: setting work

    public record Input(String courseId, String batchId, String kind, String title, String instructions, String link, Instant dueAt,
                        Double maxMarks, Boolean allowText, Boolean allowLink, Boolean allowFile, Boolean acceptLate) {}

    public WorkTask require(String id) {
        return tasks.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "That piece of work no longer exists."));
    }

    @Transactional
    public WorkTask save(String id, Input in, String actorId) {
        WorkTask t = id == null ? null : require(id);
        String kind = in.kind() == null ? "" : in.kind().toUpperCase(Locale.ROOT);
        if (!Set.of("DAILY", "ASSIGNMENT").contains(kind)) throw bad("Choose whether this is a daily test or an assignment.");
        if (in.title() == null || in.title().isBlank()) throw bad("Give it a title students will recognise.");
        if (in.title().length() > 150) throw bad("Keep the title under 150 characters.");
        if (in.instructions() == null || in.instructions().isBlank()) throw bad("Write what the student has to do.");
        if (in.instructions().length() > 20_000) throw bad("The instructions are too long. Attach a file for long material.");
        if (in.dueAt() == null) throw bad("Choose the date and time it is due.");
        if (courses.findById(in.courseId() == null ? "" : in.courseId()).isEmpty()) throw bad("Choose a course.");
        String batchId = in.batchId() == null || in.batchId().isBlank() ? null : in.batchId();
        if (batchId != null) {
            Batch b = batches.findById(batchId).orElseThrow(() -> bad("That batch does not exist."));
            if (!in.courseId().equals(b.getCourseId())) throw bad("That batch belongs to a different course.");
        }
        double marks = in.maxMarks() == null ? 10 : in.maxMarks();
        if (marks < 0 || marks > 1000) throw bad("Marks are between 0 and 1000. Use 0 for work that is only checked, not marked.");
        boolean text = !Boolean.FALSE.equals(in.allowText()), link = !Boolean.FALSE.equals(in.allowLink()), file = !Boolean.FALSE.equals(in.allowFile());
        if (!text && !link && !file) throw bad("Choose at least one way for students to hand it in.");
        Instant now = now();
        if (t == null) {
            t = WorkTask.builder().id(UUID.randomUUID().toString()).status("DRAFT").createdById(actorId).createdAt(now).build();
        } else if (!t.getCourseId().equals(in.courseId())) {
            throw bad("Work cannot be moved to another course. Make a new one there.");
        }
        t.setCourseId(in.courseId());
        t.setBatchId(batchId);
        t.setKind(kind);
        t.setTitle(in.title().strip());
        t.setInstructions(in.instructions().strip());
        t.setLink(checkLink(in.link()));
        t.setDueAt(in.dueAt());
        t.setMaxMarks(marks);
        t.setAllowText(text);
        t.setAllowLink(link);
        t.setAllowFile(file);
        t.setAcceptLate(!Boolean.FALSE.equals(in.acceptLate()));
        t.setUpdatedAt(now);
        return tasks.save(t);
    }

    @Transactional
    public WorkTask attach(String id, MultipartFile file) {
        WorkTask t = require(id);
        Stored s = store(file, MAX_STAFF_FILE);
        if (s == null) throw bad("Choose a file to attach.");
        forget(t.getAttachmentStored());
        t.setAttachmentName(s.name());
        t.setAttachmentStored(s.stored());
        t.setAttachmentSize(s.size());
        return tasks.save(t);
    }

    @Transactional
    public WorkTask removeAttachment(String id) {
        WorkTask t = require(id);
        forget(t.getAttachmentStored());
        t.setAttachmentName(null);
        t.setAttachmentStored(null);
        t.setAttachmentSize(null);
        return tasks.save(t);
    }

    /** Students of the course (and batch) who can hand work in. */
    public List<Enrolment> eligible(WorkTask t) {
        return enrolments.findByCourseId(t.getCourseId()).stream()
                .filter(e -> e.isUsable(access.today()) && (t.getBatchId() == null || t.getBatchId().equals(e.getBatchId()))).toList();
    }

    /** Gives the work to the students. They are told once, in the portal. */
    @Transactional
    public WorkTask publish(String id) {
        WorkTask t = require(id);
        if ("PUBLISHED".equals(t.getStatus())) return t;
        t.setStatus("PUBLISHED");
        if (t.getPublishedAt() == null) t.setPublishedAt(now());
        WorkTask saved = tasks.save(t);
        List<String> students = eligible(saved).stream().map(Enrolment::getUserId).toList();
        String what = saved.daily() ? "New daily test" : "New assignment";
        AttemptService.afterCommit(() -> students.forEach(u -> notifier.tell(u, "WORK_NEW", saved.getId(), what + ": " + saved.getTitle(),
                "Hand it in before the due time shown on its page.", "/portal/work/" + saved.getId())));
        return saved;
    }

    /** Stops submissions. What was handed in stays. */
    @Transactional
    public WorkTask close(String id) {
        WorkTask t = require(id);
        t.setStatus("CLOSED");
        return tasks.save(t);
    }

    @Transactional
    public void delete(String id) {
        WorkTask t = require(id);
        if (submissions.countByWorkId(id) > 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Students have already handed this in, so it cannot be deleted. Close it instead.");
        }
        forget(t.getAttachmentStored());
        tasks.delete(t);
    }

    public Map<String, Object> staffView(WorkTask t, List<WorkSubmission> subs, int students, Map<String, Batch> batchById) {
        long waiting = subs.stream().filter(s -> "SUBMITTED".equals(s.getStatus())).count();
        return obj("id", t.getId(), "courseId", t.getCourseId(), "batchId", t.getBatchId(),
                "batch", t.getBatchId() == null ? null : batchById.containsKey(t.getBatchId()) ? batchById.get(t.getBatchId()).getName() : "Removed batch",
                "kind", t.getKind(), "title", t.getTitle(), "instructions", t.getInstructions(), "link", t.getLink(),
                "attachmentName", t.getAttachmentName(), "attachmentSize", t.getAttachmentSize(),
                "dueAt", t.getDueAt(), "maxMarks", t.getMaxMarks(), "allowText", t.getAllowText(), "allowLink", t.getAllowLink(),
                "allowFile", t.getAllowFile(), "acceptLate", t.getAcceptLate(), "status", t.getStatus(), "publishedAt", t.getPublishedAt(),
                "overdue", "PUBLISHED".equals(t.getStatus()) && now().isAfter(t.getDueAt()),
                "students", students, "submitted", subs.size(), "toCheck", waiting,
                "checked", subs.stream().filter(s -> "CHECKED".equals(s.getStatus())).count());
    }

    public List<Map<String, Object>> forCourse(String courseId, Set<String> batchScope) {
        List<WorkTask> list = tasks.findByCourseIdOrderByDueAtDesc(courseId).stream()
                .filter(t -> batchScope == null || t.getBatchId() == null || batchScope.contains(t.getBatchId())).toList();
        Map<String, List<WorkSubmission>> subs = submissions.findByWorkIdIn(list.stream().map(WorkTask::getId).toList()).stream()
                .collect(Collectors.groupingBy(WorkSubmission::getWorkId));
        Map<String, Batch> batchById = batches.findAll().stream().collect(Collectors.toMap(Batch::getId, b -> b));
        return list.stream().map(t -> staffView(t, subs.getOrDefault(t.getId(), List.of()), eligible(t).size(), batchById)).toList();
    }

    /** Every student the work was given to, with what they handed in, those waiting to be checked first. */
    public Map<String, Object> submissionsOf(String id, Set<String> batchScope) {
        WorkTask t = require(id);
        Map<String, WorkSubmission> byUser = submissions.findByWorkId(id).stream().collect(Collectors.toMap(WorkSubmission::getUserId, s -> s, (a, b) -> a));
        Map<String, Batch> batchById = batches.findAll().stream().collect(Collectors.toMap(Batch::getId, b -> b));
        List<Map<String, Object>> rows = new ArrayList<>();
        Set<String> seen = new java.util.HashSet<>();
        for (Enrolment e : eligible(t)) {
            if (batchScope != null && (e.getBatchId() == null || !batchScope.contains(e.getBatchId()))) continue;
            seen.add(e.getUserId());
            rows.add(row(e.getUserId(), e.getBatchId(), byUser.get(e.getUserId()), batchById));
        }
        // Someone who handed it in and has since left the batch is still listed: their work is on record.
        byUser.values().stream().filter(s -> !seen.contains(s.getUserId())).forEach(s -> rows.add(row(s.getUserId(), null, s, batchById)));
        Map<String, Integer> order = Map.of("SUBMITTED", 0, "REDO", 1, "NOT_SUBMITTED", 2, "CHECKED", 3);
        rows.sort(Comparator.comparingInt((Map<String, Object> m) -> order.getOrDefault((String) m.get("status"), 9))
                .thenComparing(m -> String.valueOf(m.get("name")).toLowerCase(Locale.ROOT)));
        return obj("work", staffView(t, new ArrayList<>(byUser.values()), eligible(t).size(), batchById), "rows", rows);
    }

    private Map<String, Object> row(String userId, String batchId, WorkSubmission s, Map<String, Batch> batchById) {
        return obj("userId", userId, "name", users.findById(userId).map(User::displayNameOrEmail).orElse("Student"),
                "batch", batchId != null && batchById.containsKey(batchId) ? batchById.get(batchId).getName() : null,
                "status", s == null ? "NOT_SUBMITTED" : s.getStatus(), "submissionId", s == null ? null : s.getId(),
                "submittedAt", s == null ? null : s.getSubmittedAt(), "late", s != null && Boolean.TRUE.equals(s.getLate()),
                "text", s == null ? null : s.getText(), "link", s == null ? null : s.getLink(),
                "fileName", s == null ? null : s.getFileName(), "fileSize", s == null ? null : s.getFileSize(),
                "marks", s == null ? null : s.getMarks(), "feedback", s == null ? null : s.getFeedback(),
                "checkedAt", s == null ? null : s.getCheckedAt(), "times", s == null ? 0 : s.getTimes());
    }

    public WorkSubmission requireSubmission(String id) {
        return submissions.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "That submission no longer exists."));
    }

    /** The teacher's verdict: marks and a comment, or sent back to be done again. */
    @Transactional
    public WorkSubmission check(String submissionId, Double marks, String feedback, boolean redo, String actorId) {
        WorkSubmission s = requireSubmission(submissionId);
        WorkTask t = require(s.getWorkId());
        if (redo) {
            if (feedback == null || feedback.isBlank()) throw bad("Say what the student should change, so they know what to redo.");
            s.setStatus("REDO");
            s.setMarks(null);
        } else {
            double max = t.getMaxMarks() == null ? 0 : t.getMaxMarks();
            if (max > 0) {
                if (marks == null) throw bad("Give the marks, out of " + trim(max) + ".");
                if (marks < 0 || marks > max) throw bad("Marks are between 0 and " + trim(max) + ".");
            }
            s.setStatus("CHECKED");
            s.setMarks(max > 0 ? marks : null);
        }
        s.setFeedback(feedback == null || feedback.isBlank() ? null : feedback.strip());
        s.setCheckedById(actorId);
        s.setCheckedAt(now());
        WorkSubmission saved = submissions.save(s);
        String title = t.getTitle();
        String body = redo ? "Your teacher has asked you to do it again. Read their comment and hand it in once more."
                : t.getMaxMarks() != null && t.getMaxMarks() > 0 ? "You got " + trim(saved.getMarks()) + " out of " + trim(t.getMaxMarks()) + "." : "Your teacher has checked it.";
        // The key carries the time, so a second check after a redo is told as well.
        AttemptService.afterCommit(() -> notifier.tell(saved.getUserId(), redo ? "WORK_REDO" : "WORK_CHECKED", saved.getId() + ":" + saved.getCheckedAt().toEpochMilli(),
                (redo ? "Please redo: " : "Checked: ") + title, body, "/portal/work/" + t.getId()));
        return saved;
    }

    static String trim(Double v) {
        if (v == null) return "0";
        return v == Math.rint(v) ? String.valueOf(v.longValue()) : String.valueOf(v);
    }

    public Download staffFile(String submissionId) {
        WorkSubmission s = requireSubmission(submissionId);
        return download(s.getFileName(), s.getFileStored());
    }

    public Download attachment(WorkTask t) {
        return download(t.getAttachmentName(), t.getAttachmentStored());
    }

    // ------------------------------------------------------------------ students

    private Enrolment enrolmentFor(User student, WorkTask t) {
        return enrolments.findByUserIdAndCourseId(student.getId(), t.getCourseId())
                .filter(e -> e.isUsable(access.today()) && (t.getBatchId() == null || t.getBatchId().equals(e.getBatchId()))).orElse(null);
    }

    /** The work as one student may see it: published or closed, in their course and batch. */
    public WorkTask requireMine(User student, String id) {
        WorkTask t = tasks.findById(id).orElse(null);
        if (t == null || "DRAFT".equals(t.getStatus()) || enrolmentFor(student, t) == null) {
            throw new PortalProblem(HttpStatus.NOT_FOUND, "NOT_FOUND", "That work is not in your course, or it has been removed.");
        }
        return t;
    }

    /** TODO while it can still be handed in, MISSED once it cannot, otherwise the submission's own status. */
    String stateFor(WorkTask t, WorkSubmission s, Instant now) {
        if (s != null) return s.getStatus();
        boolean open = "PUBLISHED".equals(t.getStatus()) && (now.isBefore(t.getDueAt()) || Boolean.TRUE.equals(t.getAcceptLate()));
        if (!open) return "MISSED";
        return now.isAfter(t.getDueAt()) ? "OVERDUE" : "TODO";
    }

    private Map<String, Object> studentView(WorkTask t, WorkSubmission s, boolean full) {
        Instant now = now();
        String state = stateFor(t, s, now);
        boolean canSubmit = "PUBLISHED".equals(t.getStatus()) && (now.isBefore(t.getDueAt()) || Boolean.TRUE.equals(t.getAcceptLate()))
                && (s == null || !"CHECKED".equals(s.getStatus()));
        Map<String, Object> out = obj("id", t.getId(), "kind", t.getKind(), "title", t.getTitle(),
                "course", courses.findById(t.getCourseId()).map(c -> c.getName().trim()).orElse("Course"),
                "dueAt", t.getDueAt(), "maxMarks", t.getMaxMarks(), "state", state, "canSubmit", canSubmit,
                "late", s != null && Boolean.TRUE.equals(s.getLate()), "submittedAt", s == null ? null : s.getSubmittedAt(),
                "marks", s == null ? null : s.getMarks(), "closed", "CLOSED".equals(t.getStatus()));
        if (!full) return out;
        out.put("instructions", t.getInstructions());
        out.put("link", t.getLink());
        out.put("attachmentName", t.getAttachmentName());
        out.put("attachmentSize", t.getAttachmentSize());
        out.put("allowText", t.getAllowText());
        out.put("allowLink", t.getAllowLink());
        out.put("allowFile", t.getAllowFile());
        out.put("acceptLate", t.getAcceptLate());
        out.put("maxFileMb", MAX_STUDENT_FILE / (1024 * 1024));
        out.put("serverNow", now);
        out.put("submission", s == null ? null : obj("text", s.getText(), "link", s.getLink(), "fileName", s.getFileName(), "fileSize", s.getFileSize(),
                "submittedAt", s.getSubmittedAt(), "late", Boolean.TRUE.equals(s.getLate()), "status", s.getStatus(), "marks", s.getMarks(),
                "feedback", s.getFeedback(), "checkedAt", s.getCheckedAt(), "times", s.getTimes()));
        return out;
    }

    /** Everything set for this student, newest due date first, with counts for the top of the page. */
    public Map<String, Object> mine(User student) {
        List<Enrolment> mine = enrolments.findByUserId(student.getId()).stream().filter(e -> e.isUsable(access.today())).toList();
        Map<String, Enrolment> byCourse = mine.stream().collect(Collectors.toMap(Enrolment::getCourseId, e -> e, (a, b) -> a));
        Map<String, WorkSubmission> subs = submissions.findByUserId(student.getId()).stream().collect(Collectors.toMap(WorkSubmission::getWorkId, s -> s, (a, b) -> a));
        List<WorkTask> list = byCourse.isEmpty() ? List.of() : tasks.findByCourseIdInAndStatusIn(byCourse.keySet(), List.of("PUBLISHED", "CLOSED")).stream()
                .filter(t -> t.getBatchId() == null || t.getBatchId().equals(byCourse.get(t.getCourseId()).getBatchId()))
                .sorted(Comparator.comparing(WorkTask::getDueAt).reversed()).toList();
        List<Map<String, Object>> items = list.stream().map(t -> studentView(t, subs.get(t.getId()), false)).toList();
        java.util.function.Function<String, Map<String, Object>> count = kind -> {
            List<Map<String, Object>> of = items.stream().filter(i -> kind.equals(i.get("kind"))).toList();
            return obj("total", of.size(),
                    "todo", of.stream().filter(i -> Set.of("TODO", "OVERDUE", "REDO").contains((String) i.get("state"))).count(),
                    "waiting", of.stream().filter(i -> "SUBMITTED".equals(i.get("state"))).count(),
                    "checked", of.stream().filter(i -> "CHECKED".equals(i.get("state"))).count(),
                    "missed", of.stream().filter(i -> "MISSED".equals(i.get("state"))).count());
        };
        return obj("items", items, "daily", count.apply("DAILY"), "assignment", count.apply("ASSIGNMENT"), "serverNow", now());
    }

    public Map<String, Object> one(User student, String id) {
        WorkTask t = requireMine(student, id);
        return studentView(t, submissions.findByWorkIdAndUserId(id, student.getId()).orElse(null), true);
    }

    /**
     * Hands the work in, or replaces what was handed in before. Whatever is given this time is
     * the whole submission: a new file replaces the old one, and so does new text or a new link.
     */
    @Transactional
    public Map<String, Object> submit(User student, String id, String text, String link, MultipartFile file, boolean keepFile) {
        WorkTask t = requireMine(student, id);
        Instant now = now();
        if (!"PUBLISHED".equals(t.getStatus())) {
            throw new PortalProblem(HttpStatus.CONFLICT, "CLOSED", "This work is closed, so nothing more can be handed in.");
        }
        boolean late = now.isAfter(t.getDueAt());
        // A minute of grace: a student who pressed Submit on time is not shut out by a slow upload.
        if (late && !Boolean.TRUE.equals(t.getAcceptLate()) && now.isAfter(t.getDueAt().plus(Duration.ofMinutes(1)))) {
            throw new PortalProblem(HttpStatus.CONFLICT, "LATE", "The due time has passed and late work is not being taken for this one. Speak to your teacher.");
        }
        WorkSubmission s = submissions.findByWorkIdAndUserId(id, student.getId()).orElse(null);
        if (s != null && "CHECKED".equals(s.getStatus())) {
            throw new PortalProblem(HttpStatus.CONFLICT, "CHECKED", "Your teacher has already checked this. Ask them to send it back if you want to redo it.");
        }
        String answer = text == null || text.isBlank() ? null : text.strip();
        if (answer != null && !Boolean.TRUE.equals(t.getAllowText())) answer = null;
        if (answer != null && answer.length() > 20_000) throw new PortalProblem(HttpStatus.BAD_REQUEST, "TOO_LONG", "That answer is too long to type here. Upload it as a file instead.");
        String url = Boolean.TRUE.equals(t.getAllowLink()) ? checkLink(link) : null;
        boolean hasNewFile = file != null && !file.isEmpty();
        if (hasNewFile && !Boolean.TRUE.equals(t.getAllowFile())) throw new PortalProblem(HttpStatus.BAD_REQUEST, "NO_FILES", "Files are not being taken for this one.");
        boolean keeps = keepFile && s != null && s.getFileStored() != null && !hasNewFile;
        if (answer == null && url == null && !hasNewFile && !keeps) {
            throw new PortalProblem(HttpStatus.BAD_REQUEST, "EMPTY", "There is nothing to hand in yet. Add your answer, a link or a file.");
        }
        Stored stored = hasNewFile ? store(file, MAX_STUDENT_FILE) : null;
        if (s == null) {
            s = WorkSubmission.builder().id(UUID.randomUUID().toString()).workId(id).userId(student.getId()).times(0).build();
        }
        if (stored != null || !keeps) {
            forget(s.getFileStored());
            s.setFileName(stored == null ? null : stored.name());
            s.setFileStored(stored == null ? null : stored.stored());
            s.setFileSize(stored == null ? null : stored.size());
        }
        s.setText(answer);
        s.setLink(url);
        s.setSubmittedAt(now);
        s.setLate(late);
        s.setStatus("SUBMITTED");
        s.setMarks(null);
        s.setTimes((s.getTimes() == null ? 0 : s.getTimes()) + 1);
        submissions.save(s);
        return studentView(t, s, true);
    }

    public Download myFile(User student, String id) {
        requireMine(student, id);
        WorkSubmission s = submissions.findByWorkIdAndUserId(id, student.getId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "You have not uploaded a file for this."));
        return download(s.getFileName(), s.getFileStored());
    }

    public Download attachmentFor(User student, String id) {
        return attachment(requireMine(student, id));
    }
}
