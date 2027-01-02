#!/usr/bin/env bash
# 在模拟器上安装 release APK, 通过深链打开完结番剧并验证真实视频播放.
# 播放证明来自应用日志 (AndroidLoggingConfigurator 保留 release 的 LogcatAppender):
# RememberPlayProgressExtension 默认在连续播放 5s (initialReportDelay = 5.seconds) 后首次保存进度,
# 之后每 1 分钟 (periodicReportInterval = 1.minutes) 保存一次, 由 EpisodePlayHistoryRepository
# 输出 "save or update play progress EpisodeHistory(episodeId=..., positionMillis=..., ..., durationMillis=...)".
# 一直卡顿的视频每次连续播放不到 5s, 不会有记录, 此时换下一部.
# 同一 episodeId 出现两次有效记录 (durationMillis > 0, positionMillis > 0) 且推进 >= 30s 即通过.
set -euo pipefail

APK="${1:?usage: $0 <release-apk-path>}"
ADB="${ADB:-adb}"
PACKAGE="${PACKAGE:-me.him188.ani}"
# 3 部在 public api.bgm.tv 核实过的热门完结番 (ep=1): 400602 葬送的芙莉莲, 328609 孤独摇滚！, 329906 间谍过家家.
SUBJECT_IDS="${SUBJECT_IDS:-400602 328609 329906}"
SHOW_TIMEOUT_SECS="${SHOW_TIMEOUT_SECS:-180}"
POLL_INTERVAL_SECS="${POLL_INTERVAL_SECS:-3}"
MIN_ADVANCE_MS="${MIN_ADVANCE_MS:-30000}"
SUBSCRIPTION_WAIT_SECS="${SUBSCRIPTION_WAIT_SECS:-20}"
OUT_DIR="${OUT_DIR:-android-release-playback-artifacts}"
mkdir -p "$OUT_DIR"

if ! "$ADB" install -r -g "$APK" >"$OUT_DIR/install.log" 2>&1; then
  cat "$OUT_DIR/install.log" >&2
  echo "ERROR: Failed to install APK: $APK" >&2
  exit 1
fi
"$ADB" shell pm grant "$PACKAGE" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 || true

# 冷启一次拉取默认订阅 (css1.json / bt1.json), 再逐番以全新进程尝试.
# 默认缓冲区只有几百 KB, 两次进度记录相隔 1 分钟, 第一条可能已被覆盖.
"$ADB" logcat -G 16M || true
"$ADB" logcat -c || true
"$ADB" shell am start -W -n "$PACKAGE/me.him188.ani.android.activity.MainActivity" >"$OUT_DIR/warmup.log" 2>&1 || true
grep 'Status: ok' "$OUT_DIR/warmup.log" >/dev/null || { cat "$OUT_DIR/warmup.log" >&2; echo "ERROR: The app does not start" >&2; exit 1; }
for ((elapsed = 0; elapsed < SUBSCRIPTION_WAIT_SECS; elapsed += POLL_INTERVAL_SECS)); do
  "$ADB" logcat -d 2>/dev/null | grep 'updateSubscription diff:' >/dev/null && break
  sleep "$POLL_INTERVAL_SECS"
done
"$ADB" logcat -d >"$OUT_DIR/logcat-warmup.txt" 2>&1 || true
"$ADB" shell am force-stop "$PACKAGE" || true

capture_screenshot_warn() {
  if ! "$ADB" exec-out screencap -p >"$1" 2>/dev/null || [ ! -s "$1" ]; then
    echo "::warning::Failed to capture screenshot: $1"
    rm -f "$1"
  fi
}

dump_diagnostics() {
  "$ADB" shell dumpsys media.metrics >"$OUT_DIR/dumpsys-media-metrics-${1}.txt" 2>&1 || true
  "$ADB" shell dumpsys audio >"$OUT_DIR/dumpsys-audio-${1}.txt" 2>&1 || true
}

