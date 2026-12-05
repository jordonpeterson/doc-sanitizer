#!/bin/sh
# Builds build/libs/docsan.jar from a clean checkout. No repositories are declared, so after the wrapper's
# first download of Gradle itself this works offline. Tests are not run here: ./gradlew test.
set -eu
here=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd -P)
cd "$here"
exec ./gradlew --no-daemon -q jar
