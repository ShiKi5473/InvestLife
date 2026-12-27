#!/usr/bin/env bash
# 依修改過的檔案決定 CI 要做哪些檢查，輸出 GITHUB_OUTPUT 格式的 key=value。
# 本機也能執行：bash .github/scripts/ci-scope.sh
# 測試一律執行（由 testAffected 挑選），這裡只決定 Lint、Release 建置與建置外掛的測試
set -euo pipefail

all=false build=false lint=false release=false

if [ "${GITHUB_REF:-}" = "refs/heads/main" ] || [ "${GITHUB_EVENT_NAME:-}" = "workflow_dispatch" ]; then
  all=true
elif ! base=$(git merge-base origin/main HEAD); then
  echo "找不到與 main 的共同起點，全部執行" >&2
  all=true
else
  while IFS= read -r file; do
    case "$file" in
      *.md) ;;
      build-logic/* | gradle/* | gradle.properties | gradlew* | *.gradle.kts | .github/*) build=true lint=true release=true ;;
      # 縮減程式碼的規則與進入點只有 Release 建置會用到
      app/proguard-rules.pro | app/src/main/AndroidManifest.xml | app/src/release/*) lint=true release=true ;;
      app/src/test/* | app/src/androidTest/* | app/schemas/* | domain/*) ;;
      *) lint=true ;;
    esac
  done < <(git diff --name-only --no-renames "$base" HEAD)
fi

if [ "$all" = true ]; then
  build=true lint=true release=true
fi
printf '%s\n' "all=$all" "build=$build" "lint=$lint" "release=$release"
