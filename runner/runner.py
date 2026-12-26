#!/usr/bin/env python3
"""
Devansh portal code runner.

A small HTTP service that executes untrusted student work for the website's server:

  POST /code          compile once, run against any number of inputs
  POST /sql/describe  tables, columns, keys and sample rows of a fixture
  POST /sql/run       one query in a student's lab database
  POST /sql/grade     student and reference SQL on fresh copies of several fixtures
  POST /sql/reset     throw a student's lab database away
  POST /ds/*          notebook sessions and clean-room re-runs (see the ds_* functions)
  GET  /health        which of the above can actually run here

Rules it keeps:
  * Programs run in a container with no network, a read-only root, no capabilities, an
    unprivileged user, and caps on memory, processes, file size, output and time.
  * Nothing is bind-mounted. Source and inputs go in over stdin, results come back over stdout.
  * Expected outputs, hidden answers and private labels never enter a sandbox. This service
    only reports what a program printed; the website decides what that is worth.
  * SQL runs in a separate PostgreSQL server kept for this purpose, in a database created for
    one student's one question, as a role that can connect nowhere else.
  * Every limit that matters is enforced from outside the sandbox as well as inside it.
"""
import hashlib
import hmac
import json
import os
import re
import secrets
import subprocess
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

TOKEN = os.environ.get("RUNNER_TOKEN", "")
PORT = int(os.environ.get("RUNNER_PORT", "8090"))
SANDBOX_IMAGE = os.environ.get("SANDBOX_IMAGE", "devansh-sandbox:1")
DS_IMAGE = os.environ.get("SANDBOX_DS_IMAGE", "devansh-sandbox-ds:1")
RUNTIME = os.environ.get("SANDBOX_RUNTIME", "")          # e.g. "runsc" where gVisor is installed
CONCURRENCY = int(os.environ.get("RUNNER_CONCURRENCY", "2"))
OUTPUT_CAP = int(os.environ.get("RUNNER_OUTPUT_CAP", str(64 * 1024)))
PG_DSN = os.environ.get("SANDBOX_PG_DSN", "")           # admin DSN of the sandbox PostgreSQL, never the website's

SLOTS = threading.BoundedSemaphore(CONCURRENCY)

LANGUAGES = {
    "python":     {"file": "main.py",   "compile": None,                                                   "run": ["python3", "/work/.launch.py"], "probe": "python3"},
    "javascript": {"file": "main.js",   "compile": None,                                                   "run": ["node", "main.js"],    "probe": "node"},
    "java":       {"file": "Main.java", "compile": ["javac", "-J-Xmx192m", "Main.java"],                  "run": ["java", "-Xmx160m", "-Xss16m", "Main"], "probe": "javac"},
    "c":          {"file": "main.c",    "compile": ["gcc", "-O2", "-o", "main", "main.c", "-lm"],         "run": ["./main"],             "probe": "gcc"},
    "cpp":        {"file": "main.cpp",  "compile": ["g++", "-O2", "-std=c++17", "-o", "main", "main.cpp"], "run": ["./main"],             "probe": "g++"},
}
AVAILABLE = {"languages": [], "sql": False, "ds": False, "problems": []}

# How a Python answer is started. Beginners are taught input("Enter a number: "), and Python
# prints those words to the output when the input does not come from a keyboard, so a correct
# program failed every test over its own prompts. Here the words inside input(...) are not
# printed. Everything else is Python as usual, and an error still points at the student's own
# line in main.py, without the frames of this launcher.
PY_LAUNCHER = r'''
import builtins, sys, traceback
_read = builtins.input
def _input(prompt=""):
    return _read()
builtins.input = _input
_path = "/work/main.py"
sys.argv = [_path]
try:
    with open(_path, encoding="utf-8") as _f:
        _code = compile(_f.read(), _path, "exec")
    exec(_code, {"__name__": "__main__", "__file__": _path, "__builtins__": builtins})
except SystemExit:
    raise
except BaseException as _e:
    _frames = [f for f in traceback.extract_tb(_e.__traceback__) if f.filename == _path]
    try:
        sys.stdout.flush()
    except Exception:
        pass
    if _frames:
        sys.stderr.write("Traceback (most recent call last):\n" + "".join(traceback.format_list(_frames)))
    sys.stderr.write("".join(traceback.format_exception_only(type(_e), _e)))
    sys.exit(1)
'''


def log(*parts):
    print(time.strftime("%H:%M:%S"), *parts, flush=True)


# ---------------------------------------------------------------- containers

def docker(*args, timeout=30, input_bytes=None):
    return subprocess.run(["docker", *args], input=input_bytes, capture_output=True, timeout=timeout)


