#!/usr/bin/env python3
"""Fake RTC wakealarm for the dash.sh tests, with the kernel's semantics.

  fake_rtc.py DIR [INITIAL]

DIR/wakealarm becomes a FIFO. Like the Linux RTC class (drivers/rtc/rtc-sysfs.c,
wakealarm_store), writing a new alarm while one is still pending is rejected (EBUSY);
writing 0 clears the alarm. The fake cannot return EBUSY to the writer, so it records
the outcome instead: DIR/alarm holds the accepted alarm (0 = none), DIR/writes.log
every write and its result (one write per line, as echo produces; deterministic, see
the O_RDWR note below). INITIAL (default
999) is the alarm pending at start, so a writer that does not clear first is caught.
Exits after 60 s.
"""
import os
import sys
import threading

d = sys.argv[1]
alarm = int(sys.argv[2]) if len(sys.argv) > 2 else 999
fifo = os.path.join(d, "wakealarm")
if os.path.exists(fifo):
    os.remove(fifo)
os.mkfifo(fifo)
threading.Timer(60, lambda: os._exit(0)).start()


def save(line):
    with open(os.path.join(d, "alarm"), "w") as f:
        f.write(str(alarm))
    with open(os.path.join(d, "writes.log"), "a") as f:
        f.write(line + "\n")


save(f"initial {alarm}")


def write(data):
    global alarm
    try:
        value = int(data)
    except ValueError:
        save(f"write {data!r} -> EINVAL")
        return
    if value == 0:
        alarm = 0
        save("write 0 -> cleared")
    elif alarm != 0:
        save(f"write {value} -> EBUSY")
    else:
        alarm = value
        save(f"write {value} -> set")


# The FIFO is held open read-write for the whole lifetime: there is always a reader, so a
# writer's open() never blocks and a write never gets EPIPE/SIGPIPE, and there is always
# a writer, so read() never sees EOF between two echos. Lines are processed one by one.
fd = os.open(fifo, os.O_RDWR)
buf = b""
while True:
    chunk = os.read(fd, 4096)
    buf += chunk
    while b"\n" in buf:
        line, buf = buf.split(b"\n", 1)
        text = line.decode("ascii", "replace").strip()
        if text:
            write(text)
