#!/usr/bin/env python3
"""Emulates the three timeout(1) dialects the fetch script supports, so every deadline
mechanism runs in every test stage (macOS has no busybox, the busybox stage has no
coreutils). run.sh installs a wrapper "timeout" in a directory first in PATH:
  #!/bin/sh
  FAKE_TIMEOUT_DIALECT=bb128 exec python3 .../fake_timeout.py "$@"
(exec keeps the PID, so in the busybox dialects $! is the client's PID as on the device).

  bb128      busybox <= 1.29 (Kindle 1.28.3): timeout [-t SECS] [-s SIG] PROG ARGS
             Process layout as in busybox timeout.c: the calling process execs PROG
             (so $! is the client's PID) after forking a watcher that sends SIG (TERM)
             to it after SECS. No KILL escalation. Other syntax: usage error, exit 1.
  coreutils  timeout [-k KILL] [-s SIG] SECS PROG ARGS: child process, TERM after SECS,
             KILL KILL seconds later; exit 124 on timeout. "-t": exit 125.
  bb130      busybox >= 1.30: timeout [-s SIG] SECS PROG ARGS, same layout as bb128,
             no -k, no -t (usage error, exit 1).
"""
import os
import signal
import sys
import time

DIALECT = os.environ.get("FAKE_TIMEOUT_DIALECT", "")
LOG = os.environ.get("FAKE_TIMEOUT_LOG")


def usage(code):
    sys.stderr.write("timeout: usage error (%s)\n" % DIALECT)
    sys.exit(code)


def log(msg):
    if LOG:
        with open(LOG, "a") as f:
            f.write(msg + "\n")


def num(v):
    try:
        return float(v)
    except ValueError:
        return None


args = sys.argv[1:]
secs = kill_after = None
sig = signal.SIGTERM
while args and args[0].startswith("-") and args[0] != "-":
    opt = args.pop(0)
    if opt == "-t" and DIALECT == "bb128" and args:
        secs = num(args.pop(0))
    elif opt == "-k" and DIALECT == "coreutils" and args:
        kill_after = num(args.pop(0))
    elif opt == "-s" and args:
        name = args.pop(0)
        sig = getattr(signal, "SIG" + name, None) or usage(1)
    else:
        usage(125 if DIALECT == "coreutils" else 1)
if DIALECT == "bb128":
    if secs is None:
        secs = 10
else:
    if not args:
        usage(125 if DIALECT == "coreutils" else 1)
    secs = num(args.pop(0))
if secs is None or not args:
    usage(125 if DIALECT == "coreutils" else 1)
log("%s secs=%s kill_after=%s prog=%s" % (DIALECT, secs, kill_after, os.path.basename(args[0])))

if DIALECT in ("bb128", "bb130"):
    target = os.getpid()
    if os.fork() == 0:
        # watcher (grandchild in busybox; a child is enough here): detach, wait, signal
        os.setsid()
        # do not hold the client's stdout pipe open (the body pipe would never see EOF)
        nul = os.open(os.devnull, os.O_RDWR)
        for fd in (0, 1, 2):
            os.dup2(nul, fd)
        end = time.time() + secs
        while time.time() < end:
            time.sleep(0.05)
            try:
                os.kill(target, 0)
            except OSError:
                os._exit(0)
        try:
            os.kill(target, sig)
        except OSError:
            pass
        os._exit(0)
    try:
        os.execvp(args[0], args)
    except OSError:
        sys.exit(127)

# coreutils
pid = os.fork()
if pid == 0:
    try:
        os.execvp(args[0], args)
    except OSError:
        os._exit(127)
end = time.time() + secs
timed_out = False
while True:
    r, status = os.waitpid(pid, os.WNOHANG)
    if r:
        break
    if not timed_out and time.time() >= end:
        timed_out = True
        os.kill(pid, sig)
        if kill_after is not None:
            end_kill = time.time() + kill_after
    if timed_out and kill_after is not None and time.time() >= end_kill:
        os.kill(pid, signal.SIGKILL)
        kill_after = None
    time.sleep(0.05)
if timed_out:
    sys.exit(124)
if os.WIFSIGNALED(status):
    sys.exit(128 + os.WTERMSIG(status))
sys.exit(os.WEXITSTATUS(status))
