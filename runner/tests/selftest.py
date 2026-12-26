#!/usr/bin/env python3
"""
Checks a running runner from the outside: that it runs what it should, stops what it must,
and keeps one student's lab away from everything else.

    RUNNER_URL=http://127.0.0.1:8090 RUNNER_TOKEN=... python3 runner/tests/selftest.py
"""
import json
import os
import sys
import time
import urllib.error
import urllib.request

URL = os.environ.get("RUNNER_URL", "http://127.0.0.1:8090").rstrip("/")
TOKEN = os.environ["RUNNER_TOKEN"]
failures = []


def call(path, body=None, token=TOKEN, timeout=180):
    req = urllib.request.Request(URL + path, data=None if body is None else json.dumps(body).encode(),
                                 headers={"X-Runner-Token": token, "Content-Type": "application/json"},
                                 method="GET" if body is None else "POST")
    try:
        with urllib.request.urlopen(req, timeout=timeout) as r:
            return r.status, json.loads(r.read())
    except urllib.error.HTTPError as e:
        return e.code, json.loads(e.read() or b"{}")


def check(name, condition, detail=""):
    print(("  ok   " if condition else "  FAIL ") + name + ("" if condition else f"   -> {detail}"))
    if not condition:
        failures.append(name)


def code(language, source, stdins, **limits):
    _, r = call("/code", {"language": language, "source": source,
                          "cases": [{"id": str(i), "stdin": s} for i, s in enumerate(stdins)], **limits})
    return r


def statuses(r):
    return [c["status"] for c in r.get("cases", [])]


print("health")
status, health = call("/health")
check("answers with what it can run", status == 200 and health.get("ok"), health)
print("   ", json.dumps({k: health.get(k) for k in ("languages", "sql", "ds", "problems")}))
check("refuses a wrong token", call("/health", token="wrong")[0] == 401)
check("refuses a job with a wrong token", call("/code", {"language": "python", "source": "print(1)", "cases": []}, token="x")[0] == 401)

print("code: a programming challenge with sample, hidden and timeout cases")
SUM = "import sys\nprint(sum(int(x) for x in sys.stdin.read().split()))\n"
r = code("python", SUM, ["2 3", "10 20 30", ""])
check("python runs each input separately", [c["stdout"].strip() for c in r["cases"]] == ["5", "60", "0"], r)
SLOW = "import sys\nn = int(sys.stdin.read())\nwhile n > 1000: pass\nprint(n)\n"
r = code("python", SLOW, ["5", "5000", "7"], timeMs=1000)
check("a timeout stops one case and the next still runs", statuses(r) == ["OK", "TIMEOUT", "OK"], statuses(r))
# The words inside input("...") are not part of the answer.
r = code("python", "n = int(input('Enter number of students: '))\nmarks = [int(x) for x in input('Enter the marks: ').split()]\nprint(n, sum(marks))", ["3\n10 20 30"])
check("python: a prompt inside input() is not printed", r["cases"][0]["status"] == "OK" and r["cases"][0]["stdout"].strip() == "3 60", r)
r = code("python", "x = input('First: ')\ny = int(input('Marks: '))\nprint(x)", ["72 35 90\nabc"])
check("python: an error names the student's own line and nothing of ours", r["cases"][0]["status"] == "RUNTIME_ERROR"
      and 'File "/work/main.py", line 2' in r["cases"][0]["stderr"] and "ValueError" in r["cases"][0]["stderr"]
      and ".launch" not in r["cases"][0]["stderr"] and "_input" not in r["cases"][0]["stderr"], r)
r = code("python", "def f(:\n    pass", [""])
check("python: a syntax error is reported as one", r["cases"][0]["status"] == "RUNTIME_ERROR" and "SyntaxError" in r["cases"][0]["stderr"] and "main.py" in r["cases"][0]["stderr"], r)
r = code("python", "import sys\nif __name__ == '__main__':\n    print(input())\n    sys.exit(3)", ["hello"])
check("python: __main__, stdout and exit codes behave as usual", r["cases"][0]["stdout"].strip() == "hello" and r["cases"][0]["exitCode"] == 3, r)
r = code("python", "a = input()\nb = input()\nprint(a, b)", ["only one line"])
check("python: reading past the end of the input is an EOFError on the student's line", "EOFError" in r["cases"][0]["stderr"] and "line 2" in r["cases"][0]["stderr"], r)
r = code("python", "print(1/0)", [""])
check("a crash is a runtime error with its message", statuses(r) == ["RUNTIME_ERROR"] and "ZeroDivisionError" in r["cases"][0]["stderr"], r)
for language, source in {
    "c": '#include <stdio.h>\nint main(){int a,b;scanf("%d %d",&a,&b);printf("%d\\n",a+b);return 0;}',
    "cpp": '#include <iostream>\nint main(){long a,b;std::cin>>a>>b;std::cout<<a+b<<"\\n";}',
    "java": 'import java.util.*;\npublic class Main{public static void main(String[] x){Scanner s=new Scanner(System.in);System.out.println(s.nextInt()+s.nextInt());}}',
    "javascript": 'const [a,b]=require("fs").readFileSync(0,"utf8").split(/\\s+/).map(Number);console.log(a+b);',
}.items():
    if language in health.get("languages", []):
        r = code(language, source, ["2 3"])
        check(f"{language} compiles and runs", r.get("status") == "OK" and r["cases"][0]["stdout"].strip() == "5", r)
