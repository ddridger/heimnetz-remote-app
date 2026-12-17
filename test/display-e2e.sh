#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
: "${ANDROID_SERIAL:?Testemulator auswählen}"
[[ "$ANDROID_SERIAL" == emulator-* ]] || { echo 'Nur auf einem Testemulator ausführen.'; exit 1; }
: "${SERVER_CHECKOUT:?Pfad zum Server-Projekt angeben}"
export BUILD_DIR="${BUILD_DIR:-$PWD/build}"
temp=$(mktemp -d)
pid=
cleanup() {
  if [[ -n "$pid" ]]; then kill "$pid" 2>/dev/null || true; wait "$pid" 2>/dev/null || true; fi
  rm -rf -- "$temp"
}
trap cleanup EXIT
PYTHONPATH="$SERVER_CHECKOUT" python3 -B "$SERVER_CHECKOUT/tests/android_display_fixture.py" >"$temp/fixture.log" &
pid=$!
for _ in {1..20}; do
  if [[ -s "$temp/fixture.log" ]]; then break; fi
  sleep .2
done
pin=$(head -1 "$temp/fixture.log")
[[ "$pin" =~ ^[[:xdigit:]]{64}$ ]]
python3 -B test/display_e2e.py "$ANDROID_SERIAL" "$pin"
for expected in 'B: Weblink' 'A: .png' 'A: .pdf'; do
  grep -Fx "$expected" "$temp/fixture.log"
done
test "$(grep -cE '^[AB]: ' "$temp/fixture.log")" = 3
