#!/bin/bash
# One Gradle call at a time on this laptop, across all checkouts. Usage: ./gw.sh <tasks>
# Log: $LOG (default D:/ganjeh-build/logs/<checkout>.log). Prints only errors and the result.
cd "$(dirname "$0")"; mkdir -p /d/ganjeh-build/logs
name=$(basename "$PWD"); LOG=${LOG:-/d/ganjeh-build/logs/${name//[^A-Za-z0-9]/-}.log}
L=/d/ganjeh-build/gradle.lock; n=0
until mkdir "$L" 2>/dev/null; do
  p=$(cat "$L/pid" 2>/dev/null || echo 0); [ "$p" != 0 ] && ! kill -0 "$p" 2>/dev/null && { rm -f "$L/pid"; rmdir "$L" 2>/dev/null; continue; }
  sleep 1; n=$((n+1)); [ $n -ge 1500 ] && { echo "LOCK TIMEOUT"; exit 9; }
done
echo $$ > "$L/pid"; trap 'rm -f "$L/pid"; rmdir "$L" 2>/dev/null' EXIT
s=$(date +%s); timeout ${T:-900} ./gradlew "$@" --console=plain > "$LOG" 2>&1; r=$?
grep -E "^e: |^w: .*(deprecat|unused)|FAILED|What went wrong|error:|^> [A-Z]|ERROR|Caused by" "$LOG" | grep -v "^w: " | head -${LINES_MAX:-60}
echo "exit $r in $(( $(date +%s)-s ))s, waited ${n}s, log $LOG"; exit $r
