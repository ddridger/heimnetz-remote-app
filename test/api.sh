#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
: "${ANDROID_SERIAL:?Choose a test device with ANDROID_SERIAL}"
dir=${BUILD_DIR:-build}
tmp=$(mktemp -d)
pid=
bound=0
test_installed=0
cleanup() {
  if [[ "$bound" == 1 ]]; then adb reverse --remove tcp:18473; fi
  if [[ "$test_installed" == 1 ]]; then adb uninstall de.heimnetz.remote.test; fi
  if [[ -n "$pid" ]]; then kill "$pid" 2>/dev/null || true; wait "$pid" 2>/dev/null || true; fi
  rm -rf -- "$tmp"
}
trap cleanup EXIT
openssl req -x509 -newkey rsa:2048 -nodes -days 1 -subj /CN=localhost -addext subjectAltName=DNS:localhost \
  -keyout "$tmp/key.pem" -out "$tmp/cert.pem" 2>/dev/null
pin=$(openssl x509 -in "$tmp/cert.pem" -outform DER | sha256sum | cut -d' ' -f1)
python3 -B test/fixture.py 18473 "$tmp/cert.pem" "$tmp/key.pem" >"$tmp/server.log" &
pid=$!
for i in {1..20}; do
  if grep -q '^ready$' "$tmp/server.log"; then break; fi
  sleep .2
done
grep -q '^ready$' "$tmp/server.log"
adb reverse --no-rebind tcp:18473 tcp:18473
bound=1
adb install --no-incremental -r "$dir/app-debug.apk"
adb install --no-incremental "$dir/test-debug.apk"
test_installed=1
adb shell am instrument -w -e pin "$pin" de.heimnetz.remote.test/de.heimnetz.remote.Check | tee "$tmp/result"
grep -q 'INSTRUMENTATION_CODE: -1' "$tmp/result"
test "$(grep -c '^one execution' "$tmp/server.log")" = 1
grep '^one execution' "$tmp/server.log"
