"""Loopback-only HTTPS fixture for the Android contract test."""
import base64
import json
import socket
import ssl
import sys
from http.server import BaseHTTPRequestHandler, HTTPServer

jobs = {}
paired = False
revoked = False
output = ("x" * 65535 + "€ später").encode()
token = "fixture-token"

class Fixture(BaseHTTPRequestHandler):
    def log_message(self, *_):
        pass

    def send_json(self, code, data):
        body = json.dumps(data).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def json_body(self):
        return json.loads(self.rfile.read(int(self.headers["Content-Length"])))

    def authorized(self):
        if revoked or self.headers.get("Authorization") != "Bearer " + token:
            self.send_json(401, {"error": "unauthorized"})
            return False
        return True

    def do_POST(self):
        global paired
        assert self.path == "/api/v1/pair"
        assert not self.headers.get("Authorization")
        body = self.json_body()
        if paired or body != {"pairing_secret": "fixture-pairing", "device_name": "Android-Test"}:
            self.send_json(403, {"error": "pairing_denied"})
            return
        paired = True
        self.send_json(201, {"device_id": "e813086d-ca2b-4ad3-936d-44d79340bfc7", "token": token, "api_version": "v1"})

    def do_PUT(self):
        if not self.authorized():
            return
        uid = self.path.rsplit("/", 1)[-1]
        assert self.path == "/api/v1/jobs/" + uid and len(uid) == 36
        action = self.json_body()["action_id"]
        if action != "diagnose":
            self.send_json(403, {"error": "action_denied"})
            return
        if uid not in jobs:
            jobs[uid] = 0
            self.connection.shutdown(socket.SHUT_RDWR)
            print("one execution; intentionally lost first response", flush=True)
            return
        self.send_json(200, {"job_id": uid, "status_url": self.path})

    def do_GET(self):
        if not self.authorized():
            return
        if self.path == "/api/v1/actions":
            self.send_json(200, {"api_version": "v1", "server_name": "fixture", "extra": 1, "actions": [
                {"id": "diagnose", "name": "Diagnose", "description": "Fixture", "privileged": False, "timeout_seconds": 30}]})
            return
        path, offset = self.path.split("?offset=")
        uid = path.rsplit("/", 1)[-1]
        offset = int(offset)
        jobs[uid] += 1
        end = min(offset + 65536, len(output))
        running = jobs[uid] == 1
        self.send_json(200, dict(job_id=uid, action="diagnose", state="running" if running else "succeeded",
            created=1.5, started=2.2, finished=None if running else 3.2,
            exit_code=None if running else 0, reason=None, offset=offset, next_offset=end,
            output_base64=base64.b64encode(output[offset:end]).decode(), output_size=len(output), output_truncated=False))

    def do_DELETE(self):
        global revoked
        assert self.path == "/api/v1/devices/self"
        if self.authorized():
            revoked = True
            self.send_json(200, {"revoked": True})

with HTTPServer(("127.0.0.1", int(sys.argv[1])), Fixture) as server:
    tls = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    tls.minimum_version = ssl.TLSVersion.TLSv1_2
    tls.load_cert_chain(sys.argv[2], sys.argv[3])
    server.socket = tls.wrap_socket(server.socket, server_side=True)
    print("ready", flush=True)
    server.serve_forever()
