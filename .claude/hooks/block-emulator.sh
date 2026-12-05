#!/usr/bin/env bash
# PreToolUse hook: block starting an Android emulator (the machine can't handle one).
cmd=$(python3 -c 'import json,sys; print(json.load(sys.stdin).get("tool_input",{}).get("command",""))' 2>/dev/null) || exit 0
# A command position: start of string or after ; & | ( ` newline, optionally after sudo/env/path prefix.
pos='(^|[;&|(`]|\$\()[[:space:]]*(sudo[[:space:]]+)?([^[:space:];&|]*/)?'
if printf '%s' "$cmd" | rg -q "${pos}(emulator|avdmanager)([[:space:]]|\$)" ||
   printf '%s' "$cmd" | rg -q "${pos}sdkmanager[[:space:]].*system-images"; then
  echo "Blocked: never start an Android emulator or install system images on this machine (not enough RAM). Use the Pixel 9 over adb (device-tester agent)." >&2
  exit 2
fi
exit 0
