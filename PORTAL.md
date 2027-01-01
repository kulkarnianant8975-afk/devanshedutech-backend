# Student assessment portal — implementation checklist

Branch `feature/student-portal` in both repos (backend here, front end in
`../devanshedutech-frontend`), pushed to GitHub. **Live since 2026-12-24** on
www.devanshedutech.com with `PORTAL_ENABLED=true` and the front end built with
`VITE_PORTAL_ENABLED=true`.

## What is live (2026-12-24)

| Piece | On the server (`/srv/devanshedutech`) | Undo |
|---|---|---|
| Backend | image `devanshedutech-backend:20270101-portal17`, `BACKEND_TAG` in `.env` | `backups/pre-20270101-portal17/rollback.sh` (backend back to portal15 and front end to portal16; tests opened again stay open until their closing time); `backups/pre-20261228-portal15/rollback.sh` (backend back to portal13 and front end to portal14; tests already given stay); `backups/pre-20261226-portal13/rollback.sh` (to portal12; not while an exam is open); `backups/pre-20261224-portal4/rollback.sh` (two back); `backups/pre-20261224-portal3/rollback.sh` (two back); `backups/pre-20261224-portal2/rollback.sh` (back to the first portal release); `backups/pre-20261224-portal/rollback.sh` (back to before the portal) |
| Front end | `frontend/releases/20270101-portal17` ("Open it again"; it also carries portal16's ₹999 demo price, `src/config/demoOffer.ts`) | `backups/pre-20270101-portal17/rollback.sh` (with the backend, see above); `backups/pre-20261229-portal16/rollback.sh` (front end back to portal15); `backups/pre-20261228-portal15/rollback.sh` (with the backend, see above); `backups/pre-20261228-portal14/rollback.sh` (front end back to portal13); otherwise the same scripts; `backups/pre-fe-20261224-portal/rollback.sh` for before the portal |
| Runner | `runner/` (compose project `devansh-runner`, with `docker-compose.server.yml`) | `docker compose -f docker-compose.yml -f docker-compose.server.yml down` there |
| Database | 23 `portal_*` tables added (files handed in and camera photos live in the `media` volume under `portal-work/` and `portal-camera/`, not in the database dump); dumps from before each release in `backups/pre-20261224-portal*/database.dump` | `deploy/portal-drop.sql` |

Content on live, added at start-up by `PORTAL_INSTALL_PACKS` (through the ordinary test builder):
- **Sample tests** in Full Stack Python Development (course `3`): practice, quiz, coding and SQL lab.
- **30-day data practice** in Data Analytics with Gen AI: a basics check, SQL lab 1 (customers,
  orders, employees; 10 questions), SQL lab 2 (messy orders and an A/B test; 8 questions), and
  two projects (house rent, R²; telecom churn, F1). Built on the institute's own datasets, which
  are packed into the build from `src/main/resources/portal-packs/thirty-day/` and are **not in
  git**: copy them there before building, or the pack is simply not offered.
- A test student, `test.student@devanshedutech.com`, enrolled in both courses. Remove it
  (Tests → Students → Access: Removed) before real ranks matter.

Verified on live on 2026-12-24 as that student: sign-in, profile, dashboard, a query on the
practice database through the live runner, marking (4 of 4) and the result page.

Runner settings on the server: 2 code sandboxes at once, 3 notebooks open at once at 512 MB
each, default `runc` runtime. Its self-test passed there (49 checks). The portal started with
no real students: logins are created by staff from enrolled leads.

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
- Integrity (owner's rule, 2026-12-24): every time a student leaves the test they are warned; at 3
  the attempt is flagged for the instructor; **at 5 the test is submitted automatically** with what
  was saved, which is still marked. Per test: `autoSubmitAfter` (0 = never). Only leaving counts
  (tab or app switch, leaving fullscreen in a strict exam, a second session); a lost connection
  or lost focus never does. Students are told before they start. Staff see it in the monitor,
  on the attempt, and in Marking → "Students who kept leaving the test"; setting the attempt
  aside allows a retake.
- Question content, options, marks and keys are frozen into the attempt at start.

- Adding students (2026-12-24): staff add a student from one form in Tests → Students (name, a mobile
  number or email, optional batch, password made or typed); the CRM is not needed. A batch named in
  that form is created as RUNNING so CRM follow-ups never offer it as an upcoming intake.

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

Everything this phase left for later was built in phase 4 (see below).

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

### Phase 3 — dataset viewer, notebook, guided model builder, private evaluation: DONE (2026-12-24)
- [x] `portal_datasets`: a CSV is split once with a fixed seed into a training part (with the
      target), a test part (without it) and private labels that never leave the server
- [x] Dataset viewer: paging, search, sort, filter, per-column summary and charts, all server-side
- [x] Notebook cells run in a separate data science sandbox (`runner/sandbox-ds`, pinned
      numpy / pandas / scikit-learn / matplotlib); state, tables, charts, tracebacks, interrupt
- [x] Guided model builder writes ordinary scikit-learn code into the notebook
- [x] Grading re-runs the notebook from clean, reads `predictions`, scores by row id against the
      private labels (accuracy, F1, ROC-AUC, MAE, RMSE, R²); marks are linear between two bounds
- [x] No uploaded or pickled model is ever loaded by the web application

### Phase 4 — analytics, appeals, notifications, accessibility, load: DONE (2026-12-24)
- [x] Section timers: a section with its own limit locks on the server's clock from when it is
      first opened; time per section is recorded and shown with the result
- [x] Approved adjustments per student: extra time (percent), clipboard allowed in strict exams
- [x] Notices inside the portal (receipt, results out, opens tomorrow, closing in 3 hours,
      review reply), each sent once; optional WhatsApp copy, off by default
- [x] Integrity events are deleted after a retention period (180 days by default)
- [x] Review requests: student asks after results, staff reply once, marks change only through
      the audited marking step
- [x] Per-test analytics, not-started list with "Excuse", formula-safe CSV export (audited)
- [x] Question import from CSV with a preview that saves nothing
- [x] Practice: hints on request, bookmarks, review list (bookmarks + questions that lost marks)
- [x] Screens for instructor course assignment (admins) and exemptions
- [x] Course-wide rank no longer counts another batch's test as a miss
- [x] Student sign-in limit raised to fit a computer lab on one network address (150 a minute)
- [x] Marketing tags (Google Tag Manager, Meta Pixel) are not loaded on `/portal` pages
- [x] Accessibility pass (keyboard-only exam, dialogs keep focus, names on every control,
      200% zoom and 360 px phone without sideways scrolling)
- [x] Load test: `loadtest/portal-load.mjs`, results in `loadtest/README.md`

Verified by 578 backend tests (0 failures, live runner tests included), 201 front-end tests,
lint with 0 errors, production builds with the portal on and off, and browser walks of every
phase against a local PostgreSQL and a local runner.

### Phase 5 — practice area (2026-12-24, owner's request: "like HackerRank, apart from live tests")
- [x] Tracks: Python, Java, C, C++, JavaScript (32 problems in 4 stages, the same problems in every
      language) and SQL (32 problems in 5 stages on the institute's practice data)
- [x] Stages open one after another: 70% of a stage solved opens the next (6 of 8)
- [x] Points by difficulty (10 / 20 / 30), part points for part of the tests, best result kept;
      a leaderboard under nicknames
- [x] Open to every student with a login; tracks that suit their course are listed first.
      Non-coding courses (Tally, Excel, CCC, soft skills, marketing) have no practice yet, by
      the owner's choice
- [x] Content lives in `src/main/resources/portal-practice/` (`coding.json` is generated, with
      its expected outputs, by `tools/practice/build_catalogue.py`; `sql.json` is written by
      hand). Tables: `portal_practice_progress`, `portal_practice_submissions`
- [x] `PracticeTest` (rules, no runner) and two live tests: every problem accepts its own
      reference in the real runner; C, C++, Java and JavaScript solutions are accepted too
Routes: `/portal/practice`, `/portal/practice/:track`, `/portal/practice/:track/:problem`.
Live since 2026-12-24 (release portal5); checked there as the test student: Python, C, Java and
SQL problems accepted through the live runner, a locked problem refused, part points given.
Not built: an editor for staff to add their own practice problems (today they are added to
the two JSON files and shipped with a release).

### Phase 6 — daily tests and assignments, edit student (2026-12-24, owner's request)

Owner's words: "Test means its daily assignment that they have to submit"; hand in by typing,
a link or a file; the teacher checks by hand. Internship/Job section and the live student
tracker were asked for in the same message and put off by the owner ("we will add this later").

- [x] `portal_work` (the task: course, optional batch, kind DAILY or ASSIGNMENT, instructions,
      optional link and file, due time, marks, which ways to hand in, late work yes/no,
      DRAFT → PUBLISHED → CLOSED) and `portal_work_submissions` (one row per student per task;
      text, link, file, late flag, SUBMITTED / CHECKED / REDO, marks, comment)
- [x] Student: "My work" in the menu (tabs Daily tests / Assignments), a page per task with the
      hand-in form, the teacher's marks and comment, "do it again"; a "To hand in" card on the
      dashboard; notices for new work, checked, sent back
- [x] Staff: tab "Daily tests & assignments" in Admin → Tests. Numbered form with a line of
      help under every field; quick due-time buttons; save for later or give at once; a checking
      screen that opens the first one waiting; marks or "send back to redo"
- [x] Files: kept in the media folder (`app.crm.media-dir`, the `media` volume on the server)
      under `portal-work/`, named by a random id. They are NOT in the nightly database dump.
      Sent only as downloads (octet-stream, nosniff) to the student who owns them and to staff of
      that course. Allowed types are a fixed list; 10 MB for a student, 20 MB for staff.
      Links must start with http:// or https://
- [x] Edit student (Students tab → Edit): name, mobile, email, move to another course, be on
      two courses, take off a course. `PUT /api/portal/admin/students/{userId}`; a mobile or
      email another account uses is refused
- [x] Datasets form: every field numbered, with what to put in it and an example
- [x] `WorkTest` (5 tests); full suite 595 passing with the runner; browser walkthrough of the
      whole path as teacher and student, and of Edit student

Live since 2026-12-24 (release portal6); checked there as the test student: "My work" answers
200, the staff work list and Edit student are refused to a student (403), practice and the
dashboard still answer, the media folder is writable, 0 errors in the log after start.

### Phase 7 — a dataset to students in one step (2026-12-24, owner's request)

Owner tried the three-step path (dataset, then a question, then a test) on the live site, added
the dataset under one course and looked for it under another, and said: "if the developer gets
confused, what about the instructor. It will be very easy to understand."

- [x] `ProjectMaker`: `POST /api/portal/admin/datasets/{id}/project` (name, marks, minutes,
      batch; all optional). Writes the question, the starter notebook, the series
      "Data science projects" and a published practice test (5 tries, best counts)
- [x] Marking is set from the data, never guessed: no marks at the score of a plain guess
      (most common answer or the average, scored here on the held-back rows), full marks at the
      score of a standard model (logistic or linear regression on every usable column, run once
      in the sandbox). Accuracy for a category, R² for a number. If the sandbox is down, or the
      model is no better than the guess, nothing is made and the reason is shown
- [x] Datasets tab: says which course it is showing; the dialog opens by itself after a
      dataset is saved; each row shows "With students as: …" or "Not with students yet"
- [x] Live tests `datasetToProject` and `datasetThatCannotBeLearned`; full suite 597 passing;
      browser walkthrough as teacher (2 s from button to published) and student (starter 0 of
      20, guided builder 20 of 20)
- [ ] The same one-step idea for ordinary tests (question bank + test) is not built

Live since 2026-12-24 (release portal7): site, portal and admin answer, 0 errors after start, the
live runner reports the data science studio up. The button itself was not pressed on live by
me (it writes a test into a real course); the owner's dataset `student-placement` is waiting in
AI & Machine Learning.

### Phase 8 — a whole test on one page (2026-12-25, owner's request)

Owner, looking at the New test form with Kind "SQL lab": "all the thing to add question for the
student is very difficult, look at that SQL also."

- [x] `QuickTest` + `QuickTestController` (`/api/portal/admin/quick/...`, needs ASSESSMENT_MANAGE
      on the course):
      `POST /test` saves the typed questions and the test in one transaction and publishes it;
      one bad question stops everything and is named ("Question 2: ..."). Lab questions are
      verified by the runner before students can see them, as on the full path.
      `POST /try-code` runs the teacher's own program on the example inputs, so expected
      outputs are never typed. `POST /try-sql` shows what the correct query returns.
      `GET /sql-tables` offers ready tables (a small built-in "college" set, always there, and
      the course "shop" data when the files are in the build), each with a second set of rows.
      `POST /sql-tables/csv` turns uploaded CSV files into tables (types worked out, a second
      set made by leaving rows out).
- [x] Defaults chosen so the teacher is not asked: practice = PRACTICE policy, 3 tries, best
      counts; exam = STANDARD policy, 1 try, needs a closing time, five-leaves rule. Tests go
      into a series called "Class tests" (made on first use) unless started from a series.
      Kind is worked out from the questions.
- [x] `SimpleTest.tsx`: the Tests tab opens with "Make a test"; four kinds of question typed
      on the page, or reuse one from the bank; unfinished questions get a note saying what is
      missing; what is typed is kept in the browser until the test is saved. The old form is
      still used to edit a test and is linked as "Use the full form"
- [x] `QuickTestTest` (4) and live `quickTestWithLabs`; full suite 602 passing; browser
      walkthrough with all four kinds, an uploaded CSV table, and an accidental reload
- [ ] Not built: typing many choose-the-answer questions at once from pasted text (the Excel
      import in the Question bank tab still does that); the Question bank's own form is unchanged

Live since 2026-12-25 (release portal8): site, portal and admin answer, 0 errors after start; a
student is refused all three teacher tools (403); the live runner reports SQL and five
languages. No test was made on live by me: the first real one will be the owner's.

### Phase 9 — papers in parts, "solve any N", ready-made test files (2026-12-26, owner's request)

Owner asked for one exam for the Data Science and Analytics batches: 20 Python MCQ, 5 programs
(solve any 3), 10 SQL queries and 10 SQL MCQ, with no joins, HAVING, single-row functions or
subqueries.

- [x] `Paper.Section.countBest`: in a "solve any N" section only the N best answers count and
      the section is worth N questions (`Scoring.counted`; marks in it must be equal). Frozen
      into each attempt, used at submit and at retotal, shown on the test page, in the exam and
      on the result
- [x] `QuickTest`: a paper in parts (`sections`), shuffle flags, pass mark, syllabus, optional
      opening time; a mixed paper in parts is saved as kind SECTIONAL
- [x] Admin → Tests → "Use a ready-made test file": choose a .json file, see what is in it,
      set time, batch, start and closing time, give it. The file is `QuickTest.Input` without
      the course. Lab questions are verified by the runner on the way in, as always
- [x] The exam itself is NOT in this repository (it holds every answer, and the repository is
      public). It is built on the owner's machine by `~/devansh-exams/python-sql-2026-12/build.py`
      into `~/Downloads/devansh-exams/python-sql-exam.json`; expected program outputs come from
      running the reference programs, and every "what does this print" MCQ is run to prove its key
- [x] `QuickTestTest.solveAnyTwo`; full suite 603 passing; the exam file imported locally in 6 s
      (15 lab questions verified); three test students sat it: all right 100/100, mixed 50/100,
      all five programs and nothing else 30/100
- [ ] Not built: the one-page New test cannot make parts or "solve any N" (use a file or the
      full form)

Live since 2026-12-26 (release portal9): site, portal and admin answer, 0 errors after start, the
live runner reports Python and SQL up. The exam file was not loaded on live by me: the owner
gives it to Data Science & ML and Data Analytics with Gen AI and chooses the times.

### Phase 10 — instructions before an exam, strict switch, several batches (2026-12-26, owner's request)

Owner, giving the first exam on live: "why is there no option to add multiple batches; the rule
should be no copy-paste and no switching tabs; all the instructions should be there when they
start the exam."

- [x] `QuickTest.Input`: `batchIds` (one copy of the test for each ticked batch, in that batch's
      "Class tests" series, on the same questions, so each batch has its own results),
      `strict` (policy STRICT: fullscreen, copy / cut / paste / right-click off) and
      `instructions` (the teacher's own, kept in `integrityRules`)
- [x] Student: an Instructions card on the test page and an instructions dialog when Start is
      pressed. Every rule is built from the test's own settings; the timer starts only after
      "I have read and understood" is ticked. The same list opens from "Instructions" in the
      exam header. Practice tests are unchanged
- [x] Staff: tick-list of batches, strict switch (on by default for an exam) and an
      instructions box in "Use a ready-made test file"; batches and strict in the one-page maker
- [x] Fixed: the public site header showed over the admin panel at /Admin (capital A)
- [x] `QuickTestTest.severalBatches`; full suite 604 passing; browser walkthrough: two of three
      batches ticked, the third batch's student does not see the exam, paste is refused
- [ ] Tab switching cannot be prevented by a web page, only recorded; the limit stays at 5
      leaves (owner's decision of 24 Dec). One combined rank list across batches is not built

Live since 2026-12-26 (release portal10): site, portal and admin answer (also at /Admin), 0 errors
after start. The deploy command now refuses to run while any attempt is in progress.

### Phase 11 — a test's questions and answers on one page (2026-12-26, owner's request)

Owner: "where can I check the questions and answers of the test that I have sent to the students?"
Before this the paper could be previewed without answers (Edit → Preview as a student) and the
answers were in the question bank, one question at a time.

- [x] `GET /api/portal/admin/tests/{id}/answer-key` (ASSESSMENT_VIEW on the course, the same
      staff who already see keys in the question bank; each opening is written to the audit log)
- [x] Tests list → "Questions & answers" on every test: each part, each question with the
      correct option marked, the reference program with the tests it is marked on, the correct
      query; a Print button
- [x] `~/devansh-exams/make_answer_sheet.py` makes the same page as a file from a test file
- [x] Runner: the words inside Python's `input("...")` are not printed (a small launcher is
      placed beside `main.py`). In the first live exam a student's otherwise valid habit of
      writing `input("Enter marks")` would have failed every test. Errors still name the
      student's own line; five self-test cases cover it
- [x] `POST /api/portal/admin/tests/{id}/remark-labs` and "Mark programs again" on the results
      screen: marks every runner-marked answer of the finished attempts again, keeps hand marks
- [x] Under a Python error, one line saying what it means in plain words; the instructions say
      how to read the input
- [x] Code editor: with a long program the editor grew past its box and could not be scrolled
      (the library's wrapper div had no height). It now keeps its box, has an always-visible
      scrollbar, and the results panel can be hidden for more room. Workaround on the old
      release: the "Plain text editor" box
- [x] Leaving for another window or app (Alt+Tab, a second browser window) is now warned and
      counted like a change of tab: new event WINDOW_LEFT, sent when the window has been out of
      use for 2 seconds or more; a shorter flicker stays WINDOW_BLUR and is never counted.
      Owner's decision of 26 Dec 2026, after students switched windows unseen in the first live
      exam. This replaces the earlier default that a focus event alone never counts
- [x] Held back while two exams were being sat on live (26 Dec, until 16:40), then released
      together with phase 12 as release portal12

### Phase 12 — exams watched by the student's own camera (2026-12-26, owner's request)

Owner: "I can't detect who is watching the question on mobile and then typing"; asked for an AI
that watches the student by webcam. Answers to my questions: some exam computers have no
camera; run the AI on the student's computer; a camera flag counts like leaving the test.
This overrides the original plan's "camera off by default" only for exams where an instructor
switches it on: it is off unless ticked, never used for practice, and needs the student's consent.

- [x] `Paper.Config.camera`; `CameraPhoto` (`portal_camera_photos`), `CameraWatch`,
      `POST /api/portal/attempts/{id}/camera` (multipart kind + JPEG, lease required).
      Photos are files in the media volume under `portal-camera/`, named by a random id;
      only a JPEG up to 300 KB is accepted; served to staff as image/jpeg, nosniff, sandboxed.
      Deleted after `app.portal.camera-retention-days` (30)
- [x] Counted (INTEGRITY, same 5-warning rule and 10-second merge as leaving the test):
      CAMERA_PHONE, CAMERA_PEOPLE, CAMERA_NO_FACE, CAMERA_OFF. Noted only: CAMERA_LOOKING_AWAY,
      CAMERA_ON, CAMERA_NONE, CAMERA_NO_AI. Looking down is not reported at all: everyone looks
      at the keyboard, and the owner's "count it" would otherwise end honest students' exams
- [x] Browser: `src/portal/proctor/cameraWatch.ts`. MediaPipe Tasks Vision on CPU, two models
      (EfficientDet-Lite0 for phone and person, BlazeFace for faces), one look every 2 s
      (about 60 ms). A phone must be seen in 2 of 3 looks, a second person in 3, an empty seat
      for 12 s. The live video never leaves the computer. Model files are served from this site
      (`public/proctor/`, fetched by `npm run proctor:assets`, not in the repository, not in
      the service worker's precache)
- [x] Student: camera check and consent in the instructions dialog; a computer with no camera
      can still start and is reported as CAMERA_NONE; a "camera on" tile with their own picture
- [x] Staff: "Watch by camera" in the test file screen, the one-page maker and the full form;
      Monitor shows No camera / On / N seen by camera; the attempt page shows the photos
- [x] `CameraWatchTest` (2), `cameraWatch.test.ts` (7); full suite 608 backend, 208 front end.
      Model check on 22 public photos: a phone found in 5 of the 6 that clearly show one (missed
      in very dim light), no false alarm in the rest. End to end with a simulated webcam:
      phone, empty seat and second person each warned and photographed on time
- [ ] NOT judged in the real lab: lighting, camera angle and old computers. Needs a trial with
      a few students before it is relied on. A phone held below the camera cannot be seen

Live since 2026-12-26 17:00 (release portal12, with phase 11 and the runner change): runner
self-test 54 ok on the server, backend healthy and reaching the runner, the camera model and
its WebAssembly are served (application/wasm), 0 errors after start. Database: 23 `portal_*`
tables. The deploy refuses to run while any attempt is in progress.

### Phase 13 — a marked paper laid out part by part (2026-12-26, owner's request)

Owner, looking at a student's attempt in the admin panel (45 questions as 45 full cards, each
with a marks box): "all the things look messy, please arrange it in a clean way and section
wise, also from the student side."

- [x] `src/portal/parts.tsx`: a card per part of the paper (marks, bar, right / wrong / not
      answered, "best N count"), parts that open and close, one line per question that opens to
      the whole of it, and filters. Used by both pages
- [x] Teacher's attempt page: part cards; tabs "Answers" and "What happened" (timeline and
      camera photos); filters All / To mark / Wrong / Not answered / Correct; a line shows what
      the student answered and what is correct; the marks box appears on "Change the marks".
      What is waiting to be marked opens by itself. Needs `parts` in `GET /admin/attempts/{id}`
- [x] Student's result page: the same layout; ranks and topics moved below the answers
- [x] 608 backend / 208 front-end tests; checked in a browser at desktop and phone width

Release portal17, live since 2027-01-01 about 13:00 (nobody was sitting a test, database backed
up first, site, portal and admin answer, backend reaches the runner, 0 errors after start; not
yet pressed on live by a signed-in person): **Open it again**. A closed test can be opened again from its row in the Tests list, from its own page, and
from "Give to more students" (a batch that already has the test, closed, is listed there with the
button: that is where the owner got stuck wanting to run the B-50 exam again). The teacher picks
until when, and who can write: only the students who have not written it (tries stay as they
were), or everyone (one more try than anybody has used, and `rankingPolicy` becomes BEST so the
better marks count). `TestOperations.reopen`, `GET /api/portal/admin/tests/{id}/reach`,
`POST /api/portal/admin/tests/{id}/reopen`, `OpenAgain.tsx`; audit `PORTAL_TEST_OPENED_AGAIN`.
No database change. In the admin list a re-opened test is "Open" again even if its results were
released the first time (`stageOf`, `standing`, `statusChip` now look at closed first). Students
are not messaged. Checked locally: 614 backend / 218 frontend tests; in a browser a batch's
exam was opened for the 2 students who missed it (one started and handed in, the one who had
written it was refused), and an exam closed with the button was opened for everyone (second try
allowed, 2 tries in all).

Release portal15, live since 2026-12-28 23:05 (site, portal and admin answer, backend reaches the
runner, 0 errors after start, database backed up first): **Give to more students**. A test that exists can be given to other batches of its course, or to the students of
another course, from its row in the Tests list, from its own page and from the Edit page. The
teacher picks the course, ticks the batches (a batch that already has a test of that name is
greyed out), sets the closing time if it is an exam, and presses one button. Each batch gets its
own copy with its own results (`TestSharing`, `POST /api/portal/admin/quick/tests/{id}/give`,
`GiveToMore.tsx`). Inside a course the copies share the questions. For another course the
questions are copied into that course's bank once (`portal_questions.copied_from_id`, a new
nullable column added by Hibernate), and giving the test there again reuses them. A test with a
data project is refused across courses: its dataset belongs to one course. Checked locally:
613 backend / 214 frontend tests; the 24-query SQL practice was given from the Python demo course
to the Java one and a student there was marked correctly; a strict exam held by two of three
batches was given to the third from the Edit page.

Front end release portal14, live since 2026-12-28: the admin Tests screen was rearranged after the
owner called it confusing. Four tabs (Tests, Daily work, Students, More); Question bank, Data
projects (Datasets) and Answers to mark (Marking) are under More. The test list is grouped by what
is to be done next (`stageOf` in `TestsPanel.tsx`), a test's own page shows its three steps and the
next action. No backend change.

Live since 2026-12-26 17:50 (release portal13): site, portal and admin answer, backend reaches
the runner, 0 errors after start.

## Routes

Student: `/portal` (dashboard), `/portal/login?next=…`, `/portal/course/:idOrSlug`,
`/portal/course/:id/rankings`, `/portal/test/:id`, `/portal/test/:id/exam`,
`/portal/result/:attemptId`, `/portal/review` (bookmarks and mistakes), `/portal/password`.
Staff: `/admin` → **Tests** (needs `ASSESSMENT_VIEW`), with tabs Tests (builder, monitor,
analysis, export), Question bank (with import), Datasets, Students (logins, adjustments,
instructor courses) and Marking (answers to mark, review requests).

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
- `PORTAL_NOTIFY_WHATSAPP` — also send notices on WhatsApp (default `false`; see limits below)
- `PORTAL_INTEGRITY_RETENTION_DAYS` — how long integrity events are kept (default `180`, `0` = keep)
- `PORTAL_LOGINS_PER_ADDRESS` — student sign-ins a minute from one network address (default `150`)
- `PORTAL_REMINDER_MS`, `PORTAL_SWEEP_MS` — how often reminders and the expiry job run
- `PORTAL_DEMO_LOAD_STUDENTS` — development only: synthetic students for the load test
- Runner's own, for a shared server: `RUNNER_DS_SESSIONS` (notebooks open at once), `RUNNER_DS_MEMORY_MB`, `RUNNER_SQL_LABS` (lab databases kept at once)
- `PORTAL_INSTALL_PACKS` — ready-made practice to add once at start-up, as `pack@courseId` pairs (`sample`, `thirty-day`)

## Deploying (the steps that were followed on 2026-12-24)

1. Back up the live database.
2. Merge both `feature/student-portal` branches; deploy the backend with `PORTAL_ENABLED=false`.
   Hibernate adds the `portal_*` tables on start; no existing table is altered. The site
   behaves exactly as before, and every portal address answers 404.
3. Start the runner on the VPS (`runner/README.md`): build the two sandbox images, set
   `RUNNER_TOKEN` and `SANDBOX_PG_PASSWORD`, `docker compose up -d`, run `tests/selftest.py`.
4. Set `PORTAL_ENABLED=true`, `RUNNER_URL`, `RUNNER_TOKEN` on the backend and restart. Give an
   admin a look at `/admin` → Tests before students are told. Do **not** set `PORTAL_DEMO_DATA`.
5. Rebuild the front end with `VITE_PORTAL_ENABLED=true` to show the "Student Portal" links.
6. Create real logins from enrolled leads (Tests → Students), run one practice test with a
   small group, then the first real test.

## Rollback

Set `PORTAL_ENABLED=false` and restart the backend; rebuild the front end without
`VITE_PORTAL_ENABLED`. Stop the runner with `docker compose down` in `runner/`. The `portal_*`
tables can stay, or be dropped with `deploy/portal-drop.sql`.

## What is left, and what was not tested

- No load test has run on the production VPS. The load figures are from a development laptop;
  the VPS has 2 CPUs and needs its own run in a quiet hour before a big exam.
- WhatsApp notices use ordinary messages, which WhatsApp only delivers inside a 24-hour
  conversation window. Reaching every student needs approved message templates. Until then
  the notices inside the portal are the reliable channel, so the WhatsApp copy stays off.
- The primary orange button (white on `#FF6A00`) is the site's brand colour and falls short of
  the WCAG AA contrast ratio for small text. Changing it is a brand decision, left alone here.
- Not tested with a real screen reader (VoiceOver/NVDA) by a person; the checks were automated
  and keyboard-only. Not tested on Safari or Firefox, or on a real low-end Android phone.
- gVisor (a stronger sandbox runtime) is supported by the runner but was not installed or tested.
- Per-course default programming languages and lesson links do not exist (the site has no lessons).
- Analytics counts every student enrolled today as eligible, including those who joined after
  a test closed.
