package com.devanshedutech.portal.web;

import com.devanshedutech.model.Permission;
import com.devanshedutech.model.User;
import com.devanshedutech.portal.model.Assessment;
import com.devanshedutech.portal.model.Paper;
import com.devanshedutech.portal.service.PortalAccess;
import com.devanshedutech.portal.service.QuickTest;
import com.devanshedutech.portal.service.TestBuilder;
import com.devanshedutech.portal.service.TestSharing;
import com.devanshedutech.service.AuditService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Set;

/** The one-screen test maker: ready tables, "try it" for a program or a query, and the test itself. */
@RestController
@RequestMapping("/api/portal/admin/quick")
@PreAuthorize("hasAuthority('PERM_ASSESSMENT_MANAGE')")
public class QuickTestController {

    private final PortalAccess access;
    private final QuickTest quick;
    private final TestSharing sharing;
    private final TestBuilder builder;
    private final AuditService audit;

    public QuickTestController(PortalAccess access, QuickTest quick, TestSharing sharing, TestBuilder builder, AuditService audit) {
        this.access = access;
        this.quick = quick;
        this.sharing = sharing;
        this.builder = builder;
        this.audit = audit;
    }

    @GetMapping("/sql-tables")
    public List<QuickTest.TableSet> tables(@RequestParam String courseId, Authentication auth) {
        access.requireCourse(auth, Permission.ASSESSMENT_MANAGE, courseId);
        return quick.tableSets();
    }

    public record CsvTables(String courseId, List<QuickTest.CsvTable> tables) {}

    @PostMapping("/sql-tables/csv")
    public QuickTest.TableSet csvTables(@RequestBody CsvTables body, Authentication auth) {
        access.requireCourse(auth, Permission.ASSESSMENT_MANAGE, body.courseId() == null ? "" : body.courseId());
        return quick.fromCsv(body.tables());
    }

    public record TrySql(String courseId, List<Paper.Fixture> fixtures, String query) {}

    @PostMapping("/try-sql")
    public QuickTest.SqlTry trySql(@RequestBody TrySql body, Authentication auth) {
        access.requireCourse(auth, Permission.ASSESSMENT_MANAGE, body.courseId() == null ? "" : body.courseId());
        return quick.trySql(body.fixtures(), body.query());
    }

    public record TryCode(String courseId, String language, String source, List<String> inputs) {}

    @PostMapping("/try-code")
    public List<QuickTest.CodeTry> tryCode(@RequestBody TryCode body, Authentication auth) {
        access.requireCourse(auth, Permission.ASSESSMENT_MANAGE, body.courseId() == null ? "" : body.courseId());
        return quick.tryCode(body.language(), body.source(), body.inputs());
    }

    @PostMapping("/test")
    public QuickTest.Made make(@RequestBody QuickTest.Input body, Authentication auth) {
        User actor = access.requireCourse(auth, Permission.ASSESSMENT_MANAGE, body.courseId() == null ? "" : body.courseId());
        return quick.make(body, actor.getId());
    }

    /**
     * Gives a test that exists to more students: other batches of its course, or another course.
     * The member of staff must be allowed to manage tests in both courses, and in every batch named.
     */
    @PostMapping("/tests/{id}/give")
    public TestSharing.Result give(@PathVariable String id, @RequestBody TestSharing.Input body, Authentication auth, HttpServletRequest request) {
        Assessment t = builder.requireTest(id);
        access.requireCourse(auth, Permission.ASSESSMENT_MANAGE, t.getCourseId());
        String target = body.courseId() == null || body.courseId().isBlank() ? t.getCourseId() : body.courseId();
        User actor = access.requireCourse(auth, Permission.ASSESSMENT_MANAGE, target);
        Set<String> mine = access.batchScope(auth, target);
        if (mine != null && (body.batchIds() == null || body.batchIds().isEmpty() || !mine.containsAll(body.batchIds()))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You can give a test only to the batches you teach. Tick those batches.");
        }
        TestSharing.Result made = sharing.give(id, body, actor.getId());
        audit.record(actor, "PORTAL_TEST_GIVEN_TO_MORE", "TEST", id, t.getTitle() + " → " + made.course() + ", "
                + (made.given().size() == 1 && made.given().get(0).batch() == null ? "every student" : made.given().size() + " batch(es)")
                + ", " + made.status(), request);
        return made;
    }
}