def start_sandbox(image, memory_mb, life_seconds, pids=96, cpus="1", command=None):
    name = "sbx-" + secrets.token_hex(8)
    args = ["run", "-d", "--rm", "--name", name,
            "--network", "none", "--read-only",
            "--tmpfs", "/work:rw,exec,nosuid,nodev,size=96m,mode=1777",
            "--tmpfs", "/tmp:rw,noexec,nosuid,nodev,size=32m,mode=1777",
            "--workdir", "/work", "--user", "65534:65534",
            "--cap-drop", "ALL", "--security-opt", "no-new-privileges",
            # If the machine itself runs short of memory, a sandbox is the first thing to go:
            # never the website, its database, or anything else that shares the server.
            "--oom-score-adj", "900",
            "--pids-limit", str(pids), "--memory", f"{memory_mb}m", "--memory-swap", f"{memory_mb}m",
            "--cpus", cpus, "--ulimit", "nofile=256:256", "--ulimit", "fsize=33554432:33554432",
            "--label", "devansh.sandbox=1", "--env", "HOME=/work", "--env", "MPLCONFIGDIR=/work/.mpl"]
    if RUNTIME:
        args += ["--runtime", RUNTIME]
    args += [image] + (command or ["sleep", str(int(life_seconds))])
    out = docker(*args, timeout=40)
    if out.returncode != 0:
        raise RuntimeError("could not start a sandbox: " + out.stderr.decode(errors="replace")[:300])
    return name


def stop_sandbox(name):
    try:
        docker("rm", "-f", name, timeout=20)
    except Exception as e:  # noqa: BLE001 - cleanup must never raise
        log("cleanup failed for", name, e)


def kill_everything(name):
    """Ends every process the student's code left behind, so the next input starts clean."""
    try:
        docker("exec", name, "sh", "-c", "kill -9 -1", timeout=10)
    except Exception:  # noqa: BLE001
        pass


def _drain(stream, cap, sink, overflow):
    total = 0
    while True:
        chunk = stream.read(8192)
        if not chunk:
            return
        if total < cap:
            sink.append(chunk[: cap - total])
        total += len(chunk)
        if total > cap:
            overflow.set()


def exec_capped(name, argv, stdin_bytes, hard_timeout, cap=OUTPUT_CAP):
    """Runs one command in the sandbox. Output beyond the cap is dropped and the command ended."""
    p = subprocess.Popen(["docker", "exec", "-i", name, *argv], stdin=subprocess.PIPE,
                         stdout=subprocess.PIPE, stderr=subprocess.PIPE)
    out, err, overflow = [], [], threading.Event()
    readers = [threading.Thread(target=_drain, args=(p.stdout, cap, out, overflow), daemon=True),
               threading.Thread(target=_drain, args=(p.stderr, cap, err, overflow), daemon=True)]
    for r in readers:
        r.start()
    try:
        if stdin_bytes:
            p.stdin.write(stdin_bytes)
        p.stdin.close()
    except BrokenPipeError:
        pass
    started = time.monotonic()
    timed_out = False
    while p.poll() is None:
        if overflow.is_set() or time.monotonic() - started > hard_timeout:
            timed_out = not overflow.is_set()
            kill_everything(name)
            try:
                p.wait(timeout=5)
            except subprocess.TimeoutExpired:
                p.kill()
            break
        time.sleep(0.02)
    for r in readers:
        r.join(timeout=2)
    return {"code": p.returncode, "stdout": b"".join(out), "stderr": b"".join(err),
            "overflow": overflow.is_set(), "timed_out": timed_out,
            "wall_ms": int((time.monotonic() - started) * 1000)}


def oom_kills(name):
    r = docker("exec", name, "sh", "-c", "cat /sys/fs/cgroup/memory.events 2>/dev/null", timeout=10)
    m = re.search(rb"oom_kill (\d+)", r.stdout or b"")
    return int(m.group(1)) if m else 0


def peak_memory_kb(name):
    r = docker("exec", name, "sh", "-c", "cat /sys/fs/cgroup/memory.peak 2>/dev/null", timeout=10)
    try:
        return int(r.stdout.strip()) // 1024
    except ValueError:
        return None


def text(b):
    return b.decode("utf-8", errors="replace")


# ---------------------------------------------------------------- code

