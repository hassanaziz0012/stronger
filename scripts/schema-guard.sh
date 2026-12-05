#!/usr/bin/env bash
# Fails if a Room schema file that already exists in HEAD was modified.
# That means an entity changed without bumping the database version.
set -euo pipefail
cd "$(dirname "$0")/.."
changed=$(git diff --name-only --diff-filter=MDR HEAD -- app/schemas || true)
if [ -n "$changed" ]; then
  echo "schema-guard: existing Room schema file(s) modified:" >&2
  echo "$changed" | sed 's/^/  /' >&2
  echo "An entity changed without bumping the Room version. Bump the version in AppDatabase, add an AutoMigration, and keep the old schema JSON unchanged." >&2
  exit 1
fi
