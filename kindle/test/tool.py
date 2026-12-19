#!/usr/bin/env python3
"""Helpers for kindle/test/run.sh, and the reference implementation of the template
rendering contract that Inkboard's server (M8) must follow.

  render [--unchecked] TEMPLATE OUT KEY=VALUE...
        Render a template: every @@KEY@@ sits inside single quotes in the template; the
        value is inserted with ' -> '\\''. Values containing newline or NUL are always
        rejected; every value is validated against VALIDATORS (--unchecked skips that,
        only for tests of the script's own checks). Fails if a placeholder is left or
        a key is unused or unknown.
  config OUT KEY=VALUE...      write the stub server's config.json
  urlencode VALUE              percent-encoding as the fetch script does it
  special-token                a token with shell and URL metacharacters
  free-port                    a TCP port on 127.0.0.1 that nothing listens on
  validate-schedule LIST       exit 0 if LIST is a valid X-Inkboard-Schedule value
  tz-posix NAME                POSIX TZ rule of a zone (footer of the TZif file)
  epoch ISO                    seconds since the epoch of an ISO 8601 time
"""
import json
import os
import re
import socket
import sys
from datetime import datetime
from urllib.parse import quote

SPECIAL_TOKEN = "a b&c=d'e%f+g/h?#ü\"$x`y\\z;*"

DOW = {"SUN": 0, "MON": 1, "TUE": 2, "WED": 3, "THU": 4, "FRI": 5, "SAT": 6}


def _value(v, lo, hi, dow):
    if dow and v.upper() in DOW:
        return DOW[v.upper()]
    if not re.fullmatch(r"[0-9]{1,9}", v):
        return None
    n = int(v)
    return n if lo <= n <= hi else None


def cron_field(field, lo, hi, dow):
    """Same rules as cron_field() in fetch-dashboard.sh.tmpl / next-wakeup."""
    if not field or field.startswith(",") or field.endswith(",") or ",," in field:
        return False
    for e in field.split(","):
        if e == "*":
            continue
        if e.startswith("*/"):
            n = e[2:]
            if not re.fullmatch(r"[0-9]{1,9}", n) or not 1 <= int(n) <= hi:
                return False
            continue
        if e.count("-") > 1 or "/" in e:
            return False
        if "-" in e:
            a, b = e.split("-")
            a, b = _value(a, lo, hi, dow), _value(b, lo, hi, dow)
            if a is None or b is None or a > b:
                return False
            continue
        if _value(e, lo, hi, dow) is None:
            return False
    return True


def cron_expr(expr):
    f = expr.split()
    return len(f) == 5 and all(
        cron_field(x, lo, hi, d) for x, (lo, hi, d) in zip(f, [(0, 59, 0), (0, 23, 0), (1, 31, 0), (1, 12, 0), (0, 6, 1)])
    )


def schedule_list(s):
    if not s or len(s) > 1024 or not re.fullmatch(r"[0-9A-Za-z*,/; -]+", s):
        return False
    parts = s.split(";")
    if parts and parts[-1] == "":
        parts = parts[:-1]
    return 1 <= len(parts) <= 16 and all(cron_expr(p) for p in parts)


def timezone_name(s):
    return (0 < len(s) <= 64 and re.fullmatch(r"[A-Za-z0-9_+/-]+", s) is not None
            and not s.startswith("/") and not s.endswith("/") and ".." not in s and "//" not in s)


def tz_posix(s):
    return (4 <= len(s) <= 64 and re.fullmatch(r"[A-Za-z<][A-Za-z0-9<>+,./:-]*", s) is not None
            and re.search(r"[0-9]", s) is not None)


def server_url(v):
    """http(s)://host[:port][/path]; a port, if given, is 1-65535 (one colon, digits only)."""
    if re.fullmatch(r"https?://[A-Za-z0-9.:/_~%-]+", v) is None:
        return False
    authority = v.split("://", 1)[1].split("/", 1)[0]
    if ":" not in authority:
        return True
    host, _, port = authority.partition(":")
    return (host != "" and re.fullmatch(r"[0-9]{1,5}", port) is not None and 1 <= int(port) <= 65535)


def _int(lo, hi):
    return lambda v: re.fullmatch(r"[0-9]{1,9}", v) is not None and lo <= int(v) <= hi


