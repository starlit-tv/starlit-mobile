#!/usr/bin/env bash
# Build the Android library from the exact reviewed Starlit Engine source.
set -euo pipefail

root=$(cd "$(dirname "$0")/.." && pwd -P)
pin="$root/gradle/starlit-android-engine.properties"
revision=$(sed -n 's/^revision=//p' "$pin" | tr -d '\r')
version=$(sed -n 's/^version=//p' "$pin" | tr -d '\r')
[[ "$revision" =~ ^[0-9a-f]{40}$ ]]
[[ "$version" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]]

output="$root/build/starlit-android-engine"
if [[ -f "$output/manifest.properties" ]]; then
    python3 "$root/scripts/verify-starlit-android-engine.py"
    exit 0
fi

# Fail before the expensive native build if the upstream verifier cannot run.
for tool in rg unzip; do
    command -v "$tool" >/dev/null || {
        echo "Missing required Android engine verification tool: $tool" >&2
        exit 2
    }
done

source="$root/build/starlit-engine-source-$revision"
mkdir -p "$source" "$output"
if [[ ! -d "$source/.git" ]]; then
    git -C "$source" init
    git -C "$source" remote add origin https://github.com/starlit-tv/starlit-engine.git
    git -C "$source" fetch --no-tags --depth=1 origin "$revision"
    git -C "$source" checkout --detach FETCH_HEAD
fi
test "$(git -C "$source" rev-parse HEAD)" = "$revision"
git -C "$source" diff --quiet HEAD
test -z "$(git -C "$source" ls-files --others --exclude-standard)"
grep -Fx "version = \"$version\"" "$source/platform/android/engine/build.gradle.kts"

export NUVIO_BUILD_JOBS=${NUVIO_BUILD_JOBS:-3}
export CMAKE_BUILD_PARALLEL_LEVEL=${CMAKE_BUILD_PARALLEL_LEVEL:-3}
unset NUVIO_ANDROID_ABI
(
    cd "$source/platform/android"
    ./gradlew :engine:assembleRelease :engine:testReleaseUnitTest \
        --no-configuration-cache --no-daemon --max-workers=2 --console=plain
)
aar="$source/platform/android/engine/build/outputs/aar/engine-release.aar"
bash "$source/scripts/verify-android-aar.sh" "$aar"
cp "$aar" "$output/starlit-engine.aar"
digest=$(python3 -c 'import hashlib,sys; print(hashlib.file_digest(open(sys.argv[1],"rb"),"sha256").hexdigest())' "$output/starlit-engine.aar")
printf 'revision=%s\nversion=%s\nsha256=%s\n' "$revision" "$version" "$digest" > "$output/manifest.properties"
python3 "$root/scripts/verify-starlit-android-engine.py"
