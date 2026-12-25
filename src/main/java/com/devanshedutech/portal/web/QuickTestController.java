package com.devanshedutech.portal.web;

import com.devanshedutech.model.Permission;
import com.devanshedutech.model.User;
import com.devanshedutech.portal.model.Paper;
import com.devanshedutech.portal.service.PortalAccess;
import com.devanshedutech.portal.service.QuickTest;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** The one-screen test maker: ready tables, "try it" for a program or a query, and the test itself. */
@RestController
@RequestMapping("/api/portal/admin/quick")
@PreAuthorize("hasAuthority('PERM_ASSESSMENT_MANAGE')")
public class QuickTestController {

    private final PortalAccess access;
    private final QuickTest quick;

    public QuickTestController(PortalAccess access, QuickTest quick) {
        this.access = access;
        this.quick = quick;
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
}
