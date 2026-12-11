#!/usr/bin/env python3
"""Tests for block-emulator.py: runs the hook as Claude Code would (JSON on stdin, exit 2 = blocked)."""
import json
import os
import subprocess
import sys

# The entry point settings.json runs (a wrapper around block-emulator.py).
HOOK = os.path.join(os.path.dirname(os.path.abspath(__file__)), "block-emulator.sh")

BLOCK = [
    "emulator -avd x",
    "nohup emulator -avd x &",
    "timeout 60 emulator -avd x",
    "timeout -s KILL 60 emulator -avd x",
    "VAR=x emulator -avd x",
    "env -u FOO A=1 emulator -avd x",
    '"$ANDROID_HOME/emulator/emulator" -avd x',
    "$ANDROID_HOME/emulator/emulator -list-avds",
    "~/Android/Sdk/emulator/emulator -avd x",
    "./emulator -avd x",
    "bash -c 'emulator -avd x'",
    'bash -lc "cd /tmp && emulator -avd x"',
    "sh -c 'nohup emulator &'",
    'eval "emulator -avd x"',
    "sudo -u me nice -n 10 setsid emulator -avd x",
    "echo hi; emulator -avd x",
    "true && emulator -avd x > /tmp/log 2>&1 &",
    "(emulator -avd x)",
    'echo "$(emulator -list-avds)"',
    "echo `emulator -list-avds`",
    "cd /tmp\nemulator -avd x",
    "if true; then emulator -avd x; fi",
    "2>/dev/null emulator -avd x",
    "echo x | xargs emulator -avd",
    "avdmanager create avd -n x",
    "emulator64-x86 -avd x",
    "qemu-system-x86_64 -m 2048",
    'sdkmanager "system-images;android-35;google_apis;x86_64"',
    "exec emulator -avd x",
]

ALLOW = [
    'git commit -m "Tidy hooks (emulator removed)"',
    "git commit -m 'emulator removed'",
    "git commit -F - <<'EOF'\nTidy hooks\n(emulator removed)\nEOF",
    "git commit -F - <<EOF\nfix; emulator gone\nEOF\ngit push",
    "rg emulator .claude",
    'rg -n "(emulator|avdmanager)" app',
    "ls $ANDROID_HOME/emulator",
    "echo emulator",
    "adb devices",
    "sdkmanager --list",
    "git log --grep emulator",
    "scripts/check.sh",
    "",
]


def run(cmd):
    payload = json.dumps({"tool_input": {"command": cmd}})
    return subprocess.run([HOOK], input=payload, text=True,
                          capture_output=True).returncode


def main():
    fails = [f"should block: {c!r}" for c in BLOCK if run(c) != 2]
    fails += [f"should allow: {c!r}" for c in ALLOW if run(c) != 0]
    for f in fails:
        print("FAIL", f)
    if not fails:
        print(f"block-emulator: {len(BLOCK) + len(ALLOW)} cases pass")
    return 1 if fails else 0


if __name__ == "__main__":
    sys.exit(main())
