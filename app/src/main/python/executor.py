"""
Sandboxed Python executor for Hawkeye.

Gemma 4 generates code; this module runs it and returns the result.
Only safe builtins are exposed — no file I/O, no subprocess, no network.
"""

import sys
import io
import math
import traceback

_SAFE_BUILTINS = {
    "abs": abs, "round": round, "min": min, "max": max,
    "sum": sum, "len": len, "range": range, "enumerate": enumerate,
    "zip": zip, "map": map, "filter": filter, "sorted": sorted,
    "list": list, "dict": dict, "set": set, "tuple": tuple,
    "int": int, "float": float, "str": str, "bool": bool,
    "print": print, "isinstance": isinstance, "type": type,
    "math": math,
}

try:
    import numpy as np
    _SAFE_BUILTINS["np"] = np
    _SAFE_BUILTINS["numpy"] = np
except ImportError:
    pass


def run(code: str) -> str:
    """Execute Gemma-generated Python and return stdout output or an error string."""
    buf = io.StringIO()
    old_stdout = sys.stdout
    sys.stdout = buf
    try:
        exec(code, {"__builtins__": _SAFE_BUILTINS})  # noqa: S102
        result = buf.getvalue().strip()
        return result if result else "OK"
    except Exception:
        return "Error: " + traceback.format_exc(limit=3)
    finally:
        sys.stdout = old_stdout


def run_expr(expr: str) -> str:
    """Evaluate a single expression and return its repr."""
    try:
        value = eval(expr, {"__builtins__": _SAFE_BUILTINS})  # noqa: S307
        return str(value)
    except Exception as e:
        return f"Error: {e}"
