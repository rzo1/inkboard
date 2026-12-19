#!/usr/bin/env python3
"""ADVERSARY test server (kindle/test/adversary_kindle.sh).

  adversary_server.py --dir DIR --mode drip|big [--seconds N] [--bytes N]

Listens on 127.0.0.1 on an ephemeral port and writes it to DIR/port.
  drip  answers 200 with a large Content-Length and then sends one byte per second
        for --seconds seconds, i.e. a peer that never stalls long enough for an idle
        timeout but never finishes either (bad Wi-Fi, broken proxy, hung servlet
        writing slowly);
  big   answers 200 with a valid-looking PNG signature followed by --bytes bytes and
        writes the number of bytes the client accepted to DIR/sent.
Exits after one request or after 120 s.
"""
import argparse
import os
import socket
import threading
import time


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--dir", required=True)
    ap.add_argument("--mode", required=True)
    ap.add_argument("--seconds", type=int, default=30)
    ap.add_argument("--bytes", type=int, default=64 * 1024 * 1024)
    a = ap.parse_args()
    threading.Timer(120, lambda: os._exit(0)).start()
    s = socket.socket()
    s.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    s.bind(("127.0.0.1", 0))
    s.listen(5)
    tmp = os.path.join(a.dir, "port.tmp")
    with open(tmp, "w") as f:
        f.write(str(s.getsockname()[1]))
    os.replace(tmp, os.path.join(a.dir, "port"))
    c, _ = s.accept()
    c.settimeout(5)
    try:
        c.recv(65536)
    except OSError:
        pass
    sent = 0
    try:
        if a.mode == "drip":
            c.sendall(b"HTTP/1.1 200 OK\r\nContent-Type: image/png\r\nContent-Length: 1000000\r\n"
                      b"Connection: close\r\n\r\n")
            c.sendall(b"\x89PNG\r\n\x1a\n")
            for _ in range(a.seconds):
                time.sleep(1)
                c.sendall(b"\x00")
                sent += 1
        else:
            c.sendall(b"HTTP/1.1 200 OK\r\nContent-Type: image/png\r\nContent-Length: %d\r\n"
                      b"Connection: close\r\n\r\n" % (a.bytes + 8))
            c.sendall(b"\x89PNG\r\n\x1a\n")
            chunk = b"\x00" * 65536
            while sent < a.bytes:
                n = min(len(chunk), a.bytes - sent)
                c.sendall(chunk[:n])
                sent += n
    except OSError:
        pass
    finally:
        with open(os.path.join(a.dir, "sent"), "w") as f:
            f.write(str(sent))
        try:
            c.close()
        except OSError:
            pass
    os._exit(0)


if __name__ == "__main__":
    main()