def run_code(job):
    language = job.get("language")
    spec = LANGUAGES.get(language)
    if not spec or language not in AVAILABLE["languages"]:
        return {"status": "UNSUPPORTED", "message": f"{language} cannot run on this server"}
    source = job.get("source") or ""
    cases = job.get("cases") or []
    if len(source.encode()) > 200_000:
        return {"status": "COMPILE_ERROR", "compile": {"stderr": "The program is larger than 200 KB."}, "cases": []}
    if len(cases) > 60:
        cases = cases[:60]
    time_ms = max(200, min(int(job.get("timeMs") or 2000), 10_000))
    memory_mb = max(64, min(int(job.get("memoryMb") or 256), 512))
    if language == "java":
        memory_mb = max(memory_mb, 384)   # the JVM itself needs room before the program gets any

    with SLOTS:
        life = 40 + len(cases) * (time_ms / 1000 + 3)
        name = start_sandbox(SANDBOX_IMAGE, memory_mb, life, pids=128 if language == "java" else 64)
        try:
            put = exec_capped(name, ["sh", "-c", f"cat > /work/{spec['file']}"], source.encode(), 10)
            if put["code"] != 0:
                return {"status": "ERROR", "message": "could not load the program into the sandbox"}
            if language == "python":
                put = exec_capped(name, ["sh", "-c", "cat > /work/.launch.py"], PY_LAUNCHER.encode(), 10)
                if put["code"] != 0:
                    return {"status": "ERROR", "message": "could not load the program into the sandbox"}
            if spec["compile"]:
                c = exec_capped(name, ["timeout", "-s", "KILL", "25", *spec["compile"]], b"", 30)
                if c["code"] != 0:
                    return {"status": "COMPILE_ERROR", "cases": [],
                            "compile": {"stderr": text(c["stderr"])[:8000] or "Compilation failed."}}
            results = []
            seconds = f"{time_ms / 1000:.3f}"
            for case in cases:
                nonce = secrets.token_hex(8)
                before = oom_kills(name)
                stdin = (case.get("stdin") or "").encode()[:1_000_000]
                r = exec_capped(name, ["runcase", seconds, nonce, *spec["run"]], stdin, time_ms / 1000 + 2.5)
                stderr = text(r["stderr"])
                took = r["wall_ms"]
                code = r["code"]
                m = re.search(rf"(?m)^{nonce} (-?\d+) (\d+)\s*\Z", stderr)
                if m:
                    code, took = int(m.group(1)), int(m.group(2))
                    stderr = stderr[: m.start()]
                if r["overflow"]:
                    status = "OUTPUT_LIMIT"
                elif oom_kills(name) > before:
                    status = "MEMORY"
                elif r["timed_out"] or took >= time_ms or code == 137:
                    status = "TIMEOUT"
                elif code != 0:
                    status = "RUNTIME_ERROR"
                else:
                    status = "OK"
                results.append({"id": case.get("id"), "status": status, "stdout": text(r["stdout"]),
                                "stderr": stderr[:8000], "exitCode": code, "timeMs": min(took, time_ms + 2500)})
                kill_everything(name)
            return {"status": "OK", "cases": results, "memoryKb": peak_memory_kb(name)}
        finally:
            stop_sandbox(name)


# ---------------------------------------------------------------- sql

try:
    import psycopg
except ImportError:  # the service still runs code without it
    psycopg = None

PG_LOCK = threading.Lock()
TEMPLATE_LOCKS = {}
ENVS = {}                       # env id -> {"db", "role", "password", "fixture", "mode", "used"}
ENV_IDLE_SECONDS = 20 * 60
# Lab databases live in memory, so the number kept at once is capped. When the cap is reached
# the one that has been idle longest makes room; a read-only lab is rebuilt unnoticed on the
# student's next query, so those go first.
MAX_ENVS = max(4, int(os.environ.get("RUNNER_SQL_LABS", "40")))
STATEMENT_SECONDS = 5
IDENT = re.compile(r"^[a-z0-9_]{1,50}$")


def pg_admin(dbname=None, autocommit=True):
    conn = psycopg.connect(PG_DSN, dbname=dbname, autocommit=autocommit, connect_timeout=5) if dbname \
        else psycopg.connect(PG_DSN, autocommit=autocommit, connect_timeout=5)
    return conn


def fixture_hash(setup):
    return hashlib.sha256((setup or "").encode()).hexdigest()[:24]


def ensure_template(setup):
    """Builds the fixture once and keeps it as a template that lab databases are cloned from."""
    h = fixture_hash(setup)
    name = "tpl_" + h
    with PG_LOCK:
        lock = TEMPLATE_LOCKS.setdefault(h, threading.Lock())
    with lock:
        with pg_admin() as admin:
            if admin.execute("select 1 from pg_database where datname = %s", (name,)).fetchone():
                return name
            admin.execute(f'create database "{name}"')
        try:
            with pg_admin(name) as conn:
                conn.execute("revoke all on schema public from public")
                conn.execute(setup or "select 1")
            with pg_admin() as admin:
                admin.execute(f'revoke all on database "{name}" from public')
        except Exception:
            with pg_admin() as admin:
                admin.execute(f'drop database if exists "{name}" with (force)')
            raise
        return name