r = code("c", "int main(){ return 0 }", [""])
check("a compile error is reported and nothing runs", r["status"] == "COMPILE_ERROR" and "error" in r["compile"]["stderr"], r)

print("code: limits a student cannot lift")
r = code("python", "while True: print('x' * 1000)", [""], timeMs=3000)
check("endless output is cut off", statuses(r) == ["OUTPUT_LIMIT"] and len(r["cases"][0]["stdout"]) <= 70000, statuses(r))
r = code("python", "a = []\nwhile True: a.append(bytearray(10_000_000))", [""], timeMs=5000, memoryMb=128)
check("running out of memory is caught", statuses(r) in (["MEMORY"], ["RUNTIME_ERROR"]), statuses(r))
r = code("python", "import os\nwhile True:\n    try: os.fork()\n    except OSError: pass", ["", ""], timeMs=1500)
check("a fork bomb is contained and cleaned up", len(r.get("cases", [])) == 2 and statuses(r)[0] in ("TIMEOUT", "RUNTIME_ERROR"), r)
r = code("python", "import urllib.request\ntry:\n    urllib.request.urlopen('http://1.1.1.1', timeout=3)\n    print('REACHED')\nexcept Exception as e:\n    print('blocked')", [""], timeMs=6000)
check("no network", r["cases"][0]["stdout"].strip() == "blocked", r)
r = code("python", "import os\nprint(os.getuid())\ntry:\n    open('/etc/x','w')\n    print('WROTE')\nexcept OSError:\n    print('readonly')\nprint(sorted(os.environ))", [""])
out = r["cases"][0]["stdout"]
check("not root, read-only system, no secrets in the environment", out.startswith("65534\nreadonly") and "TOKEN" not in out and "PG" not in out, out)
r = code("python", "import os,signal\nos.kill(os.getppid(), signal.SIGKILL)\nwhile True: pass", ["", ""], timeMs=1000)
check("killing the in-sandbox timer does not escape the outer limit", statuses(r)[0] == "TIMEOUT" and len(r["cases"]) == 2, statuses(r))
r = code("python", "open('/work/secret.txt','w').write('case1')\nprint('a')", [""])
r2 = code("python", "import os\nprint(os.path.exists('/work/secret.txt'))", [""])
check("nothing is left behind for the next job", r2["cases"][0]["stdout"].strip() == "False", r2)

