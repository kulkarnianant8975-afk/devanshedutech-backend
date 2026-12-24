package com.devanshedutech.portal.runner;

import com.devanshedutech.portal.model.Paper;
import com.devanshedutech.portal.service.Json;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Talks to the runner service over HTTP with a shared token. */
@Slf4j
@Component
public class HttpRunner implements Runner {

    private final String url;
    private final String token;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).build();
    private volatile Health cached;
    private volatile Instant cachedAt = Instant.EPOCH;

    public HttpRunner(@Value("${app.portal.runner.url:}") String url, @Value("${app.portal.runner.token:}") String token) {
        this.url = url == null ? "" : url.trim().replaceAll("/+$", "");
        this.token = token == null ? "" : token.trim();
    }

    record HealthBody(Boolean ok, List<String> languages, Boolean sql, Boolean ds, List<String> problems) {}
    record GradeBody(Boolean ok, List<SqlGradeEntry> results) {}

    private boolean configured() {
        return !url.isBlank() && !token.isBlank();
    }

    /** Asked often (every lab page), so the answer is kept for a few seconds. */
    @Override
    public Health health() {
        if (!configured()) {
            return Health.off("The code runner is not set up on this server (RUNNER_URL and RUNNER_TOKEN).");
        }
        Health now = cached;
        if (now != null && Duration.between(cachedAt, Instant.now()).getSeconds() < 15) return now;
        try {
            HttpResponse<String> r = http.send(HttpRequest.newBuilder(URI.create(url + "/health"))
                    .timeout(Duration.ofSeconds(5)).header("X-Runner-Token", token).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            if (r.statusCode() != 200) throw new Unavailable("status " + r.statusCode());
            HealthBody body = Json.read(r.body(), HealthBody.class);
            now = new Health(true, true, body.languages() == null ? List.of() : body.languages(),
                    Boolean.TRUE.equals(body.sql()), Boolean.TRUE.equals(body.ds()),
                    body.problems() == null ? List.of() : body.problems());
        } catch (Exception e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            now = new Health(true, false, List.of(), false, false,
                    List.of("The code runner is not answering. Labs are paused until it is back."));
        }
        cached = now;
        cachedAt = Instant.now();
        return now;
    }

    private <T> T post(String path, Object body, Class<T> type, int timeoutSeconds) {
        if (!configured()) throw new Unavailable("The code runner is not set up.");
        try {
            HttpResponse<String> r = http.send(HttpRequest.newBuilder(URI.create(url + path))
                    .timeout(Duration.ofSeconds(timeoutSeconds)).header("X-Runner-Token", token)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(Json.write(body))).build(),
                    HttpResponse.BodyHandlers.ofString());
            if (r.statusCode() != 200) {
                cachedAt = Instant.EPOCH;
                throw new Unavailable("The code runner refused the job (" + r.statusCode() + ").");
            }
            return Json.read(r.body(), type);
        } catch (Unavailable e) {
            throw e;
        } catch (Exception e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            cachedAt = Instant.EPOCH;
            throw new Unavailable("The code runner could not be reached.");
        }
    }

    private static Map<String, Object> obj(Object... pairs) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) if (pairs[i + 1] != null) out.put((String) pairs[i], pairs[i + 1]);
        return out;
    }

    @Override
    public CodeResult code(String language, String source, List<CaseInput> cases, int timeMs, int memoryMb) {
        int seconds = 60 + cases.size() * (timeMs / 1000 + 4);
        return post("/code", obj("language", language, "source", source, "cases", cases, "timeMs", timeMs, "memoryMb", memoryMb),
                CodeResult.class, seconds);
    }

    @Override
    public SqlResult sqlRun(String env, String setup, String sql, String mode, int maxRows, boolean reset) {
        return post("/sql/run", obj("env", env, "fixture", obj("setup", setup), "sql", sql, "mode", mode,
                "maxRows", maxRows, "reset", reset), SqlResult.class, 40);
    }

    @Override
    public void sqlReset(String env) {
        post("/sql/reset", obj("env", env), Map.class, 30);
    }

    @Override
    public List<SqlGradeEntry> sqlGrade(List<Paper.Fixture> fixtures, String mode, String student, String reference,
                                        String check, int maxRows) {
        GradeBody body = post("/sql/grade", obj("fixtures", fixtures, "mode", mode, "student", student,
                "reference", reference, "check", check, "maxRows", maxRows), GradeBody.class, 30 + fixtures.size() * 30);
        return body == null || body.results() == null ? List.of() : body.results();
    }

    @Override
    public Describe sqlDescribe(String setup) {
        return post("/sql/describe", obj("fixture", obj("setup", setup)), Describe.class, 40);
    }

    @Override
    public DsReply dsOpen(String session, Map<String, String> files, String preload) {
        return post("/ds/open", obj("session", session, "files", files, "preload", preload), DsReply.class, 120);
    }

    @Override
    public DsReply dsExec(String session, String code, int timeoutSeconds) {
        return post("/ds/exec", obj("session", session, "code", code, "timeoutSeconds", timeoutSeconds), DsReply.class, timeoutSeconds + 15);
    }

    @Override
    public void dsInterrupt(String session) {
        post("/ds/interrupt", obj("session", session), Map.class, 15);
    }

    @Override
    public void dsClose(String session) {
        post("/ds/close", obj("session", session), Map.class, 30);
    }

    @Override
    public DsRerun dsRerun(Map<String, String> files, String preload, List<String> cells, String collect, int timeoutSeconds) {
        return post("/ds/rerun", obj("files", files, "preload", preload, "cells", cells, "collect", collect,
                "timeoutSeconds", timeoutSeconds), DsRerun.class, timeoutSeconds + 120);
    }
}