def create_env(setup, mode):
    template = ensure_template(setup)
    suffix = secrets.token_hex(8)
    db, role, password = "lab_" + suffix, "r_" + suffix, secrets.token_urlsafe(18)
    with pg_admin() as admin:
        admin.execute(f"create role \"{role}\" login password '{password}' connection limit 3 nosuperuser nocreatedb nocreaterole noinherit")
        for setting, value in (("statement_timeout", f"{STATEMENT_SECONDS}s"), ("lock_timeout", "2s"),
                               ("idle_in_transaction_session_timeout", "10s"), ("temp_file_limit", "64MB"),
                               ("work_mem", "16MB")):
            admin.execute(f"alter role \"{role}\" set {setting} = '{value}'")
        admin.execute(f'create database "{db}" template "{template}"')
        admin.execute(f'revoke all on database "{db}" from public')
        admin.execute(f'grant connect on database "{db}" to "{role}"')
    with pg_admin(db) as conn:
        if mode == "write":
            # A disposable lab: the student owns everything in it and nothing outside it.
            conn.execute(f'grant temporary on database "{db}" to "{role}"')
            conn.execute(f'alter schema public owner to "{role}"')
            for (kind, obj) in conn.execute(
                    "select 'table', quote_ident(tablename) from pg_tables where schemaname = 'public' "
                    "union all select 'sequence', quote_ident(sequencename) from pg_sequences where schemaname = 'public' "
                    "union all select 'view', quote_ident(viewname) from pg_views where schemaname = 'public'").fetchall():
                conn.execute(f'alter {kind} public.{obj} owner to "{role}"')
        else:
            conn.execute(f'grant usage on schema public to "{role}"')
            conn.execute(f'grant select on all tables in schema public to "{role}"')
            conn.execute(f'alter role "{role}" in database "{db}" set default_transaction_read_only = on')
    return {"db": db, "role": role, "password": password, "fixture": fixture_hash(setup), "mode": mode, "used": time.time()}


def drop_env(env):
    try:
        with pg_admin() as admin:
            admin.execute(f'drop database if exists "{env["db"]}" with (force)')
            admin.execute(f'drop role if exists "{env["role"]}"')
    except Exception as e:  # noqa: BLE001
        log("could not drop", env.get("db"), e)


def get_env(env_id, setup, mode, reset=False):
    key = env_id if env_id and IDENT.match(env_id) else None
    with PG_LOCK:
        env = ENVS.get(key) if key else None
        stale = env and (env["fixture"] != fixture_hash(setup) or env["mode"] != mode or reset)
        if stale:
            ENVS.pop(key, None)
    if stale:
        drop_env(env)
        env = None
    if not env:
        victim = None
        with PG_LOCK:
            if key and len(ENVS) >= MAX_ENVS:
                oldest = sorted(ENVS.items(), key=lambda kv: (kv[1]["mode"] == "write", kv[1]["used"]))[0]
                victim = ENVS.pop(oldest[0])
        if victim:
            drop_env(victim)
        env = create_env(setup, mode)
        if key:
            with PG_LOCK:
                ENVS[key] = env
    env["used"] = time.time()
    return env, key is not None


def student_conn(env):
    info = psycopg.conninfo.conninfo_to_dict(PG_DSN)
    return psycopg.connect(host=info.get("host"), port=info.get("port", 5432), dbname=env["db"], user=env["role"],
                           password=env["password"], autocommit=True, connect_timeout=5,
                           options="-c client_min_messages=warning")


def type_names(conn, oids):
    if not oids:
        return {}
    rows = conn.execute("select oid, format_type(oid, null) from pg_type where oid = any(%s)", (list(oids),)).fetchall()
    return {r[0]: r[1] for r in rows}


def cell(value):
    """NULL stays null; everything else becomes text, so '' and NULL can never be confused and
    a number keeps every digit PostgreSQL printed."""
    if value is None:
        return None
    if isinstance(value, bool):
        return "true" if value else "false"
    if isinstance(value, (bytes, memoryview)):
        return "\\x" + bytes(value).hex()
    return str(value)


def pg_error(e, offset=0):
    d = getattr(e, "diag", None)
    position = None
    if d is not None and d.statement_position:
        position = max(1, int(d.statement_position) - offset)
    message = (d.message_primary if d is not None and d.message_primary else str(e)).strip()
    return {"message": message, "detail": d.message_detail if d is not None else None,
            "hint": d.message_hint if d is not None else None, "position": position,
            "sqlstate": d.sqlstate if d is not None else None}


def watchdog(env, seconds, done):
    """The limit a student cannot lift with SET: if the query is still going, it is cancelled
    from an administrator's connection."""
    if done.wait(seconds):
        return
    try:
        with pg_admin() as admin:
            admin.execute("select pg_terminate_backend(pid) from pg_stat_activity where usename = %s", (env["role"],))
    except Exception as e:  # noqa: BLE001
        log("watchdog could not cancel", e)


