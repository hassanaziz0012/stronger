#!/usr/bin/env python3
"""A tiny proxy in front of the local Worker, for the "gym with no signal" tests.

  python3 e2e/proxy.py [--listen 8788] [--upstream http://127.0.0.1:8787]

The phone talks to this instead of the Worker. Everything is passed through, except
`POST /api/sync` while a failure mode is set. Control it from the host (never from the phone):

  POST /__proxy/mode?value=pass            pass everything through (the default)
  POST /__proxy/mode?value=before[&count=N]  answer 503 without asking the Worker
  POST /__proxy/mode?value=after[&count=N]   ask the Worker (it keeps the data), then answer 503:
                                             the response is lost, so the phone must send again
  GET  /__proxy/stats                      {"mode", "remaining", "sync_posts", "failed", "passed"}

`count` limits how many syncs fail; after that the mode goes back to pass. No count = until changed.
"""
import argparse
import http.client
import json
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlparse

state = {"mode": "pass", "remaining": -1, "sync_posts": 0, "failed": 0, "passed": 0}
lock = threading.Lock()
UPSTREAM = ("127.0.0.1", 8787)
HOP = {"connection", "keep-alive", "transfer-encoding", "te", "trailer", "upgrade", "proxy-authorization", "proxy-authenticate", "content-length", "host"}


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.0"  # one request per connection keeps this simple

    def log_message(self, fmt, *args):  # quiet
        pass

    def _reply(self, code, body=b"", headers=None):
        self.send_response(code)
        for k, v in (headers or {}).items():
            self.send_header(k, v)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def _json(self, code, obj):
        self._reply(code, json.dumps(obj).encode(), {"Content-Type": "application/json"})

    def _control(self, url):
        if url.path == "/__proxy/stats":
            with lock:
                return self._json(200, dict(state))
        if url.path == "/__proxy/mode":
            q = parse_qs(url.query)
            mode = q.get("value", ["pass"])[0]
            if mode not in ("pass", "before", "after"):
                return self._json(400, {"error": "mode must be pass, before or after"})
            with lock:
                state["mode"] = mode
                state["remaining"] = int(q.get("count", ["-1"])[0]) if mode != "pass" else -1
                return self._json(200, dict(state))
        return self._json(404, {"error": "unknown control path"})

    def _handle(self):
        url = urlparse(self.path)
        if url.path.startswith("/__proxy/"):
            return self._control(url)
        length = int(self.headers.get("Content-Length") or 0)
        body = self.rfile.read(length) if length else None
        fail = None
        if self.command == "POST" and url.path == "/api/sync":
            with lock:
                state["sync_posts"] += 1
                if state["mode"] != "pass" and state["remaining"] != 0:
                    fail = state["mode"]
                    state["failed"] += 1
                    if state["remaining"] > 0:
                        state["remaining"] -= 1
                        if state["remaining"] == 0:
                            state["mode"] = "pass"
                else:
                    state["passed"] += 1
        if fail == "before":
            return self._json(503, {"error": "e2e proxy: no signal"})
        headers = {k: v for k, v in self.headers.items() if k.lower() not in HOP}
        try:
            conn = http.client.HTTPConnection(*UPSTREAM, timeout=120)
            conn.request(self.command, self.path, body=body, headers=headers)
            resp = conn.getresponse()
            data = resp.read()
            out = {k: v for k, v in resp.getheaders() if k.lower() not in HOP}
            code = resp.status
            conn.close()
        except OSError as e:
            return self._json(502, {"error": f"e2e proxy: upstream unreachable: {e}"})
        if fail == "after":
            return self._json(503, {"error": "e2e proxy: response lost"})
        self._reply(code, data, out)

    do_GET = do_POST = do_PUT = do_DELETE = _handle


def main():
    global UPSTREAM
    ap = argparse.ArgumentParser()
    ap.add_argument("--listen", type=int, default=8788)
    ap.add_argument("--upstream", default="http://127.0.0.1:8787")
    args = ap.parse_args()
    u = urlparse(args.upstream)
    UPSTREAM = (u.hostname, u.port or 80)
    ThreadingHTTPServer(("0.0.0.0", args.listen), Handler).serve_forever()


if __name__ == "__main__":
    main()
