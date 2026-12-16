#!/usr/bin/env python3
"""A stand-in for the parts of GitHub that the release build's updater reads, for the OTA check.

  fake_github.py <port> <cert-chain.pem> <key.pem> <files-dir> <state.json> <log>

Serves over TLS what the app asks of api.github.com and github.com for the owner's repository,
and of the host GitHub sends downloads on to. What it answers comes from <state.json>, read
again for every request, so the check can change it between steps:

  {"release": "none" | "down" | "good" | "foreign" | "lying" | "later",
   "apk": "ok" | "drop" | "stall",
   "rate": <bytes per second for the package, 0 for no limit>}

  release  none: no release (404 everywhere); down: GitHub is busy (503);
           good: release v0.2.1, update.json and update.apk from <files-dir>;
           foreign: v0.2.1 again, but foreign.json and foreign.apk (another signing key), so
             its manifest names that other key's certificate;
           lying: v0.2.1 again, whose manifest (lying.json) names the release key's
             certificate and foreign.apk's checksum, with foreign.apk as its package;
           later: v0.2.2, later.json, with update.apk as its package.
  apk      ok: the whole package; drop: its first MiB, then the connection breaks;
           stall: its first MiB, then nothing for 90 s.

Every request is logged as one line: time, host, method, path, status and bytes sent. The
releases exist only in this process: nothing is published anywhere.
"""
import json
import socket
import ssl
import sys
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlsplit

REPOSITORY = "yigitsozbir-alt/zumros-tv"
ASSET_HOST = "release-assets.githubusercontent.com"
RELEASES = {
    "good": ("v0.2.1", "update.json", "update.apk"),
    "foreign": ("v0.2.1", "foreign.json", "foreign.apk"),
    "lying": ("v0.2.1", "lying.json", "foreign.apk"),
    "later": ("v0.2.2", "later.json", "update.apk"),
}
CHUNK = 16 * 1024
BREAK_AFTER = 1024 * 1024
STALL_SECONDS = 90

port, chain, key, files, state_path, log_path = sys.argv[1:7]
log_lock = threading.Lock()


def log(line):
    with log_lock, open(log_path, "a", encoding="utf-8") as out:
        out.write(time.strftime("%H:%M:%S ") + line + "\n")


def state():
    try:
        with open(state_path, encoding="utf-8") as source:
            return json.load(source)
    except (OSError, ValueError):
        return {"release": "none", "apk": "ok", "rate": 0}


def read(name):
    with open(f"{files}/{name}", "rb") as source:
        return source.read()


