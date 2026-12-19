#!/usr/bin/env python3
"""Inkboard image endpoint stub for the kindle/ script tests.

Listens on 127.0.0.1 on an ephemeral port, writes the port to <dir>/port and appends
the raw request target (path + query, exactly as received) of every request to
<dir>/requests.log. Behaviour per request comes from <dir>/config.json (re-read on
every request, so a test case only rewrites that file):

  mode        ok | notpng | wrongsize | truncated | empty | status
  status      HTTP status for mode=status (e.g. 401, 500)
  fail_first  answer the first N requests with HTTP 500 (counted in <dir>/count)
  token       expected token (decoded); a different or missing token gives 401
  width, height
  headers     extra response headers, e.g. {"X-Inkboard-Schedule": "..."}

Exits by itself after --lifetime seconds so that no server is left behind.
"""
import argparse
import json
import os
import struct
import sys
import threading
import zlib
from http.server import BaseHTTPRequestHandler, HTTPServer
from urllib.parse import parse_qs, urlsplit


def png(width, height, iend=True):
    def chunk(kind, data):
        body = kind + data
        return struct.pack(">I", len(data)) + body + struct.pack(">I", zlib.crc32(body) & 0xFFFFFFFF)

    raw = b"".join(b"\x00" + bytes((x * 255 // max(width - 1, 1)) & 0xF0 for x in range(width)) for _ in range(height))
    out = b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", width, height, 8, 0, 0, 0, 0))
    out += chunk(b"IDAT", zlib.compress(raw, 9))
    if iend:
        out += chunk(b"IEND", b"")
    return out


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--dir", required=True)
    ap.add_argument("--lifetime", type=int, default=900)
    args = ap.parse_args()
    d = args.dir
    lock = threading.Lock()

    class Handler(BaseHTTPRequestHandler):
        protocol_version = "HTTP/1.1"

        def log_message(self, fmt, *a):
            pass

        def send(self, status, body, ctype, extra=None):
            self.send_response(status)
            self.send_header("Content-Type", ctype)
            self.send_header("Content-Length", str(len(body)))
            self.send_header("Cache-Control", "no-store")
            for k, v in (extra or {}).items():
                self.send_header(k, v)
            self.send_header("Connection", "close")
            self.end_headers()
            self.wfile.write(body)

        def do_GET(self):
            with lock:
                with open(os.path.join(d, "requests.log"), "a", encoding="utf-8") as f:
                    f.write(self.path + "\n")
                with open(os.path.join(d, "config.json"), encoding="utf-8") as f:
                    cfg = json.load(f)
                count_file = os.path.join(d, "count")
                count = int(open(count_file).read()) if os.path.exists(count_file) else 0
                count += 1
                with open(count_file, "w") as f:
                    f.write(str(count))
            w, h = cfg.get("width", 1072), cfg.get("height", 1448)
            if count <= cfg.get("fail_first", 0):
                return self.send(500, b"temporary failure\n", "text/plain")
            parts = urlsplit(self.path)
            q = parse_qs(parts.query, keep_blank_values=True)
            if not parts.path.startswith("/api/targets/") or not parts.path.endswith("/image.png"):
                return self.send(404, b"not found\n", "text/plain")
            if "token" in cfg and q.get("token") != [cfg["token"]]:
                return self.send(401, b"bad token\n", "text/plain")
            mode = cfg.get("mode", "ok")
            headers = cfg.get("headers", {})
            if mode == "ok":
                return self.send(200, png(w, h), "image/png", headers)
            if mode == "notpng":
                return self.send(200, b"<html><body>captive portal</body></html>\n" * 4, "text/html", headers)
            if mode == "wrongsize":
                return self.send(200, png(600, 800), "image/png", headers)
            if mode == "truncated":
                return self.send(200, png(w, h, iend=False), "image/png", headers)
            if mode == "empty":
                return self.send(200, b"", "image/png", headers)
            if mode == "status":
                return self.send(int(cfg.get("status", 500)), b"error\n", "text/plain")
            return self.send(500, b"unknown mode\n", "text/plain")

    srv = HTTPServer(("127.0.0.1", 0), Handler)
    tmp = os.path.join(d, "port.tmp")
    with open(tmp, "w") as f:
        f.write(str(srv.server_address[1]))
    os.replace(tmp, os.path.join(d, "port"))
    threading.Timer(args.lifetime, lambda: os._exit(0)).start()
    try:
        srv.serve_forever()
    except KeyboardInterrupt:
        pass
    sys.exit(0)


if __name__ == "__main__":
    main()