if health.get("sql"):
    print("sql: customers and orders, with nobody's-orders, duplicate amounts and NULLs")
    SETUP = """
    create table customers (id int primary key, name text not null, city text);
    create table orders (id int primary key, customer_id int references customers(id), amount numeric(10,2), note text);
    insert into customers values (1,'Asha','Parbhani'),(2,'Bala','Nanded'),(3,'Chitra',null),(4,'Dev','Parbhani');
    insert into orders values (1,1,100.00,'first'),(2,1,100.00,''),(3,2,250.50,null),(4,2,null,'unpriced'),(5,1,75.25,null);
    """
    HIDDEN = SETUP.replace("(4,'Dev','Parbhani')", "(4,'Dev','Parbhani'),(5,'Esha','Latur')").replace("(5,1,75.25,null)", "(5,1,75.25,null),(6,5,10.00,null),(7,5,10.00,null)")
    _, d = call("/sql/describe", {"fixture": {"setup": SETUP}})
    tables = {t["name"]: t for t in d.get("tables", [])}
    check("describes tables, keys and sample rows", set(tables) == {"customers", "orders"}
          and tables["orders"]["foreignKeys"] == [{"column": "customer_id", "refTable": "customers", "refColumn": "id"}]
          and any(c["primaryKey"] for c in tables["customers"]["columns"]) and tables["orders"]["rowCount"] == 5, d)

    def q(sql, env="e" + "a" * 40, mode="read", setup=SETUP, **extra):
        return call("/sql/run", {"env": env, "fixture": {"setup": setup}, "sql": sql, "mode": mode, **extra})[1]

    r = q("select c.name, o.amount, o.note from customers c left join orders o on o.customer_id = c.id order by c.id, o.id")
    check("a join runs, with types", r["ok"] and r["columns"][1] == {"name": "amount", "type": "numeric"}, r)
    rows = r.get("rows", [])
    check("NULL and the empty string stay different", ["Asha", "100.00", ""] in rows and ["Bala", "250.50", None] in rows, rows)
    check("customers with no orders are there, with NULLs", ["Chitra", None, None] in rows and ["Dev", None, None] in rows, rows)
    r = q("select name,\n       citty\nfrom customers")
    check("an error says where", (not r["ok"]) and "citty" in r["error"]["message"] and r["error"]["position"] == 21, r)
    r = q("with t as (select customer_id, sum(amount) s, row_number() over (order by sum(amount) desc nulls last) rn from orders group by 1) select * from t where rn = 1")
    check("CTEs and window functions work", r["ok"] and r["rows"][0][0] == "1", r)
    r = q("select generate_series(1, 100000)", maxRows=50)
    check("a big result is capped and says so", r["ok"] and r["rowCount"] == 50 and r["truncated"] is True, {k: r.get(k) for k in ("rowCount", "truncated")})

    print("sql: isolation")
    check("a read-only lab refuses writes", not q("delete from orders")["ok"])
    check("a read-only lab refuses DDL", not q("create table x (a int)")["ok"])
    r = q("select pg_sleep(30)")
    check("a long query is stopped", (not r["ok"]) and r["timeMs"] < 9000, r)
    r = q("set statement_timeout = 0; select pg_sleep(30)", mode="write", env="e" + "b" * 40)
    check("lifting the timeout does not help", (not r["ok"]) and r["timeMs"] < 10000, r)
    r = q("select datname from pg_database where datname not like 'template%'")
    names = [x[0] for x in r.get("rows", [])]
    others = q("select count(*) from pg_stat_activity where query like '%secret-marker%' and pid <> pg_backend_pid()")
    check("cannot read files or run programs", not q("select pg_read_file('/etc/passwd')")["ok"] and not q("copy orders to program 'id'", mode="write", env="e" + "b" * 40)["ok"])
    w1 = q("create table mine (a int); insert into mine values (1); select * from mine", mode="write", env="e" + "c" * 40)
    check("a writable lab accepts DDL and DML", w1["ok"] and w1["rows"] == [["1"]], w1)
    w2 = q("select * from mine", mode="write", env="e" + "d" * 40)
    check("another student's lab does not have that table", not w2["ok"], w2)
    w3 = q("select * from mine", mode="write", env="e" + "c" * 40)
    check("the first student's lab keeps its state between runs", w3["ok"] and w3["rows"] == [["1"]], w3)
    w4 = q("select * from mine", mode="write", env="e" + "c" * 40, reset=True)
    check("Reset Lab starts again from the fixture", not w4["ok"], w4)
    # Try to connect to another lab database from inside one.
    r = q("select count(*) from pg_database d where has_database_privilege(d.datname, 'CONNECT') and d.datname like 'lab\\_%'")
    check("a student's role can connect only to its own lab", r["ok"] and r["rows"][0][0] == "1", r)

    print("sql: grading two equivalent queries and a wrong one on sample and hidden data")
    REFERENCE = "select c.name, coalesce(sum(o.amount), 0) as total from customers c left join orders o on o.customer_id = c.id group by c.id, c.name"
    EQUIVALENT = "select name, (select coalesce(sum(amount), 0) from orders where customer_id = customers.id) from customers"
    WRONG = "select c.name, sum(o.amount) from customers c join orders o on o.customer_id = c.id group by c.name"

    def grade(student):
        _, g = call("/sql/grade", {"fixtures": [{"id": "sample", "setup": SETUP}, {"id": "hidden", "setup": HIDDEN}],
                                   "mode": "read", "student": student, "reference": REFERENCE})
        return g["results"]

    def same(a, b):
        norm = lambda rs: sorted((x[0], float(x[1]) if x[1] is not None else None) for x in rs)
        return a["ok"] and b["ok"] and norm(a["rows"]) == norm(b["rows"])

    g = grade(EQUIVALENT)
    check("a differently written correct query returns the same rows on both", all(same(e["student"], e["reference"]) for e in g), g)
    g = grade(WRONG)
    check("an inner join loses the customers with no orders", not any(same(e["student"], e["reference"]) for e in g), g)
    _, g = call("/sql/grade", {"fixtures": [{"id": "s", "setup": SETUP}], "mode": "write",
                               "student": "update orders set amount = 0 where amount is null",
                               "reference": "update orders set amount = coalesce(amount, 0)",
                               "check": "select id, amount from orders order by id"})
    e = g["results"][0]
    check("a write exercise is read back from the resulting tables", e["student"]["state"]["rows"] == e["reference"]["state"]["rows"]
          and ["4", "0.00"] in e["student"]["state"]["rows"], e)
    # The fixture itself must be untouched by all of the above.
    r = q("select count(*) from orders where amount is null", env="e" + "f" * 40)
    check("grading never changes the fixture", r["rows"] == [["1"]], r)
    for env in "abcdf":
        call("/sql/reset", {"env": "e" + env * 40})
