"""
The notebook kernel that runs inside the data science sandbox.

One JSON request per line on stdin, one JSON reply per line on stdout. It keeps the student's
variables between cells, captures what they print, and turns tables and charts into plain data
the website can draw. It holds no answers: private labels never enter this container.
"""
import ast
import base64
import contextlib
import io
import json
import os
import signal
import sys
import traceback

OUT = os.fdopen(os.dup(1), "w")      # the reply channel, kept apart from anything a cell prints
MAX_TEXT = 200_000
MAX_ROWS = 50
MAX_FIGURES = 6
scope = {"__name__": "__main__"}


def reply(obj):
    OUT.write(json.dumps(obj, default=str) + "\n")
    OUT.flush()


def table(value):
    import pandas as pd
    frame = value.to_frame() if isinstance(value, pd.Series) else value
    head = frame.head(MAX_ROWS)
    rows = [[None if pd.isna(v) else (v.item() if hasattr(v, "item") else v) for v in row] for row in head.itertuples(index=True, name=None)]
    return {"type": "table", "columns": ["" if frame.index.name is None else str(frame.index.name)] + [str(c) for c in head.columns],
            "rows": rows, "shape": list(frame.shape), "truncated": len(frame) > MAX_ROWS}


def show(value):
    if value is None:
        return None
    try:
        import pandas as pd
        if isinstance(value, (pd.DataFrame, pd.Series)):
            return table(value)
    except Exception:
        pass
    text = repr(value)
    return {"type": "text", "text": text[:MAX_TEXT]}


def figures():
    out = []
    if "matplotlib.pyplot" not in sys.modules:
        return out
    import matplotlib.pyplot as plt
    for number in plt.get_fignums()[:MAX_FIGURES]:
        buffer = io.BytesIO()
        try:
            plt.figure(number).savefig(buffer, format="png", dpi=90, bbox_inches="tight")
            data = buffer.getvalue()
            if len(data) <= 1_500_000:
                out.append({"type": "image", "png": base64.b64encode(data).decode()})
        except Exception:
            pass
    plt.close("all")
    return out


def run(code, quiet=False):
    outputs = []
    stdout, stderr = io.StringIO(), io.StringIO()
    ok, error = True, None
    try:
        tree = ast.parse(code, "<cell>", "exec")
        last = None
        if tree.body and isinstance(tree.body[-1], ast.Expr):
            last = ast.Expression(tree.body.pop().value)
        with contextlib.redirect_stdout(stdout), contextlib.redirect_stderr(stderr):
            exec(compile(tree, "<cell>", "exec"), scope)
            if last is not None:
                value = eval(compile(last, "<cell>", "eval"), scope)
                shown = None if quiet else show(value)
                if shown:
                    outputs.append(shown)
    except KeyboardInterrupt:
        ok, error = False, "Interrupted."
    except BaseException:  # noqa: BLE001 - a cell may raise anything, including SystemExit
        ok = False
        lines = traceback.format_exc().splitlines()
        # Show the student their own frames, not the kernel's.
        keep = [l for i, l in enumerate(lines) if i == 0 or "kernel.py" not in l]
        error = "\n".join(keep)[-6000:]
    printed = stdout.getvalue()
    if printed:
        outputs.insert(0, {"type": "stream", "text": printed[:MAX_TEXT]})
    warned = stderr.getvalue()
    if warned and not quiet:
        outputs.append({"type": "stream", "text": warned[:20_000], "stderr": True})
    if not quiet:
        outputs.extend(figures())
    return {"ok": ok, "error": error, "outputs": outputs}


def collect(name):
    """Hands back the student's predictions as plain (id, value) pairs. Nothing is scored here."""
    if name not in scope:
        return {"ok": False, "error": f"No variable called {name} was found. Create it before submitting."}
    value = scope[name]
    try:
        import pandas as pd
        if isinstance(value, pd.DataFrame):
            if value.shape[1] < 2:
                return {"ok": False, "error": f"{name} needs two columns: the row id and the prediction."}
            pairs = list(zip(value.iloc[:, 0].tolist(), value.iloc[:, -1].tolist()))
        elif isinstance(value, pd.Series):
            pairs = list(zip(value.index.tolist(), value.tolist()))
        elif isinstance(value, dict):
            pairs = list(value.items())
        else:
            return {"ok": False, "error": f"{name} should be a table with the row id and the prediction."}
        if len(pairs) > 200_000:
            return {"ok": False, "error": "Too many predictions."}
        clean = []
        for key, v in pairs:
            v = v.item() if hasattr(v, "item") else v
            key = key.item() if hasattr(key, "item") else key
            clean.append([str(key), None if v is None or v != v else v])
        return {"ok": True, "rows": clean}
    except Exception as e:  # noqa: BLE001
        return {"ok": False, "error": f"Could not read {name}: {e}"}


def main():
    signal.signal(signal.SIGINT, signal.default_int_handler)
    os.environ.setdefault("MPLBACKEND", "Agg")
    for line in sys.stdin:
        try:
            message = json.loads(line)
        except ValueError:
            reply({"ok": False, "error": "bad request"})
            continue
        op = message.get("op")
        try:
            if op == "init":
                reply(run(message.get("preload") or "", quiet=True))
            elif op == "exec":
                reply(run(message.get("code") or "", quiet=bool(message.get("quiet"))))
            elif op == "collect":
                reply(collect(message.get("name") or "predictions"))
            else:
                reply({"ok": False, "error": "unknown request"})
        except KeyboardInterrupt:
            reply({"ok": False, "error": "Interrupted.", "outputs": []})


if __name__ == "__main__":
    main()
