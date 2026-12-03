#!/usr/bin/env bash
# Compiles vexpad.core + its self-test with a plain JDK 21 (no Gradle, no Minecraft) and runs it.
set -euo pipefail
cd "$(dirname "$0")/.."
out="$(mktemp -d)"
javac --release 21 -Xlint:all -d "$out" $(find src/main/java/vexpad/core src/test/java -name '*.java')
java -cp "$out" vexpad.core.PadEngineSelfTest