def run_query(env, sql, max_rows):
    """One query in a lab database, as the student's role."""
    sql = (sql or "").strip().rstrip(";").strip()
    if not sql:
        return {"ok": False, "error": {"message": "Write a query first."}}
    if len(sql) > 20_000:
        return {"ok": False, "error": {"message": "The query is longer than 20,000 characters."}}
    started = time.monotonic()
    done = threading.Event()
    threading.Thread(target=watchdog, args=(env, STATEMENT_SECONDS + 2, done), daemon=True).start()
    try:
        with student_conn(env) as conn:
            if env["mode"] == "read":
                # A cursor accepts exactly one SELECT, and lets us take only as many rows as we show.
                prefix = "declare lab_cursor no scroll cursor for "
                try:
                    with conn.transaction():
                        conn.execute(prefix + sql)
                        cur = conn.execute(f"fetch {int(max_rows) + 1} from lab_cursor")
                        rows = cur.fetchall()
                        description = cur.description or []
                        names = type_names(conn, {c.type_code for c in description})
                except psycopg.Error as e:
                    return {"ok": False, "error": pg_error(e, len(prefix)), "timeMs": int((time.monotonic() - started) * 1000)}
                truncated = len(rows) > max_rows
                rows = rows[:max_rows]
                return {"ok": True, "columns": [{"name": c.name, "type": names.get(c.type_code, "text")} for c in description],
                        "rows": [[cell(v) for v in r] for r in rows], "rowCount": len(rows), "truncated": truncated,
                        "command": "SELECT", "timeMs": int((time.monotonic() - started) * 1000)}
            # A writable lab: any statements, in order. The last result that has rows is shown.
            try:
                cur = conn.execute(sql)
            except psycopg.Error as e:
                return {"ok": False, "error": pg_error(e), "timeMs": int((time.monotonic() - started) * 1000)}
            shown, status = None, cur.statusmessage
            while True:
                if cur.description:
                    rows = cur.fetchmany(max_rows + 1)
                    names = type_names(conn, {c.type_code for c in cur.description})
                    shown = {"columns": [{"name": c.name, "type": names.get(c.type_code, "text")} for c in cur.description],
                             "rows": [[cell(v) for v in r] for r in rows[:max_rows]], "rowCount": min(len(rows), max_rows),
                             "truncated": len(rows) > max_rows}
                status = cur.statusmessage or status
                if not cur.nextset():
                    break
            out = shown or {"columns": [], "rows": [], "rowCount": 0, "truncated": False}
            out.update({"ok": True, "command": status, "timeMs": int((time.monotonic() - started) * 1000)})
            return out
    except psycopg.Error as e:
        message = pg_error(e)
        if time.monotonic() - started >= STATEMENT_SECONDS:
            message = {"message": f"The query was stopped after {STATEMENT_SECONDS} seconds."}
        return {"ok": False, "error": message, "timeMs": int((time.monotonic() - started) * 1000)}
    finally:
        done.set()


def admin_query(env, sql, max_rows):
    """A read-only look at a lab database after the student's statements have run."""
    try:
        with pg_admin(env["db"], autocommit=False) as conn:
            conn.execute("set transaction read only")
            conn.execute(f"set local statement_timeout = '{STATEMENT_SECONDS}s'")
            cur = conn.execute(sql)
            rows = cur.fetchmany(max_rows + 1)
            names = type_names(conn, {c.type_code for c in cur.description or []})
            return {"ok": True, "columns": [{"name": c.name, "type": names.get(c.type_code, "text")} for c in cur.description or []],
                    "rows": [[cell(v) for v in r] for r in rows[:max_rows]], "rowCount": min(len(rows), max_rows),
                    "truncated": len(rows) > max_rows}
    except psycopg.Error as e:
        return {"ok": False, "error": pg_error(e)}


def too_big(env):
    with pg_admin() as admin:
        size = admin.execute("select pg_database_size(%s)", (env["db"],)).fetchone()[0]
    return size > 64 * 1024 * 1024


def sql_run(job):
    mode = "write" if job.get("mode") == "write" else "read"
    setup = (job.get("fixture") or {}).get("setup") or ""
    env, kept = get_env(job.get("env"), setup, mode, bool(job.get("reset")))
    try:
        result = run_query(env, job.get("sql"), max(1, min(int(job.get("maxRows") or 200), 20_000)))
        if mode == "write" and too_big(env):
            if kept:
                with PG_LOCK:
                    ENVS.pop(job.get("env"), None)
            drop_env(env)
            kept = False
            env = None
            result = {"ok": False, "error": {"message": "The lab grew past 64 MB and was reset."}}
        return result
    finally:
        if env is not None and not kept:
            drop_env(env)


def sql_reset(job):
    with PG_LOCK:
        env = ENVS.pop(job.get("env"), None)
    if env:
        drop_env(env)
    return {"ok": True}


