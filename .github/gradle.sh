#!/usr/bin/env bash
# Runs Gradle and shows what went wrong at the commit, not only in the log
set -o pipefail
./gradlew --console=plain --stacktrace "$@" 2>&1 | tee gradle.log
status=$?
if [ $status -ne 0 ]; then
    text=$({
        grep -E "^e: |error:|What went wrong|Could not|^> [^T]" gradle.log | grep -v "^> Configure" | sort -u
        # the tests that failed, with the first lines of the reason
        grep -hE -B1 -A6 "<failure" $(find . -path "*/test-results/*.xml") 2>/dev/null | sed 's/&lt;/</g; s/&gt;/>/g; s/&#10;/ /g; s/&quot;/"/g'
    } | head -50 | cut -c1-400 | sed 's/%/%25/g' | awk '{printf "%s%%0A", $0}')
    echo "::error title=Gradle $*::$text"
fi
exit $status
