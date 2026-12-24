# Student assessment portal — implementation checklist

Branch `feature/student-portal` in both repos (backend here, front end in
`../devanshedutech-frontend`). Nothing here is deployed. The feature is off unless
`PORTAL_ENABLED=true` (server) and `VITE_PORTAL_ENABLED=true` (front-end build).

## What the audit found (2026-12-24)

| Area | Exists | Used / extended by the portal |
|---|---|---|
| Framework | Spring Boot 4.2, Java 17 target, JPA, `ddl-auto: update` (no Flyway) | New tables only, all prefixed `portal_` |
| Login | Staff only: email + password or Google, JDBC sessions, CSRF cookie | Same login and session; students are `users` rows with role `STUDENT` |
| Roles | `Role` enum + `Permission` + `RolePermissions` | Added `STUDENT`, `INSTRUCTOR`, `REVIEWER`; permissions `ASSESSMENT_VIEW/MANAGE/GRADE` |
| Students | None. A student is a CRM `Lead` at stage `ENROLLED` (24 live) | `portal_students` links a user to its lead |
| Enrolment | One course + one batch on the lead; no amounts | `portal_enrolments`: many courses per student, FREE/PAID, expiry |
| Courses / batches | `courses` (16), `batches` (1 live) | Read as they are; tests hang off the real course and batch ids |
| Modules / lessons | None | Tests carry `module` and `topic` as text until lessons exist |
| Payments | None in code (fee plan text only) | Access follows the enrolment row, set by staff |
| Notifications | WhatsApp channel + in-app staff notifications | Phase 4 |
| Tests | JUnit 5 + Mockito, H2 in PostgreSQL mode; vitest on the front end | Same |
| Hosting | One Hostinger VPS, Docker Compose, Caddy | Runner (Phase 2) is a separate container |

## Decisions (small ones made without asking)

- Students sign in with **mobile number or email + password**. Staff create the login from
  an enrolled lead; a one-time password is shown once. Google works when the Gmail matches.
- A student with no email gets `<mobile>@students.devanshedutech.invalid` as the account
  address; they never see it.
- Late start: the deadline is `min(start + duration, hard close)`, plus any extra time.
- Ranked tests use the **first** graded official attempt unless the test says `BEST`.
- Equal scores share a rank (1, 2, 2, 4). Percentile = `100 × (people scoring strictly
  lower) ÷ (eligible people)`, one decimal.
- Peers appear under an alias (`Learner-XXXX`); a student always sees their own row.
- Integrity: first incident = visible warning; at the threshold the attempt is flagged for
  instructor review. Nothing is auto-submitted unless a test turns that on and says so.
- Question content, options, marks and keys are frozen into the attempt at start.

## Phases

### Phase 1 — login, enrolment, dashboard, theory exam, results, rankings: DONE (2026-12-24)
Verified by 542 backend tests, 197 front-end tests, and a browser walk as student and as
instructor against a local PostgreSQL (scripts kept out of the repo).

- [x] Roles, permissions, feature flag
- [x] Student accounts from leads, enrolments, staff course scope (API; no screen yet for scope)
- [x] Question bank (versioned), series, test builder, validate / publish / close / release
- [x] Attempt engine: start, lease, frozen paper, autosave with revisions, submit, expiry job
- [x] Scoring (all theory types) and manual marking
- [x] Integrity events with merging and thresholds
- [x] Results, test / series / batch / course ranks, exemptions (API), regrade history
- [x] Front end: portal shell, login, dashboard, course, test details, exam, result, ranks
- [x] Front end: staff Tests tab (students, question bank, builder, monitor, marking, regrade)
- [x] Dev-only demo data; tests; build + lint green

Not built yet, on purpose, and where each belongs:
- Section timers (config field exists, not enforced) and time-per-section in results: phase 4
- Practice extras: hints, bookmarks, personal mistake list, lesson links (no lessons exist): phase 4
- Bulk CSV import of questions; question review workflow: phase 4
- Screens for exemptions and for assigning instructors to courses (both work by API): phase 4
- Accessibility exception to the strict-mode clipboard block, per student: phase 4
- Review requests from the student's side (today: they tell the instructor): phase 4
- WhatsApp reminders, receipts and result notices: phase 4
- Course-wide board counts other-batch students as missing a batch-only series: fix in phase 4