def sql_grade(job):
    """Student and reference SQL, each on its own fresh copy of every fixture."""
    mode = "write" if job.get("mode") == "write" else "read"
    max_rows = max(1, min(int(job.get("maxRows") or 5000), 20_000))
    out = []
    for fixture in (job.get("fixtures") or [])[:12]:
        entry = {"fixtureId": fixture.get("id")}
        for who in ("student", "reference"):
            env = create_env(fixture.get("setup") or "", mode)
            try:
                result = run_query(env, job.get(who), max_rows)
                if mode == "write" and result.get("ok") and job.get("check"):
                    result = {"ok": True, "state": admin_query(env, job["check"], max_rows), "command": result.get("command")}
                entry[who] = result
            finally:
                drop_env(env)
        out.append(entry)
    return {"ok": True, "results": out}


def sql_describe(job):
    """What the schema explorer shows: tables, columns, keys, and a few rows of each."""
    setup = (job.get("fixture") or {}).get("setup") or ""
    env = create_env(setup, "read")
    try:
        with pg_admin(env["db"]) as conn:
            tables = []
            for (table,) in conn.execute("select tablename from pg_tables where schemaname = 'public' order by tablename").fetchall():
                columns = conn.execute(
                    "select a.attname, format_type(a.atttypid, a.atttypmod), not a.attnotnull, "
                    "exists(select 1 from pg_index i where i.indrelid = a.attrelid and i.indisprimary and a.attnum = any(i.indkey)) "
                    "from pg_attribute a where a.attrelid = ('public.' || quote_ident(%s))::regclass and a.attnum > 0 and not a.attisdropped "
                    "order by a.attnum", (table,)).fetchall()
                fks = conn.execute(
                    "select kcu.column_name, ccu.table_name, ccu.column_name from information_schema.table_constraints tc "
                    "join information_schema.key_column_usage kcu on kcu.constraint_name = tc.constraint_name and kcu.table_schema = tc.table_schema "
                    "join information_schema.constraint_column_usage ccu on ccu.constraint_name = tc.constraint_name and ccu.table_schema = tc.table_schema "
                    "where tc.constraint_type = 'FOREIGN KEY' and tc.table_schema = 'public' and tc.table_name = %s", (table,)).fetchall()
                count = conn.execute(f'select count(*) from public."{table}"').fetchone()[0]
                cur = conn.execute(f'select * from public."{table}" limit 5')
                sample = [[cell(v) for v in r] for r in cur.fetchall()]
                tables.append({"name": table, "rowCount": count,
                               "columns": [{"name": c[0], "type": c[1], "nullable": c[2], "primaryKey": c[3]} for c in columns],
                               "foreignKeys": [{"column": f[0], "refTable": f[1], "refColumn": f[2]} for f in fks],
                               "sampleColumns": [d.name for d in cur.description], "sampleRows": sample})
            return {"ok": True, "tables": tables}
    except psycopg.Error as e:
        return {"ok": False, "error": pg_error(e)}
    finally:
        drop_env(env)


def sweep_envs():
    while True:
        time.sleep(60)
        cutoff = time.time() - ENV_IDLE_SECONDS
        with PG_LOCK:
            idle = [k for k, v in ENVS.items() if v["used"] < cutoff]
            dropped = [ENVS.pop(k) for k in idle]
        for env in dropped:
            drop_env(env)
        ds_sweep()


def clean_orphans():
    """After a restart nothing in memory says which labs existed, so all of them go."""
    for c in docker("ps", "-aq", "--filter", "label=devansh.sandbox=1").stdout.split():
        docker("rm", "-f", c.decode())
    if not (psycopg and PG_DSN):
        return
    with pg_admin() as admin:
        for (db,) in admin.execute("select datname from pg_database where datname like 'lab\\_%'").fetchall():
            admin.execute(f'drop database if exists "{db}" with (force)')
        for (role,) in admin.execute("select rolname from pg_roles where rolname like 'r\\_%'").fetchall():
            admin.execute(f'drop role if exists "{role}"')


# ---------------------------------------------------------------- data science (filled in by ds.py parts below)

DS_SESSIONS = {}                # session id -> {"name", "proc", "lock", "used"}
DS_IDLE_SECONDS = 20 * 60
# A notebook holds its memory for as long as it is open, so the number open at once is capped.
# This is what keeps a whole class opening notebooks from exhausting a shared server.
DS_MAX_SESSIONS = max(1, int(os.environ.get("RUNNER_DS_SESSIONS", "4")))
DS_MEMORY_MB = max(256, min(int(os.environ.get("RUNNER_DS_MEMORY_MB", "768")), 2048))
DS_OPENING = 0                  # sessions being started right now; they count towards the cap
DS_GATE = threading.Lock()


def ds_sweep():
    cutoff = time.time() - DS_IDLE_SECONDS
    for key in [k for k, v in list(DS_SESSIONS.items()) if v["used"] < cutoff]:
        ds_close({"session": key})


