# Portal code runner

A separate service that executes students' code, SQL and notebooks for the student portal.
The website's server never runs student work itself: it sends a job here over HTTP and marks
what comes back. If this service is not configured or not reachable, labs say so and tests
that need them cannot be published. Nothing falls back to running code anywhere else.

## What it guarantees

| Risk | Control |
|---|---|
| Student code reads our secrets or files | Runs in a container with no mounts, a read-only root, an empty environment, user 65534 |
| Student code reaches the network | `--network none` |
| Runaway program | Time limit inside the sandbox **and** from outside; memory, process, file-size and output caps |
| One student sees another's lab | A new container per code job; a database and role per student per question for SQL |
| Student SQL reaches the website's data | SQL runs on a **separate** PostgreSQL server kept only for labs, on an internal network |
| Student lifts a limit with `SET` | A watchdog cancels the backend from an administrator's connection |
| Hidden tests or labels leak | Expected outputs, reference solutions and private labels are never sent to this service |
| Leftovers | Containers are removed after each job; idle lab databases and notebook sessions after 20 minutes; everything at restart |

The runner itself needs the Docker socket. That is the reason it is its own small service:
the website's server is not given that power, and the port is bound to `127.0.0.1`.

## Run it

```
cd runner
export RUNNER_TOKEN=$(openssl rand -hex 32) SANDBOX_PG_PASSWORD=$(openssl rand -hex 16)
docker compose --profile build build          # the two sandbox images (about 1.5 GB in all)
docker compose up -d --build                  # the runner and its sandbox PostgreSQL
RUNNER_URL=http://127.0.0.1:8090 python3 tests/selftest.py    # 50 checks, about two minutes
```

Then give the website's server `RUNNER_URL` and the same `RUNNER_TOKEN`, and restart it.

On the production server the backend runs in Docker, so the runner joins the backend's
network instead: add `-f docker-compose.server.yml` to the compose commands and give the
backend `RUNNER_URL=http://portal-runner:8090`.

Settings: `RUNNER_CONCURRENCY` (code sandboxes at once, default 2), `RUNNER_DS_SESSIONS`
(notebooks open at once, default 4; the next student is told to try again shortly),
`RUNNER_DS_MEMORY_MB` (memory for one notebook, default 768), `SANDBOX_RUNTIME` (`runsc` where
gVisor is installed, for a stronger boundary than the default `runc`). Every sandbox is
started so that, if the machine runs short of memory, it is ended before anything else.

## Cost and capacity

No paid service. On the current server (2 CPUs, 8 GB) leave `RUNNER_CONCURRENCY=2`: each code
job may use up to 1 CPU and 256 to 512 MB for a few seconds, the sandbox PostgreSQL up to
768 MB, a notebook session up to 768 MB while open. A class of 30 submitting together is
graded through a queue in a few minutes; saving and submitting never wait for it.

## API (all `POST`, JSON, header `X-Runner-Token`)

`/code`, `/sql/describe`, `/sql/run`, `/sql/grade`, `/sql/reset`, `/ds/open`, `/ds/exec`,
`/ds/interrupt`, `/ds/close`, `/ds/rerun`, and `GET /health`. Shapes are at the top of each
handler in `runner.py` and mirrored in `Runner.java`.

## Limits of this design

Containers share the host kernel. `runc` with these flags is the normal standard for this
kind of work, not a guarantee against a kernel exploit; `SANDBOX_RUNTIME=runsc` narrows that.
The runner must not be exposed to the internet, and its token must be long and private.