### Phase 2 — isolated runner, coding console, PostgreSQL lab: DONE (2026-12-24)
- [x] `runner/`: separate service, code sandbox image, sandbox PostgreSQL, compose file, README,
      `runner/tests/selftest.py` (50 checks incl. escape attempts, all passing locally)
- [x] Server: `Runner` interface + `HttpRunner`, `CodeGrader`, `SqlGrader` (pure, unit-tested),
      `LabGrading`, `LabService` (run / samples / submit for grading / SQL run + reset),
      `JobWorker` + `portal_jobs` (durable grading queue with retry, then a person)
- [x] Lab questions are verified against their own reference on save; publish is blocked
      until that passes and the runner is reachable
- [x] Screens: coding console, SQL lab, lab results, staff editors, runner status banner
- [x] `PortalLabLiveTest` (5 tests, needs `RUNNER_URL`/`RUNNER_TOKEN`), browser walk of both labs
Open: per-course language defaults (today: per question), keyboard shortcut list in the UI.

### Phase 3 — dataset viewer, notebook, guided model builder, private evaluation: NOT STARTED
### Phase 4 — analytics, live monitor polish, appeals, notifications, accessibility, load tests: NOT STARTED

## Routes

Student: `/portal` (dashboard), `/portal/login?next=…`, `/portal/course/:idOrSlug`,
`/portal/course/:id/rankings`, `/portal/test/:id`, `/portal/test/:id/exam`,
`/portal/result/:attemptId`, `/portal/password`.
Staff: `/admin` → **Tests** (needs `ASSESSMENT_VIEW`).

## Run it locally

```
createdb devanshedutech_portal_dev
DATABASE_URL=jdbc:postgresql://localhost:5432/devanshedutech_portal_dev DATABASE_USERNAME=$USER \
DATABASE_PASSWORD= PORTAL_ENABLED=true PORTAL_DEMO_DATA=true COOKIE_SECURE=false \
WHATSAPP_WELCOME_ENABLED=false LADDER_ENABLED=false WHATSAPP_AUTO_REPLY=false \
java -jar target/backend-springboot-0.0.1-SNAPSHOT.jar
# in ../devanshedutech-frontend
VITE_PORTAL_ENABLED=true npx vite --port 5173
```
Demo sign-ins are printed in the backend log. Demo data is refused on a non-local database.

## Known limits (by design of a normal web page)

A browser cannot prove a student stayed in one tab, and cannot stop a second device, a phone
camera or a screenshot. Leaving the page, leaving fullscreen and a second session are
recorded with server times and shown to the instructor; a lost-focus event alone never
counts. No camera, microphone or screen recording is used. Stronger control would need a
managed device or a lockdown browser, which is a separate integration.

## Environment variables (names only)

- `PORTAL_ENABLED` — turns the API on (default `false`)
- `PORTAL_DEMO_DATA` — seeds synthetic demo data; development only (default `false`)
- `VITE_PORTAL_ENABLED` — shows the portal links in the front-end build
- `RUNNER_URL`, `RUNNER_TOKEN` — the code runner (server side). Empty = labs off, and they say so
- `RUNNER_GRADING_THREADS`, `RUNNER_INTERACTIVE` — how much of the runner grading and live runs may use
- Runner's own: `RUNNER_TOKEN`, `SANDBOX_PG_PASSWORD`, `RUNNER_CONCURRENCY`, `SANDBOX_RUNTIME`

## Rollback

Set `PORTAL_ENABLED=false` and restart the backend; rebuild the front end without
`VITE_PORTAL_ENABLED`. The `portal_*` tables can stay, or be dropped with
`deploy/portal-drop.sql`. Student accounts: `delete from users where role = 'STUDENT'`.
