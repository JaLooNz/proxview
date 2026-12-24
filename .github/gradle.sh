#!/usr/bin/env bash
# Runs Gradle and shows what went wrong at the commit, not only in the log
set -o pipefail
./gradlew --console=plain --stacktrace "$@" 2>&1 | tee gradle.log
status=$?
if [ $status -ne 0 ]; then
    text=$(grep -E "^e: |error:|^> |What went wrong|Could not|AssertionError|Exception:|FAILED" gradle.log | sort -u | head -40 | cut -c1-300 | sed 's/%/%25/g' | awk '{printf "%s%%0A", $0}')
    echo "::error title=Gradle $*::$text"
fi
exit $status
