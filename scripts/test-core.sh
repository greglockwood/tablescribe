#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
TMP=$(mktemp -d)
trap 'rm -rf "$TMP"' EXIT
SRC=app/src/main/java/au/com/tablescribe/app
if command -v javac >/dev/null;then COMPILER=(javac);else COMPILER=(java -m jdk.compiler/com.sun.tools.javac.Main);fi
"${COMPILER[@]}" -source 17 -target 17 -d "$TMP" "$SRC/SpeakerMatcher.java" "$SRC/PcmResampler.java" "$SRC/Names.java" "$SRC/Vocabulary.java" tests/CoreTests.java
java -cp "$TMP" au.com.tablescribe.app.CoreTests