VALIDATORS = {
    "INKBOARD_SERVER_URL": server_url,
    "INKBOARD_TARGET_ID": lambda v: re.fullmatch(r"[A-Za-z0-9_-]+", v) is not None,
    "INKBOARD_TOKEN": lambda v: len(v) > 0,
    "INKBOARD_SCRIPT_VERSION": _int(0, 999999999),
    "INKBOARD_WIDTH": _int(1, 20000),
    "INKBOARD_HEIGHT": _int(1, 20000),
    "INKBOARD_WIFI_TEST_HOST": lambda v: re.fullmatch(r"[A-Za-z0-9.:-]{1,253}", v) is not None,
    "INKBOARD_TIMEZONE": timezone_name,
    "INKBOARD_TZ_POSIX": tz_posix,
    "INKBOARD_FALLBACK_SCHEDULE": cron_expr,
    "INKBOARD_SCHEDULE": schedule_list,
    "INKBOARD_SLEEP_SCREEN_INTERVAL": _int(1, 31536000),
}


def render(src, dst, pairs, checked=True):
    text = open(src, encoding="utf-8").read()
    values = {}
    for p in pairs:
        k, v = p.split("=", 1)
        if "\n" in v or "\r" in v or "\0" in v:
            sys.exit(f"render: value of {k} contains a newline, carriage return or NUL")
        if checked:
            if k not in VALIDATORS:
                sys.exit(f"render: unknown key {k}")
            if not VALIDATORS[k](v):
                sys.exit(f"render: invalid value for {k}")
        values[k] = v
    used = set()

    def sub(m):
        key = m.group(1)
        if key not in values:
            sys.exit(f"render: no value for {key}")
        used.add(key)
        return values[key].replace("'", "'\\''")

    out = re.sub(r"@@([A-Z0-9_]+)@@", sub, text)
    unused = set(values) - used
    if unused:
        sys.exit(f"render: unused values {sorted(unused)}")
    with open(dst, "w", encoding="utf-8") as f:
        f.write(out)


def tz_posix_of(name):
    for base in os.environ.get("PYTHONTZPATH", "/usr/share/zoneinfo").split(os.pathsep):
        p = os.path.join(base, name)
        if os.path.isfile(p):
            data = open(p, "rb").read().rstrip(b"\n")
            return data[data.rfind(b"\n") + 1:].decode("ascii")
    sys.exit(f"no zoneinfo file for {name}")


def main():
    cmd = sys.argv[1]
    if cmd == "render":
        args = sys.argv[2:]
        checked = True
        if args and args[0] == "--unchecked":
            checked = False
            args = args[1:]
        render(args[0], args[1], args[2:], checked)
    elif cmd == "config":
        # config OUT key=value ... ; header.NAME=VALUE goes into "headers";
        # width, height, status, fail_first are numbers
        cfg = {"headers": {}}
        for p in sys.argv[3:]:
            k, v = p.split("=", 1)
            if k.startswith("header."):
                cfg["headers"][k[len("header."):]] = v
            elif k in ("width", "height", "status", "fail_first"):
                cfg[k] = int(v)
            else:
                cfg[k] = v
        tmp = sys.argv[2] + ".tmp"
        with open(tmp, "w", encoding="utf-8") as f:
            json.dump(cfg, f)
        os.replace(tmp, sys.argv[2])
    elif cmd == "urlencode":
        sys.stdout.write(quote(sys.argv[2], safe="-._~"))
    elif cmd == "special-token":
        sys.stdout.write(SPECIAL_TOKEN)
    elif cmd == "free-port":
        s = socket.socket()
        s.bind(("127.0.0.1", 0))
        port = s.getsockname()[1]
        s.close()
        sys.stdout.write(str(port))
    elif cmd == "validate-schedule":
        sys.exit(0 if schedule_list(sys.argv[2]) else 1)
    elif cmd == "tz-posix":
        sys.stdout.write(tz_posix_of(sys.argv[2]))
    elif cmd == "epoch":
        sys.stdout.write(str(int(datetime.fromisoformat(sys.argv[2]).timestamp())))
    else:
        sys.exit(f"unknown command {cmd}")


if __name__ == "__main__":
    main()
