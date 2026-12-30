#!/usr/bin/env bash
# Runs the app unit + integration tests (./gradlew :app:test).
#
# The E2E tests build real ISO fixtures and need `mksquashfs` and `xorriso`
# on PATH (packages: squashfs-tools, xorriso). Missing tools are detected
# and reported; pass --skip-integration to run only the pure unit tests.
set -euo pipefail
cd "$(dirname "$0")/.."

SKIP_INTEGRATION=0
[[ "${1:-}" == "--skip-integration" ]] && SKIP_INTEGRATION=1

MISSING=0
if (( ! SKIP_INTEGRATION )); then
  for tool in mksquashfs xorriso; do
    if ! command -v "$tool" >/dev/null 2>&1; then
      echo "WARNING: $tool not found on PATH; ISO integration tests will fail." >&2
      MISSING=1
    fi
  done
  (( MISSING )) && echo "Install squashfs-tools + xorriso, or run: scripts/test_app.sh --skip-integration" >&2
fi

if ! ./gradlew --no-daemon :app:testDebugUnitTest; then
  echo "ERROR: unit tests failed." >&2
  exit 1
fi
echo "Test run complete."
