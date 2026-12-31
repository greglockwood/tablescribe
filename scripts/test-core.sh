#!/usr/bin/env bash
# Runs the tests that need no device, models or native libraries.
set -euo pipefail
cd "$(dirname "$0")/.."
./gradlew testDebugUnitTest -x checkNative "$@"
echo "All core checks passed."
