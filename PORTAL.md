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

### Phase 1 — login, enrolment, dashboard, theory exam, results, rankings
- [ ] Roles, permissions, feature flag
- [ ] Student accounts from leads, enrolments, staff course scope
- [ ] Question bank (versioned), series, test builder, validate / publish / close / release
- [ ] Attempt engine: start, lease, frozen paper, autosave with revisions, submit, expiry job
- [ ] Scoring (all theory types) and manual marking
- [ ] Integrity events with merging and thresholds
- [ ] Results, test / series / batch / course ranks, exemptions, regrade history
- [ ] Front end: portal shell, login, dashboard, course, test details, exam, result, ranks
- [ ] Front end: staff Tests tab
- [ ] Dev-only demo data; tests; build + lint green

### Phase 2 — isolated runner, coding console, PostgreSQL lab
### Phase 3 — dataset viewer, notebook, guided model builder, private evaluation
### Phase 4 — analytics, live monitor, appeals, notifications, accessibility, load tests

## Environment variables (names only)

- `PORTAL_ENABLED` — turns the API on (default `false`)
- `PORTAL_DEMO_DATA` — seeds synthetic demo data; development only (default `false`)
- `VITE_PORTAL_ENABLED` — shows the portal links in the front-end build

## Rollback

Set `PORTAL_ENABLED=false` and restart the backend; rebuild the front end without
`VITE_PORTAL_ENABLED`. The `portal_*` tables can stay, or be dropped with
`deploy/portal-drop.sql`. Student accounts: `delete from users where role = 'STUDENT'`.