else:
    print("sql: skipped (no sandbox PostgreSQL)")

if health.get("ds"):
    print("data science: a notebook session and a clean-room re-run")
    CSV = "id,hours,passed\n" + "\n".join(f"{i},{i % 10},{1 if i % 10 >= 5 else 0}" for i in range(1, 61))
    PRELOAD = "import pandas as pd\ndf = pd.read_csv('/work/data/train.csv')\n_original = df.copy()"
    s = "s" + "1" * 30
    _, o = call("/ds/open", {"session": s, "files": {"train.csv": CSV}, "preload": PRELOAD})
    check("a session opens with df loaded", o.get("ok"), o)
    _, r = call("/ds/exec", {"session": s, "code": "print(df.shape)\ndf.head(3)"})
    kinds = [x["type"] for x in r.get("outputs", [])]
    check("a cell returns printed text and a table", r.get("ok") and kinds == ["stream", "table"] and r["outputs"][0]["text"] == "(60, 3)\n" and r["outputs"][1]["shape"] == [3, 3], r)
    _, r = call("/ds/exec", {"session": s, "code": "x = 41"})
    _, r = call("/ds/exec", {"session": s, "code": "x + 1"})
    check("variables carry over between cells", r["outputs"][0]["text"] == "42", r)
    _, r = call("/ds/exec", {"session": s, "code": "import matplotlib.pyplot as plt\ndf.hours.hist()\nplt.title('hours')"})
    check("a chart comes back as a picture", any(x["type"] == "image" and x["png"][:11] == "iVBORw0KGgo" for x in r.get("outputs", [])), [x["type"] for x in r.get("outputs", [])])
    _, r = call("/ds/exec", {"session": s, "code": "1/0"})
    check("an error shows the student's own traceback", (not r["ok"]) and "ZeroDivisionError" in r["error"] and "kernel.py" not in r["error"], r)
    MODEL = ("from sklearn.linear_model import LogisticRegression\nm = LogisticRegression().fit(df[['hours']], df['passed'])\n"
             "predictions = pd.DataFrame({'id': df['id'], 'passed': m.predict(df[['hours']])})\nround(m.score(df[['hours']], df['passed']), 3)")
    _, r = call("/ds/exec", {"session": s, "code": MODEL})
    shown = [x for x in r.get("outputs", []) if x["type"] == "text"]
    check("scikit-learn trains a model, without warnings", r.get("ok") and float(shown[-1]["text"]) > 0.9 and not any(x.get("stderr") for x in r["outputs"]), r)
    _, r = call("/ds/exec", {"session": s, "code": "while True: pass", "timeoutSeconds": 2})
    check("a runaway cell ends the session and says so", (not r["ok"]) and r.get("gone"), r)
    _, r = call("/ds/rerun", {"files": {"train.csv": CSV}, "preload": PRELOAD, "cells": [MODEL], "collect": "predictions"})
    rows = (r.get("collected") or {}).get("rows") or []
    check("a clean re-run hands back predictions by row id", r.get("ok") and len(rows) == 60 and rows[0][0] == "1", str(r)[:300])
    _, r2 = call("/ds/rerun", {"files": {"train.csv": CSV}, "preload": PRELOAD, "cells": [MODEL], "collect": "predictions"})
    check("the re-run is reproducible", r2.get("collected", {}).get("rows") == rows)
    _, r = call("/ds/rerun", {"files": {"train.csv": CSV}, "preload": PRELOAD, "cells": ["y = 1"], "collect": "predictions"})
    check("a notebook with no predictions is told so", not r["collected"]["ok"] and "predictions" in r["collected"]["error"], r)
    call("/ds/close", {"session": s})
else:
    print("data science: skipped (no data science image)")

print()
print("ALL PASSED" if not failures else f"{len(failures)} FAILED: " + "; ".join(failures))
sys.exit(1 if failures else 0)
