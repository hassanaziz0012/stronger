#!/usr/bin/env bash
# SessionStart hook: bootstrap cloud sessions only (CLAUDE_CODE_REMOTE=true); no-op on the local machine.
[ "$CLAUDE_CODE_REMOTE" = "true" ] || exit 0
exec "$CLAUDE_PROJECT_DIR"/scripts/cloud-setup.sh