analyze_log() {
  python3 - "$1" "$2" "$3" "$4" "$5" <<'PY'
import re, sys
mode, sid, path, min_adv, crashed = sys.argv[1], sys.argv[2], sys.argv[3], int(sys.argv[4]), sys.argv[5]
text = open(path, errors="replace").read() if path else ""
by_ep, samples = {}, []
for m in re.finditer(r"save or update play progress EpisodeHistory\(([^)]+)\)", text):
    b = m.group(1)
    ep, pos, dur = re.search(r"episodeId=(\d+)", b), re.search(r"positionMillis=(\d+)", b), re.search(r"durationMillis=(\d+)", b)
    if ep and pos and dur and int(dur.group(1)) > 0:
        e, p, d = int(ep.group(1)), int(pos.group(1)), int(dur.group(1))
        samples.append((e, p, d))
        if p > 0:
            by_ep.setdefault(e, []).append((p, d))
if mode == "progress":
    best = max(((max(p for p, _ in v) - min(p for p, _ in v), e, min(p for p, _ in v), max(p for p, _ in v), v[-1][1]) for e, v in by_ep.items()), default=None)
    if best and best[0] >= min_adv:
        print(f"PASS episodeId={best[1]} pos={best[2]}->{best[3]}ms advance={best[0]}ms duration={best[4]}ms")
    elif best:
        print(f"PLAYING episodeId={best[1]} pos={best[2]}->{best[3]}ms advance={best[0]}ms")
    else:
        print("WAITING")
else:
    link = bool(re.search(r"Switching to new episodeSession|SwitchEpisode\([0-9]+\): Complete", text))
    queried = "MediaFetchSessionImpl pagedSources creating" in text
    returned = {m.group(1) for m in re.finditer(r"(\S+) fetched [1-9][0-9]* episodes for '", text)} | {m.group(1) for m in re.finditer(r"Search '([^']+)' reached [1-9][0-9]* results", text)}
    failed = len(re.findall(r"Failed to fetch media from ", text))
    sel, loaded = "Auto select:" in text, "Set media data to player at " in text
    stopped = "crashed" if crashed == "1" else "progress_stalled" if samples else "video_loaded_no_progress" if loaded else "resource_selected_not_loaded" if sel else "sources_queried_none_selected" if queried else "link_opened_no_query" if link else "link_not_opened"
    print(f"subject={sid} stopped_at={stopped} link_opened={link} sources_queried={queried} sources_with_results_logged={len(returned)} fetch_failures={failed} resource_selected={sel} video_loaded={loaded} progress_samples={samples}")
PY
}

summaries=()
for sid in $SUBJECT_IDS; do
  echo "=== Trying subject $sid (ep=1, fresh process, timeout=${SHOW_TIMEOUT_SECS}s) ==="
  "$ADB" shell am force-stop "$PACKAGE" || true
  "$ADB" logcat -c || true
  log_file="$OUT_DIR/logcat-subject-${sid}.txt"
  "$ADB" shell am start -W -a android.intent.action.VIEW -d "ani://subjects/${sid}?ep=1" "$PACKAGE" >"$OUT_DIR/launch-${sid}.log" 2>&1 || true

  crashed=0; screenshotted=0
  for ((elapsed = 0; elapsed <= SHOW_TIMEOUT_SECS; elapsed += POLL_INTERVAL_SECS)); do
    "$ADB" logcat -d >"$log_file" 2>&1 || true
    if grep -qE "!!!ANI FATAL EXCEPTION!!!|Process: ${PACKAGE}[, ]" "$log_file"; then crashed=1; break; fi
    if [ "$elapsed" -gt 0 ] && [ -z "$("$ADB" shell pidof "$PACKAGE" 2>/dev/null | tr -d '\r\n')" ]; then crashed=1; break; fi
    status=$(analyze_log progress "$sid" "$log_file" "$MIN_ADVANCE_MS" 0)
    case "$status" in
      PASS*)
        [ "$screenshotted" -eq 0 ] && capture_screenshot_warn "$OUT_DIR/playing-subject-${sid}.png"
        dump_diagnostics "$sid"
        echo "OK subject=$sid $status"
        exit 0 ;;
      PLAYING*)
        if [ "$screenshotted" -eq 0 ]; then capture_screenshot_warn "$OUT_DIR/playing-subject-${sid}.png"; screenshotted=1; fi ;;
    esac
    sleep "$POLL_INTERVAL_SECS"
  done

  [ "$screenshotted" -eq 0 ] && capture_screenshot_warn "$OUT_DIR/failed-subject-${sid}.png"
  dump_diagnostics "$sid"
  summary=$(analyze_log summary "$sid" "$log_file" "$MIN_ADVANCE_MS" "$crashed")
  echo "FAIL $summary"
  summaries+=("$summary")
done

echo "ERROR: None of the subjects played on the release APK:" >&2
printf '  %s\n' "${summaries[@]}" >&2
exit 1
