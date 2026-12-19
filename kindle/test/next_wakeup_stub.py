#!/usr/bin/env python3
"""Stand-in for kindle-dash's next-wakeup binary (tests only).

Port of kindle-dash src/next-wakeup/src/main.rs (commit c83842e) and of
cron-parser 0.7.7 src/lib.rs `parse` / `parse_field`, the crate version pinned in
src/next-wakeup/Cargo.lock. Same quirks on purpose:
  - only `*`, `*/N`, `N`, `A-B` and lists; `A-B/N` is an error;
  - day of month and day of week must both match (AND, not cron's OR);
  - a day-of-week mismatch adds one day while keeping hour and minute;
  - local times in a DST gap are skipped minute by minute, ambiguous ones use the
    later instant (chrono `.latest()`);
  - an invalid expression makes the binary panic ("Invalid cron schedule"), exit 101.
"now" comes from INKBOARD_TEST_NOW (ISO 8601 with offset), else the real clock.
Every call is appended to INKBOARD_TEST_STUB_LOG if set.
"""
import os
import sys
from datetime import datetime, timedelta, timezone
from zoneinfo import ZoneInfo

DOW = {"SUN": 0, "MON": 1, "TUE": 2, "WED": 3, "THU": 4, "FRI": 5, "SAT": 6}


class CronError(Exception):
    pass


def to_u32(s):
    if not s.isdigit():
        raise CronError(f"not a number: {s!r}")
    return int(s)


def parse_field(field, lo, hi):
    values = set()
    for f in [x for x in field.split(",") if x]:
        if f == "*":
            values.update(range(lo, hi + 1))
        elif f.startswith("*/"):
            step = to_u32(f[2:])
            if step > hi:
                raise CronError("invalid value")
            if step == 0:
                raise CronError("step 0 panics in Rust step_by")
            values.update(range(lo, hi + 1, step))
        elif "-" in f:
            parts = f.split("-")
            if len(parts) != 2:
                raise CronError("invalid range")
            a = DOW.get(parts[0].upper())
            a = a if a is not None else to_u32(parts[0])
            b = DOW.get(parts[1].upper())
            b = b if b is not None else to_u32(parts[1])
            if a > b or b > hi:
                raise CronError("invalid range")
            values.update(range(a, b + 1))
        else:
            d = DOW.get(f.upper())
            if d is not None:
                values.add(d)
            else:
                v = to_u32(f)
                if v > hi:
                    raise CronError("invalid value")
                values.add(v)
    return values


def resolve_latest(naive, tz):
    """chrono from_local_datetime(..).latest(): None in a gap, later instant if ambiguous."""
    for fold in (1, 0):
        cand = naive.replace(tzinfo=tz, fold=fold)
        back = cand.astimezone(timezone.utc).astimezone(tz).replace(tzinfo=None)
        if back == naive:
            return cand
    return None


def next_after(cron, now):
    tz = now.tzinfo
    nxt = now.replace(tzinfo=None) + timedelta(minutes=1)
    nxt = nxt.replace(second=0, microsecond=0)
    fields = cron.split()
    if len(fields) > 5:
        raise CronError("invalid cron")
    if len(fields) < 5:
        raise CronError("index out of bounds (panic)")
    while True:
        if nxt.year - now.year > 4:
            raise CronError("invalid cron")
        if nxt.month not in parse_field(fields[3], 1, 12):
            nxt = datetime(nxt.year + 1, 1, 1) if nxt.month == 12 else datetime(nxt.year, nxt.month + 1, 1)
            continue
        if nxt.day not in parse_field(fields[2], 1, 31):
            nxt = (nxt + timedelta(days=1)).replace(hour=0, minute=0)
            continue
        if nxt.hour not in parse_field(fields[1], 0, 23):
            nxt = (nxt + timedelta(hours=1)).replace(minute=0)
            continue
        if nxt.minute not in parse_field(fields[0], 0, 59):
            nxt = nxt + timedelta(minutes=1)
            continue
        if (nxt.weekday() + 1) % 7 not in parse_field(fields[4], 0, 6):
            nxt = nxt + timedelta(days=1)
            continue
        dt = resolve_latest(nxt, tz)
        if dt is not None:
            return dt
        nxt = nxt + timedelta(minutes=1)


def main():
    schedule = tz = None
    args = sys.argv[1:]
    i = 0
    while i < len(args):
        a = args[i]
        for name in ("--schedule", "-s"):
            if a.startswith(name + "="):
                schedule = a.split("=", 1)[1]
            elif a == name:
                i += 1
                schedule = args[i]
        for name in ("--timezone", "-tz"):
            if a.startswith(name + "="):
                tz = a.split("=", 1)[1]
            elif a == name:
                i += 1
                tz = args[i]
        i += 1
    log = os.environ.get("INKBOARD_TEST_STUB_LOG")
    if log:
        with open(log, "a", encoding="utf-8") as f:
            f.write(f"next-wakeup.bin --schedule={schedule} --timezone={tz}\n")
    if schedule is None or tz is None:
        print("Error: missing argument.", file=sys.stderr)
        sys.exit(1)
    try:
        zone = ZoneInfo(tz)
    except Exception:
        print("Error: invalid timezone.", file=sys.stderr)
        sys.exit(1)
    env_now = os.environ.get("INKBOARD_TEST_NOW")
    now = datetime.fromisoformat(env_now) if env_now else datetime.now(timezone.utc)
    now = now.astimezone(zone)
    try:
        nxt = next_after(schedule, now)
    except CronError as e:
        print(f"thread 'main' panicked at 'Invalid cron schedule: {e}'", file=sys.stderr)
        sys.exit(101)
    diff = nxt.astimezone(timezone.utc) - now.astimezone(timezone.utc)
    secs = int(diff.total_seconds())  # chrono num_seconds truncates toward zero
    print(secs)


if __name__ == "__main__":
    main()
