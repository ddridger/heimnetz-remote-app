"""Loopback HTTPS fixture for two separate Android clients."""
import base64
import json
import ssl
import sys
import time
from http.server import BaseHTTPRequestHandler, HTTPServer
from urllib.parse import urlsplit, parse_qs

tokens = {"fixture-one": "one-test-token", "fixture-two": "two-test-token"}
paired = set()
jobs = {}
output = "Simulierter Diagnoseauftrag ✓\n".encode()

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
        token = self.headers.get("Authorization", "").removeprefix("Bearer ")
        if token in paired:
            return token
        self.send_json(401, {"error": "unauthorized"})
        return None

    def do_POST(self):
        assert self.path == "/api/v1/pair"
        token = tokens.get(self.json_body()["pairing_secret"])
        if not token or token in paired:
            self.send_json(403, {"error":"pairing_denied"})
            return
        paired.add(token)
        self.send_json(201, {"device_id":"test-device-"+str(len(paired)), "token":token, "api_version":"v1"})

    def do_PUT(self):
        token = self.authorized()
        if not token:
            return
        uid = self.path.rsplit("/", 1)[-1]
        assert self.json_body() == {"action_id":"diagnose"}
        if uid in jobs:
            self.send_json(200, {"job_id":uid,"status_url":self.path})
            return
        for key, (_, start) in jobs.items():
            if time.time() < start + 35:
                self.send_json(409, {"error":"action_in_progress","api_version":"v1","active_job_id":key,"active_state":"running","status_url":"/api/v1/jobs/"+key})
                return
        jobs[uid] = (token, time.time())
        print("started", uid, flush=True)
        self.send_json(202, {"job_id":uid,"status_url":self.path})

    def document(self, uid):
        _, created = jobs[uid]
        running = time.time() < created + 35
        return dict(job_id=uid, sequence=list(jobs).index(uid)+1, device_id="test-device-one",
                    device_name="App-Test A", action="diagnose", action_name="Diagnose",
                    state="running" if running else "succeeded", created=created, started=created,
                    finished=None if running else created+35, exit_code=None if running else 0,
                    reason=None, output_size=0 if running else len(output), output_truncated=False)

    def do_GET(self):
        if not self.authorized():
            return
        url = urlsplit(self.path)
        if url.path == "/api/v1/actions":
            self.send_json(200, {"api_version":"v1", "server_name":"fixture", "actions":[
                {"id":"diagnose","name":"Diagnose","description":"Placeholder for an exclusive maintenance job",
                 "privileged":False,"timeout_seconds":45}]})
            return
        if url.path == "/api/v1/jobs":
            self.send_json(200, {"api_version":"v1", "jobs":[self.document(uid) for uid in jobs], "server_name":"fixture","next_before":None})
            return
        uid = url.path.rsplit("/", 1)[-1]
        if uid not in jobs:
            self.send_json(404, {"error":"job_not_found"})
            return
        data = self.document(uid)
        offset = int(parse_qs(url.query)["offset"][0])
        page = output[offset:] if data["state"] == "succeeded" else b""
        self.send_json(200, dict(data, output_base64=base64.b64encode(page).decode(),
                                 offset=offset, next_offset=offset+len(page)))

with HTTPServer(("127.0.0.1", int(sys.argv[1])), Fixture) as server:
    tls = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    tls.minimum_version = ssl.TLSVersion.TLSv1_2
    tls.load_cert_chain(sys.argv[2], sys.argv[3])
    server.socket = tls.wrap_socket(server.socket, server_side=True)
    print("ready", flush=True)
    server.serve_forever()
