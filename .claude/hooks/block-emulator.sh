#!/usr/bin/env bash
# PreToolUse hook: block starting an Android emulator (the machine can't handle one).
# The logic lives in block-emulator.py (tests: test_block_emulator.py, run by scripts/check.sh).
exec python3 "$(dirname "$0")/block-emulator.py"
