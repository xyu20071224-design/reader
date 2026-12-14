#!/usr/bin/env bash
# Run a Gradle command, retrying only transient dependency-resolution/network failures.
# Test failures and compilation errors fail immediately and are never retried here.
# GitHub-hosted runners hit Maven Central HTTP 429 occasionally; this wrapper rides that out.
set -u

attempts="${GRADLE_RETRY_ATTEMPTS:-4}"
delay="${GRADLE_RETRY_DELAY_SECONDS:-30}"
log="${TMPDIR:-/tmp}/gradle-retry-$$.log"
# Only dependency-resolution/network errors qualify; assertions and compile errors do not.
transient_pattern="Could not resolve all (files|dependencies) for configuration|Could not (GET|get) resource .https?://|Could not GET .https?://|Received status code 429|org\\.gradle\\.internal\\.resolve\\.ModuleVersionResolveException|Read timed out|Connect timed out"

attempt=1
while [ "$attempt" -le "$attempts" ]; do
  if bash ./gradlew "$@" >"$log" 2>&1; then
    cat "$log"
    rm -f "$log"
    exit 0
  else
    status=$?
  fi
  cat "$log"
  if ! grep -Eq "$transient_pattern" "$log"; then
    rm -f "$log"
    exit "$status"
  fi
  if [ "$attempt" -ge "$attempts" ]; then
    echo "::error::Gradle dependency resolution still failing after $attempts attempts"
    rm -f "$log"
    exit "$status"
  fi
  echo "::warning::Gradle dependency resolution failed transiently (attempt $attempt/$attempts); retrying in ${delay}s"
  sleep "$delay"
  attempt=$((attempt + 1))
done
