#!/bin/sh
set -eu
test -s src/fork/helpers/translate/engine/TranslationQueue.kt
test -s queue-test/Checks.kt
test -s .github/workflows/translate-verify.yml
