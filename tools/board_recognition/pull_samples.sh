#!/bin/sh
# スマホ (デバッグ版のアプリ) に残った学習用の見本 (写真と直した局面) を data/real/ に取り込む。
# 使い方: sh pull_samples.sh [adb の -s に渡す端末名]
cd "$(dirname "$0")"
mkdir -p data/real
ADB="${ADB:-adb}"
DEV=""
[ -n "$1" ] && DEV="-s $1"
for f in $(MSYS_NO_PATHCONV=1 $ADB $DEV shell run-as com.tksoft.shogigui ls files/training 2>/dev/null | tr -d '\r'); do
    [ -f "data/real/$f" ] && continue
    MSYS_NO_PATHCONV=1 $ADB $DEV exec-out run-as com.tksoft.shogigui cat "files/training/$f" > "data/real/$f"
    echo "$f"
done
