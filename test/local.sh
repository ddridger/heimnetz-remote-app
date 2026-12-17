#!/usr/bin/env bash
set -eu
cd "$(dirname "$0")/.."
tmp=$(mktemp -d)
trap 'rm -rf -- "$tmp"' EXIT
javac -d "$tmp" src/Network.java test/Local.java
java -ea -cp "$tmp" de.heimnetz.remote.Local