def release_json(tag, manifest, package):
    def asset(number, name, local, content_type):
        return {
            "url": f"https://api.github.com/repos/{REPOSITORY}/releases/assets/{number}",
            "id": number,
            "name": name,
            "label": "",
            "content_type": content_type,
            "state": "uploaded",
            "size": len(read(local)),
            "download_count": 0,
            "browser_download_url": f"https://github.com/{REPOSITORY}/releases/download/{tag}/{name}",
        }

    return {
        "url": f"https://api.github.com/repos/{REPOSITORY}/releases/1",
        "html_url": f"https://github.com/{REPOSITORY}/releases/tag/{tag}",
        "id": 1,
        "tag_name": tag,
        "target_commitish": "stand-in",
        "name": f"ZUMROS TV {tag}",
        "draft": False,
        "prerelease": False,
        "created_at": "2026-12-16T12:00:00Z",
        "published_at": "2026-12-16T12:00:00Z",
        "assets": [
            asset(11, "app-release.apk", package, "application/vnd.android.package-archive"),
            asset(12, "update.json", manifest, "application/json"),
        ],
        "body": "A stand-in release for the OTA check. It was never published.",
    }


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    server_version = "stand-in"
    sys_version = ""
    timeout = 120

    def log_message(self, *_):
        pass

    def record(self, status, sent, note=""):
        log(f"{self.headers.get('Host', '?')} {self.command} {self.path} -> {status} {sent}{note}")

    def answer(self, status, body=b"", content_type="application/json; charset=utf-8", headers=None):
        self.send_response(status)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(body)))
        for name, value in (headers or {}).items():
            self.send_header(name, value)
        self.end_headers()
        if self.command != "HEAD":
            self.wfile.write(body)
        self.record(status, len(body))

    def not_found(self):
        self.answer(404, b'{"message":"Not Found","status":"404"}')

    def do_HEAD(self):
        self.do_GET()

    def do_GET(self):
        host = (self.headers.get("Host") or "").split(":")[0]
        path = urlsplit(self.path).path
        now = state()
        kind = now.get("release", "none")
        release = RELEASES.get(kind)
        if host == "api.github.com" and path == f"/repos/{REPOSITORY}/releases/latest":
            if kind == "down":
                return self.answer(503, b'{"message":"Service Unavailable"}')
            if release is None:
                return self.not_found()
            return self.answer(200, json.dumps(release_json(*release)).encode())
        if host == "github.com" and path.startswith(f"/{REPOSITORY}/releases/download/"):
            parts = path.split("/")
            tag, name = parts[-2], parts[-1]
            if release is None or tag != release[0] or name not in ("update.json", "app-release.apk"):
                return self.answer(404, b"Not Found", "text/plain")
            # As GitHub does: the download address sends the client on to the asset host.
            target = (f"https://{ASSET_HOST}/github-production-release-asset/1/{tag}/{name}"
                      "?sp=r&sv=2018-11-09&sr=b&spr=https&sig=stand-in&rsct=application%2Foctet-stream")
            return self.answer(302, b"", "text/html; charset=utf-8", {"Location": target})
        if host == ASSET_HOST and path.startswith("/github-production-release-asset/1/"):
            parts = path.split("/")
            tag, name = parts[-2], parts[-1]
            if release is None or tag != release[0]:
                return self.answer(404, b"Not Found", "text/plain")
            if name == "update.json":
                return self.answer(200, read(release[1]), "application/octet-stream")
            if name == "app-release.apk":
                return self.package(read(release[2]), now.get("apk", "ok"), int(now.get("rate", 0) or 0))
            return self.answer(404, b"Not Found", "text/plain")
        return self.not_found()

    def package(self, body, mode, rate):
        self.send_response(200)
        self.send_header("Content-Type", "application/octet-stream")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        if self.command == "HEAD":
            return self.record(200, 0)
        sent = 0
        started = time.monotonic()
        try:
            while sent < len(body):
                if mode in ("drop", "stall") and sent >= BREAK_AFTER:
                    if mode == "stall":
                        self.record(200, sent, f" (stalled after {sent} of {len(body)} bytes)")
                        time.sleep(STALL_SECONDS)
                    else:
                        self.record(200, sent, f" (broke the connection after {sent} of {len(body)} bytes)")
                    self.close_connection = True
                    try:
                        self.connection.shutdown(socket.SHUT_RDWR)
                    except OSError:
                        pass
                    return
                piece = body[sent:sent + CHUNK]
                self.wfile.write(piece)
                sent += len(piece)
                if rate > 0:
                    ahead = sent / rate - (time.monotonic() - started)
                    if ahead > 0:
                        time.sleep(ahead)
        except OSError as error:
            self.close_connection = True
            return self.record(200, sent, f" (the client went away: {error.__class__.__name__})")
        self.record(200, sent)


class Server(ThreadingHTTPServer):
    daemon_threads = True
    allow_reuse_address = True

    def __init__(self, address, context):
        super().__init__(address, Handler)
        self.context = context

    def finish_request(self, request, client_address):
        # The handshake runs here, in the request's own thread, so that one that fails is logged.
        request.settimeout(60)
        try:
            secured = self.context.wrap_socket(request, server_side=True)
        except (ssl.SSLError, OSError) as error:
            log(f"TLS handshake failed: {error}")
            request.close()
            return
        try:
            self.RequestHandlerClass(secured, client_address, self)
        finally:
            secured.close()


def main():
    context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    context.load_cert_chain(chain, key)
    server = Server(("0.0.0.0", int(port)), context)
    log(f"listening on {port}")
    server.serve_forever()


if __name__ == "__main__":
    main()
