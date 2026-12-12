#!/usr/bin/env bash
# Only the disposable emulator created by reader-acceptance.yml is supported.
set -euo pipefail
[[ "${GITHUB_ACTIONS:-}" == true && "${ANDROID_AVD_HOME:-}" == "$RUNNER_TEMP/lr-avds" ]]
package=com.linguareader.app.verify
device() { adb -s emulator-5554 "$@"; }
boot() {
  for attempt in {1..180}; do
    kill -0 "$emupid" || return 1
    if [[ "$(device shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ]]; then
      device shell input keyevent 82
      device shell settings put global window_animation_scale 0
      device shell settings put global transition_animation_scale 0
      device shell settings put global animator_duration_scale 0
      return
    fi
    sleep 2
  done
  echo "Emulator did not finish booting" >&2
  return 1
}
check_case() {
  local target="$1"
  shift
  device shell am instrument -w -r -e class "com.linguareader.app.$target" "$@" \
    "$package.test/androidx.test.runner.AndroidJUnitRunner" | tr -d '\r' | tee "$RUNNER_TEMP/test-result.txt"
  local count=1
  if [[ "$target" = reader.ReaderExplanationSelectionDeviceTest ]]; then count=3; fi
  grep -Eq "^OK \\($count tests?\\)" "$RUNNER_TEMP/test-result.txt"
  grep -qx 'INSTRUMENTATION_STATUS_CODE: 0' "$RUNNER_TEMP/test-result.txt"
  if grep -Eq '^INSTRUMENTATION_STATUS_CODE: -' "$RUNNER_TEMP/test-result.txt"; then
    echo "Skipped or failed device test" >&2
    return 1
  fi
}
dictionary=ReaderAlternateDictionaryAcceptanceTest
tts=TtsSelectedChaptersDeviceTest

case "$1" in
  boot) boot ;;
  reboot)
    device shell svc data disable
    device shell svc wifi disable
    previous_boot=$(device shell settings get global boot_count)
    device reboot
    sleep 5
    boot
    test "$(device shell settings get global boot_count)" != "$previous_boot"
    ;;
  sync)
    # Isolated loopback server, two throwaway accounts, no production credentials.
    syncdir=$(mktemp -d "$RUNNER_TEMP/sync-XXXXXX")
    export LR_SYNC_HOST=127.0.0.1 LR_SYNC_PORT=18799
    export LR_SYNC_DB="$syncdir/sync.db" LR_SYNC_BLOB_DIR="$syncdir/blobs"
    export LR_PHASE2_SYNC_BASE="http://127.0.0.1:$LR_SYNC_PORT"
    LR_PHASE2_SYNC_PASS=$(python3 -c 'import secrets; print(secrets.token_hex(24))')
    echo "::add-mask::$LR_PHASE2_SYNC_PASS"
    export LR_PHASE2_SYNC_PASS
    for user in phase2-reader phase2-second; do
      python3 sync-server/server.py create-user "$user" --password "$LR_PHASE2_SYNC_PASS"
    done
    python3 sync-server/server.py serve > "$syncdir/server.log" 2>&1 &
    syncpid=$!
    trap 'kill "$syncpid" 2>/dev/null || true' EXIT
    curl -fsS --retry 5 --retry-connrefused "$LR_PHASE2_SYNC_BASE/api/v1/health"
    (
      cd src
      bash ./gradlew :desktopApp:test --tests '*DesktopEpubImportTest.desktopResumesUploadAndSeedsAndroidRestore' --stacktrace
      python3 scripts/summarize_test_results.py desktopApp/build/test-results/test
    )
    proof=$(grep -hoE 'DESKTOP_BLOB_PROOF [A-Za-z0-9_-]+ [0-9]+ [a-fA-F0-9]{64}' src/desktopApp/build/test-results/test/TEST-*DesktopEpubImportTest.xml)
    read -r marker book size sha <<< "$proof"
    echo "Desktop upload verified: $book $size $sha"
    device reverse tcp:18799 tcp:18799
    check_case "sync.AndroidSyncE2ETest#androidRestoresDesktopEpub" -e desktopBlobBase "$LR_PHASE2_SYNC_BASE" -e user phase2-reader -e pass "$LR_PHASE2_SYNC_PASS" -e bookId "$book" -e size "$size" -e sha256 "$sha"
    export LR_SYNC_BASE="$LR_PHASE2_SYNC_BASE" LR_SYNC_USER=phase2-second LR_SYNC_PASS="$LR_PHASE2_SYNC_PASS"
    host_step() (
      cd src
      LR_SYNC_STEP="$1" bash ./gradlew :shared:test --tests '*HostSideSyncStepTest.linuxClientStep' --rerun --stacktrace
      python3 scripts/summarize_test_results.py shared/build/test-results/test
      grep -q 'skipped="0"' shared/build/test-results/test/TEST-*HostSideSyncStepTest.xml
    )
    host_step seed
    check_case "sync.AndroidSyncE2ETest#androidExchangesDataWithLinuxClient" -e base "$LR_SYNC_BASE" -e user "$LR_SYNC_USER" -e pass "$LR_SYNC_PASS"
    host_step verify
    device reverse --remove tcp:18799
    ;;
  dictionary)
    check_case "$dictionary#realArchiveReaderComparisonAndOfflineRestart" -e dictionaryPhase install
    ;;
  cache)
    check_case "$tts#selectedChaptersRealUiCacheAndRetry" -e ttsSelectedPhase cache
    ;;
  full)
    check_case "$tts#offlineNinthChapterPlaysFullyWithoutSynthesis" -e ttsSelectedPhase full
    ;;
  playback)
    check_case "$tts#offlineRestartDirectoryPlaybackPauseSkipCompletionAndDelete" -e ttsSelectedPhase offline
    device shell run-as "$package" cat files/tts-selected-acceptance-v2/evidence.txt > "$RUNNER_TEMP/tts.txt"
    for marker in 'CACHE_READY' 'FULL_CHAPTER9 completed' 'OFFLINE_REBOOT' 'DELETE chapter5'; do
      grep -F "$marker" "$RUNNER_TEMP/tts.txt"
    done
    ;;
  restart)
    check_case "$dictionary#realArchiveReaderComparisonAndOfflineRestart" -e dictionaryPhase restart
    ;;
  settings)
    check_case "$dictionary#resourceCenterDefaultsButtons" -e dictionaryPhase settings -e dictionaryOfflineProbe true
    ;;
  selection) check_case reader.ReaderExplanationSelectionDeviceTest ;;
  material) check_case reader.ReaderExplanationMaterialDeviceTest ;;
  *) exit 2 ;;
esac
