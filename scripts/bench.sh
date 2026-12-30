#!/usr/bin/env sh
set -eu

command -v gradle >/dev/null 2>&1 || {
  echo "gradle is required (CI uses Gradle 8.9)" >&2
  exit 1
}
command -v mksquashfs >/dev/null 2>&1 || {
  echo "mksquashfs is required (install squashfs-tools)" >&2
  exit 1
}
command -v unsquashfs >/dev/null 2>&1 || {
  echo "unsquashfs is required (install squashfs-tools)" >&2
  exit 1
}

gradle :app:testDebugUnitTest --tests com.opendeck.app.SquashFsPerformanceBenchmarkTest --no-daemon