def ds_start_kernel(files, memory_mb=None):
    name = start_sandbox(DS_IMAGE, memory_mb or DS_MEMORY_MB, 3 * 3600, pids=128, cpus="1")
    for path, content in (files or {}).items():
        if not re.match(r"^[A-Za-z0-9_.-]{1,60}$", path):
            continue
        put = exec_capped(name, ["sh", "-c", f"mkdir -p /work/data && cat > /work/data/{path}"], content.encode(), 30)
        if put["code"] != 0:
            stop_sandbox(name)
            raise RuntimeError("could not load the dataset into the sandbox")
    proc = subprocess.Popen(["docker", "exec", "-i", name, "python3", "-u", "/opt/kernel.py"],
                            stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL)
    return name, proc


def ds_call(proc, message, timeout):
    """One request to a kernel and its one reply. A kernel that does not answer in time is dead to us."""
    proc.stdin.write((json.dumps(message) + "\n").encode())
    proc.stdin.flush()
    box = {}

    def read():
        box["line"] = proc.stdout.readline()
    t = threading.Thread(target=read, daemon=True)
    t.start()
    t.join(timeout)
    if t.is_alive() or not box.get("line"):
        return None
    if len(box["line"]) > 6_000_000:
        return {"ok": False, "error": "The output was too large to show."}
    try:
        return json.loads(box["line"])
    except ValueError:
        return {"ok": False, "error": "The kernel sent something unreadable."}


def ds_open(job):
    key = job.get("session")
    if not key or not IDENT.match(key):
        return {"ok": False, "error": "bad session"}
    global DS_OPENING
    old = DS_SESSIONS.pop(key, None)
    if old:
        stop_sandbox(old["name"])
    with DS_GATE:
        if len(DS_SESSIONS) + DS_OPENING >= DS_MAX_SESSIONS:
            ds_sweep()   # someone may have walked away; their place can be reused
        if len(DS_SESSIONS) + DS_OPENING >= DS_MAX_SESSIONS:
            return {"ok": False, "busy": True,
                    "error": "All the Python environments are in use right now. Your notebook is saved. "
                             "Try again in a few minutes; you can keep writing in the meantime."}
        DS_OPENING += 1
    try:
        with SLOTS:
            name, proc = ds_start_kernel(job.get("files"))
        session = {"name": name, "proc": proc, "lock": threading.Lock(), "used": time.time()}
        reply = ds_call(proc, {"op": "init", "preload": job.get("preload") or ""}, 60)
        if not reply or not reply.get("ok"):
            stop_sandbox(name)
            return {"ok": False, "error": (reply or {}).get("error") or "The Python environment did not start."}
        DS_SESSIONS[key] = session
        return {"ok": True, "outputs": reply.get("outputs", [])}
    finally:
        with DS_GATE:
            DS_OPENING -= 1


def ds_exec(job):
    session = DS_SESSIONS.get(job.get("session"))
    if not session:
        return {"ok": False, "gone": True, "error": "The Python environment was closed. Restart it and run your cells again."}
    seconds = max(1, min(int(job.get("timeoutSeconds") or 30), 120))
    with session["lock"]:
        session["used"] = time.time()
        reply = ds_call(session["proc"], {"op": "exec", "code": job.get("code") or ""}, seconds + 3)
        if reply is None:
            # Out of time or out of memory: the state cannot be trusted, so the session ends.
            DS_SESSIONS.pop(job.get("session"), None)
            stop_sandbox(session["name"])
            return {"ok": False, "gone": True, "error": f"The cell did not finish in {seconds} seconds (or ran out of memory). "
                                                         "The environment was restarted; run your cells again."}
        return reply


def ds_interrupt(job):
    session = DS_SESSIONS.get(job.get("session"))
    if session:
        docker("exec", session["name"], "sh", "-c", "pkill -INT -f /opt/kernel.py", timeout=10)
    return {"ok": True}


def ds_close(job):
    session = DS_SESSIONS.pop(job.get("session"), None)
    if session:
        stop_sandbox(session["name"])
    return {"ok": True}


def ds_rerun(job):
    """A clean-room run for grading: a new sandbox, the given cells in order, nothing carried over."""
    seconds = max(5, min(int(job.get("timeoutSeconds") or 120), 300))
    with SLOTS:
        name, proc = ds_start_kernel(job.get("files"))
        try:
            reply = ds_call(proc, {"op": "init", "preload": job.get("preload") or ""}, 60)
            if not reply or not reply.get("ok"):
                return {"ok": False, "error": "The Python environment did not start."}
            deadline = time.monotonic() + seconds
            cells = []
            for code in (job.get("cells") or [])[:200]:
                left = deadline - time.monotonic()
                if left <= 0:
                    return {"ok": False, "error": f"The notebook did not finish in {seconds} seconds.", "cells": cells}
                r = ds_call(proc, {"op": "exec", "code": code, "quiet": True}, left + 2)
                if r is None:
                    return {"ok": False, "error": "A cell ran out of time or memory.", "cells": cells}
                cells.append({"ok": r.get("ok"), "error": r.get("error")})
            result = ds_call(proc, {"op": "collect", "name": job.get("collect") or "predictions"}, 30)
            return {"ok": True, "cells": cells, "collected": result}
        finally:
            stop_sandbox(name)


