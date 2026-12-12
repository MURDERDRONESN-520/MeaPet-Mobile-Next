#!/usr/bin/env bash
# Copyright 2026 FlexiAtom
#
# SPDX-License-Identifier: Apache-2.0
#
# Licensed under the Apache License, Version 2.0 (the "License");
# you may not use this file except in compliance with the License.
# You may obtain a copy of the License at
#
#     http://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing, software
# distributed under the License is distributed on an "AS IS" BASIS,
# WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
# See the License for the specific language governing permissions and
# limitations under the License.

# 回归检查：release 包装器必须在 dist/ 产出大写扩展名的 .APK 文件。
# Linux/macOS 对偶版，与 tools/test-build-release-extension.ps1 同逻辑。
#
# 差异说明：ps1 版在 Windows 上用 Git Bash 同时测 sh 与 ps1 两套包装器；
# 本 sh 版只测 sh 包装器——ps1 需要 PowerShell（本机无 pwsh，无法执行）。
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
FIXTURE="$(mktemp -d -t meapet-release-test-XXXXXX)"
trap 'rm -rf "$FIXTURE"' EXIT

mkdir -p "$FIXTURE/tools" "$FIXTURE/app/build/outputs/apk/release"
cp "$ROOT/tools/build-release.sh" "$FIXTURE/tools/build-release.sh"
printf 'versionName = "1.7.2"\n' > "$FIXTURE/app/build.gradle.kts"
printf 'storeFile=release.keystore\nstorePassword=test\nkeyAlias=test\nkeyPassword=test\n' > "$FIXTURE/keystore.properties"
printf 'dummy\n' > "$FIXTURE/release.keystore"
printf 'signed fixture\n' > "$FIXTURE/app/build/outputs/apk/release/app-release.apk"
printf '#!/usr/bin/env bash\nexit 0\n' > "$FIXTURE/gradlew"
chmod +x "$FIXTURE/gradlew"

ABIS=v8a bash "$FIXTURE/tools/build-release.sh"

DIST="$FIXTURE/dist"
EXPECTED="$DIST/MeaPet-v1.7.2-v8a.APK"
ACTUAL=()
while IFS= read -r f; do ACTUAL+=("$(basename "$f")"); done < <(find "$DIST" -maxdepth 1 -type f)

[[ ${#ACTUAL[@]} -eq 1 && "${ACTUAL[0]}" == 'MeaPet-v1.7.2-v8a.APK' ]] || \
    { echo "✖ sh wrapper 产出了意外文件名：${ACTUAL[*]:-（空）}" >&2; exit 1; }
[[ -f "$EXPECTED" ]] || { echo "✖ 缺少产物：$EXPECTED" >&2; exit 1; }
[[ "$(cat "$EXPECTED")" == 'signed fixture' ]] || { echo "✖ sh wrapper 未复制已签名 APK" >&2; exit 1; }

echo "PASS: sh wrapper publishes ${ACTUAL[0]}"
