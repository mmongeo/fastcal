#!/usr/bin/env bash
# Tests, builds and publishes a new version: ./release.sh 1.1 "What changed"
# Runs on the machine holding the signing key (~/.android/debug.keystore); updates must use the same key.
set -euo pipefail
cd "$(dirname "$0")"
version=${1:?usage: ./release.sh VERSION NOTES}
notes=${2:?usage: ./release.sh VERSION NOTES}
[[ $version =~ ^[0-9]+(\.[0-9]+)+$ ]] || { echo "Version must look like 1.1" >&2; exit 1; }
[[ -f ~/.android/debug.keystore ]] || { echo "Signing key not found" >&2; exit 1; }
[[ $(git branch --show-current) == main ]] || { echo "Switch to main first" >&2; exit 1; }
[[ -z $(git status --porcelain) ]] || { echo "Commit your changes first" >&2; exit 1; }
if git rev-parse -q --verify "refs/tags/v$version" >/dev/null; then echo "v$version already exists" >&2; exit 1; fi
[[ -f ~/android-toolchain/env.sh ]] && . ~/android-toolchain/env.sh
export PATH=$HOME/.local/bin:$PATH

gradle=app/build.gradle.kts
code=$(( $(sed -n 's/.*versionCode = \([0-9]*\).*/\1/p' $gradle) + 1 ))
trap 'git checkout -q -- '"$gradle" ERR
sed -i "s/versionCode = .*/versionCode = $code/; s/versionName = .*/versionName = \"$version\"/" $gradle
./gradlew testDebugUnitTest assembleRelease
cp app/build/outputs/apk/release/app-release.apk FastCal.apk
git commit -qm "Release $version" $gradle
trap - ERR
git tag "v$version"
git push -q --atomic origin main "v$version"
gh release create "v$version" FastCal.apk --title "FastCal $version" --notes "$notes"
