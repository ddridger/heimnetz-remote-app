"""Run an app-to-app verification on two already booted disposable Android emulators."""
import concurrent.futures
import json
import os
import re
import shlex
import ssl
import subprocess
import sys
import time
import urllib.error
import urllib.request
import uuid
import xml.etree.ElementTree as ET
from pathlib import Path

PACKAGE = "de.heimnetz.remote"
LABEL = "Arnold"
DUMP = "/data/local/tmp/heimnetz-shared.xml"
UUID = re.compile(r"[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")

class Client:
    def __init__(self, serial, *, private=False):
        if not serial.startswith("emulator-"):
            raise ValueError("Use disposable emulators")
        self.prefix = ["adb", "-s", serial]
        self.bound = False
        self.private=private

    def cmd(self, *args, data=None):
        return subprocess.check_output(self.prefix + list(args), text=True, input=data, timeout=30)

    def nodes(self):
        self.cmd("shell", "uiautomator", "dump", DUMP)
        tree = ET.fromstring(self.cmd("exec-out", "cat", DUMP))
        return list(tree.iter("node"))

    def wait(self, predicate, seconds=18):
        end = time.monotonic() + seconds
        while time.monotonic() < end:
            nodes = self.nodes()
            match = next((node for node in nodes if predicate(node)), None)
            if match is not None:
                return match
            time.sleep(.25)
        if self.private:raise AssertionError(f"{self.prefix[-1]} UI condition not met")
        visible = [node.get("text") for node in nodes if node.get("text") and node.get("class") != "android.widget.EditText"]
        raise AssertionError(f"{self.prefix[-1]} UI condition not met: {visible}")

    def tap(self, node):
        x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.get("bounds", "")))
        self.cmd("shell", "input", "tap", str((x1+x2)//2), str((y1+y2)//2))

    def text(self, value):
        return self.wait(lambda n: n.get("text") == value)

    def open(self,build,bootstrap,*,label=LABEL,reverse=False,clear=True,client_name=None):
        if reverse:
            self.cmd("reverse","--no-rebind","tcp:18473","tcp:18473")
            self.bound=True
        self.cmd("install","--no-incremental","-r",str(Path(build)/"app-debug.apk"))
        if clear:self.cmd("shell","pm","clear",PACKAGE)
        self.cmd("shell","wm","dismiss-keyguard")
        self.cmd("shell","am","start","-W",f"{PACKAGE}/.Main")
        self.tap(self.wait(lambda n:n.get("content-desc","").casefold().startswith(label.casefold()+". ")))
        self.tap(self.text("Koppeln"))
        form=self.nodes()
        editors=[node for node in form if node.get("class")=="android.widget.EditText"]
        if client_name:
            self.tap(editors[0])
            self.cmd("shell","input","keyevent","KEYCODE_MOVE_END")
            self.cmd("shell","input","keyevent",*(["KEYCODE_DEL"]*80))
            self.cmd("shell","input text "+shlex.quote(client_name.replace(" ","%s")))
            self.cmd("shell","input","keyevent","BACK")
            form=self.nodes()
            editors=[node for node in form if node.get("class")=="android.widget.EditText"]
        self.tap(editors[-1])
        setup=json.dumps(bootstrap,separators=(",",":"))
        for start in range(0,len(setup),32):
            try:
                self.cmd("shell","input text "+shlex.quote(setup[start:start+32]))
            except (subprocess.CalledProcessError,subprocess.TimeoutExpired):
                raise RuntimeError("Could not enter pairing data on the emulator") from None
        self.cmd("shell","input","keyevent","BACK")
        try:
            self.tap(self.wait(lambda n:n.get("resource-id")=="android:id/button1" and n.get("text")=="KOPPELN"))
        finally:
            self.cmd("shell","rm","-f",DUMP)
        self.wait(lambda n:n.get("text")==bootstrap["url"])

    def jobs(self):
        self.tap(self.wait(lambda n: n.get("text","").startswith("Aufträge")))

    def close(self):
        if self.bound:
            self.cmd("reverse","--remove","tcp:18473")
        self.cmd("shell","rm","-f",DUMP)

def mock():
    build=Path(os.environ["BUILD_DIR"])
    cert=Path(sys.argv[1])
    pin=sys.argv[2]
    a,b = Client(sys.argv[3]),Client(sys.argv[4])
    try:
        def setup(secret):
            return {"api_version":"v1","server_name":"fixture","url":"https://localhost:18473",
                    "certificate_sha256":pin,"pairing_secret":secret,"expires_in":300}
        with concurrent.futures.ThreadPoolExecutor(2) as pool:
            first=pool.submit(a.open,build,setup("fixture-one"),reverse=True)
            second=pool.submit(b.open,build,setup("fixture-two"),reverse=True)
            first.result()
            second.result()
        a.tap(a.text("Diagnose"))
        a.text("Läuft")
        uid=a.wait(lambda n: UUID.fullmatch(n.get("text",""))).get("text")
        b.wait(lambda n: n.get("text")=="Diagnose" and n.get("enabled")=="false")
        print("Zweiter Start in der zweiten Android-Instanz gesperrt.",flush=True)
        b.jobs()
        b.tap(b.wait(lambda n:n.get("content-desc","").startswith(LABEL+". ") and
            n.get("content-desc","").endswith("Aufklappen")))
        b.text("Läuft")
        assert b.wait(lambda n:n.get("text")==uid) is not None
        print("Dieselbe laufende Auftrags-ID in beiden Apps.",flush=True)
        context=ssl.create_default_context(cafile=str(cert))
        def put(job_id, token):
            request=urllib.request.Request(f"https://localhost:18473/api/v1/jobs/{job_id}",
                data=b'{"action_id":"diagnose"}', method="PUT",
                headers={"Authorization":"Bearer "+token,"Content-Type":"application/json"})
            try:
                with urllib.request.urlopen(request,context=context,timeout=4) as response:
                    return response.status,json.load(response)
            except urllib.error.HTTPError as error:
                return error.code,json.load(error)
        assert put(uid,"two-test-token")[0]==200
        status,error=put(uuid.uuid4(),"two-test-token")
        assert status==409 and error["error"]=="action_in_progress" and error["active_job_id"]==uid
        print("Server lehnt konkurrierenden Start ab; Wiederholung bleibt idempotent.",flush=True)
        for client in (a,b):
            client.wait(lambda n:n.get("text")=="Erfolgreich",seconds=55)
            client.wait(lambda n:"Exit 0" in n.get("text",""))
            client.wait(lambda n:"Simulierter Diagnoseauftrag" in n.get("text",""))
        print("Beide Apps zeigen Ergebnis, Ausgabe und Exit-Code 0.",flush=True)
    finally:
        a.close()
        b.close()


if __name__=="__main__":
    mock()