# ---------------------------------------------------------------- http

ROUTES = {"/code": run_code, "/sql/run": sql_run, "/sql/reset": sql_reset, "/sql/grade": sql_grade,
          "/sql/describe": sql_describe, "/ds/open": ds_open, "/ds/exec": ds_exec, "/ds/interrupt": ds_interrupt,
          "/ds/close": ds_close, "/ds/rerun": ds_rerun}


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, *args):  # the access log would hold students' code
        pass

    def _send(self, status, body):
        data = json.dumps(body).encode()
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def _authorised(self):
        given = self.headers.get("X-Runner-Token", "")
        return bool(TOKEN) and hmac.compare_digest(given, TOKEN)

    def do_GET(self):
        if self.path == "/health":
            if not self._authorised():
                return self._send(401, {"error": "unauthorised"})
            return self._send(200, {"ok": True, **AVAILABLE, "concurrency": CONCURRENCY, "runtime": RUNTIME or "runc"})
        self._send(404, {"error": "not found"})

    def do_POST(self):
        if not self._authorised():
            return self._send(401, {"error": "unauthorised"})
        handler = ROUTES.get(self.path)
        if not handler:
            return self._send(404, {"error": "not found"})
        try:
            length = int(self.headers.get("Content-Length") or 0)
            if length > 24_000_000:
                return self._send(413, {"error": "too large"})
            job = json.loads(self.rfile.read(length) or b"{}")
        except ValueError:
            return self._send(400, {"error": "bad json"})
        if self.path.startswith("/sql") and not AVAILABLE["sql"]:
            return self._send(503, {"error": "The SQL lab is not set up on this server."})
        if self.path.startswith("/ds") and not AVAILABLE["ds"]:
            return self._send(503, {"error": "The data science studio is not set up on this server."})
        started = time.monotonic()
        try:
            self._send(200, handler(job))
        except Exception as e:  # noqa: BLE001 - a failed job must answer, not hang the caller
            log("job failed", self.path, repr(e)[:300])
            self._send(500, {"error": "The runner could not complete this job."})
        finally:
            log(self.path, f"{int((time.monotonic() - started) * 1000)}ms")


def probe():
    """Works out what can really run here, so the website offers only that."""
    r = docker("run", "--rm", "--network", "none", SANDBOX_IMAGE, "sh", "-c",
               "for t in python3 node javac gcc g++; do command -v $t >/dev/null && echo $t; done", timeout=90)
    found = set(r.stdout.decode().split())
    AVAILABLE["languages"] = [name for name, spec in LANGUAGES.items() if spec["probe"] in found]
    if r.returncode != 0:
        AVAILABLE["problems"].append("The code sandbox image is missing: " + SANDBOX_IMAGE)
    if psycopg and PG_DSN:
        try:
            with pg_admin() as admin:
                admin.execute("select 1")
            AVAILABLE["sql"] = True
        except Exception as e:  # noqa: BLE001
            AVAILABLE["problems"].append("The sandbox PostgreSQL cannot be reached: " + str(e)[:120])
    else:
        AVAILABLE["problems"].append("SANDBOX_PG_DSN is not set, so the SQL lab is off.")
    d = docker("run", "--rm", "--network", "none", DS_IMAGE, "python3", "-c", "import pandas, sklearn, matplotlib", timeout=120)
    AVAILABLE["ds"] = d.returncode == 0
    if d.returncode != 0:
        AVAILABLE["problems"].append("The data science image is missing: " + DS_IMAGE)


if __name__ == "__main__":
    if len(TOKEN) < 24:
        raise SystemExit("RUNNER_TOKEN must be set to a long random value.")
    # The lab database may still be starting (after a reboot both come up together). Wait for
    # it rather than fall over; if it never comes, code and notebooks still work without it.
    for attempt in range(30):
        try:
            clean_orphans()
            break
        except Exception as e:  # noqa: BLE001
            if attempt == 29:
                log("starting without a clean lab database:", str(e).splitlines()[0][:160])
            time.sleep(2)
    probe()
    log("ready:", json.dumps(AVAILABLE))
    threading.Thread(target=sweep_envs, daemon=True).start()
    ThreadingHTTPServer(("0.0.0.0", PORT), Handler).serve_forever()
