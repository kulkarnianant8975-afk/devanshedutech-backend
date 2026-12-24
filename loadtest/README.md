# Load test for the student portal

`portal-load.mjs` signs many students in, has them all press Start on the same test in the
same instant, then save answers about once a second, send heartbeats and submit. It needs
Node 18 or newer and nothing else. It refuses any address that is not this machine unless
`--allow-remote` is given.

```
# backend started with PORTAL_DEMO_DATA=true PORTAL_DEMO_LOAD_STUDENTS=160 on a local database
node loadtest/portal-load.mjs --students 30
node loadtest/portal-load.mjs --students 150 --saves 20 --think 1000
node loadtest/portal-load.mjs --students 40 --labs --saves 3      # code runs through the runner
```

## Measured on 2026-12-24

Development laptop (macOS, local PostgreSQL 16, backend as one JVM, runner in Docker Desktop
at its default of 2 sandboxes at once, backend letting 3 live runs wait on it). These are not
production figures.

| Run | Finished | Autosave (median / p95 / slowest) | Start test (p95) | Submit (p95) | Refused |
|---|---|---|---|---|---|
| 30 students, 15 saves each | 30 of 30 | 7 / 11 / 35 ms | 67 ms | 9 ms | none |
| 150 students, 20 saves each (225 requests a second) | 150 of 150 | 5 / 6 / 27 ms | 103 ms | 7 ms | sign-in only, see below |
| 12 students, 3 code runs each | 12 of 12 | code run 1.5 / 2.2 / 2.3 s | 29 ms | 23 ms | none |
| 40 students, 3 code runs each | 40 of 40 | code run 6.8 / 7.3 / 7.4 s | 35 ms | | none |

What the numbers say:

- **Theory tests** are far inside what the server can do. The live batch is 24 students; 150
  starting together lost no save and no submission.
- **Sign-in** is the slow step (0.3 to 1.2 s each under load) because passwords are hashed on
  purpose. More than 150 sign-in attempts in one minute from one network address are refused
  for the rest of that minute (`PORTAL_LOGINS_PER_ADDRESS`). Before this test the limit was
  20, which a single computer lab would have hit; it was raised.
- **Code runs** queue behind the runner. 40 students pressing Run at once each waited about
  7 seconds, and nobody was turned away. A student is told "busy, try again" only after 20
  seconds in the queue; by simple proportion that would begin near 100 simultaneous runs on
  this laptop (an estimate, not a measurement). The 2-CPU VPS will be slower: plan coding
  exams for up to about 30 students at a time until it is measured there.
- Not measured: the production VPS, a slow mobile network, and SQL or notebook sessions under
  load. A notebook session is capped at 768 MB while it is open, so memory is its limit: with
  about 4 GB free on the VPS, plan for about 5 notebooks open at once until that is measured.
