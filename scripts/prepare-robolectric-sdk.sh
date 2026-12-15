#!/usr/bin/env bash
set -euo pipefail

# Robolectric 4.16 resolves test SDKs at runtime, outside Gradle's
# dependency cache. Pin the Maven Central bytes and warm its local repository
# before launching the tests so transient HTTP failures do not abort suites.
repository="${1:?Usage: prepare-robolectric-sdk.sh MAVEN_LOCAL_REPOSITORY}"

verify() {
    printf '%s  %s\n' "$1" "$2" | sha512sum --check --status
}

provision() {
    local extension="$1" checksum="$2" name destination temporary host
    name="android-all-instrumented-$version.$extension"
    destination="$directory/$name"
    temporary="$scratch/sdk.$extension"
    if [[ -f "$destination" ]] && verify "$checksum" "$destination"; then
        echo "Verified cached Robolectric $name"
        return
    fi

    # Try a mirror only for transport failures. After a rate-limited retry,
    # curl can exit without writing a file. Never verify an earlier attempt.
    for host in repo.maven.apache.org repo1.maven.org maven-central.storage-download.googleapis.com; do
        rm -f -- "$temporary"
        if curl --fail --location --silent --show-error \
            --retry 3 --retry-all-errors --retry-delay 5 --retry-max-time 120 \
            --connect-timeout 20 --max-time 240 \
            "https://$host/maven2/$module/$name" -o "$temporary" && [[ -s "$temporary" ]]; then
            if ! verify "$checksum" "$temporary"; then
                echo "Robolectric $name SHA-512 mismatch." >&2
                return 1
            fi
            mv -f -- "$temporary" "$destination"
            echo "Verified Robolectric $name"
            return
        fi
    done
    echo "Unable to fetch Robolectric $name from Maven Central." >&2
    return 1
}

# Isolate scratch paths and cleanup for each version, including failed attempts.
prepare_sdk() (
    local version="$1" pom="$2" jar="$3"
    local module="org/robolectric/android-all-instrumented/$version"
    local directory="$repository/$module"
    local scratch
    mkdir -p "$directory"
    scratch="$(mktemp -d "$directory/.provision.XXXXXXXX")"
    trap 'rm -f -- "$scratch"/sdk.pom "$scratch"/sdk.jar; rmdir -- "$scratch"' EXIT
    provision pom "$pom"
    provision jar "$jar"
)

# API levels exercised by androidHostTest. Each entry pins the Maven Central
# version, POM SHA-512 and instrumented JAR SHA-512, in that order.
# API 24
prepare_sdk 7.0.0_r1-robolectric-r1-i7 \
    1e5b3481d1b361b2a8cdc5420c4e523f6ee68adb3266856bb444142448877264ae3ccfe614e37e4c4ff2e34adf36ead6b9a31e94883573d3e97a42dd0a926784 \
    0776aacfdcc10a0f11485b22016c04162697506b4c5b30678ca224cafc2550c1f4c0ab36a57f1ed899b1df02d5d8ee7d9130608dcf52173becd879a5689ad9a9
# API 26
prepare_sdk 8.0.0_r4-robolectric-r1-i7 \
    2fa6981bde8bb64a7b280e8efa2ef59ff0f4fab3c670593a3b508e29ad55ef0c46b136aa19d2f5f75e76edf2726e8befe2871d075fc3210cbd1cfc6e2804f094 \
    c55e2053f3ae35d617ce02b0ecd311c1f72fcd671eaff873fb203e106b2dc444b870677b71be546a062045fc0a473926bb1668bd43f9051176826aab3f732aab
# API 28
prepare_sdk 9-robolectric-4913185-2-i7 \
    0c0048dd6cb9dc1fc81038ae9ef77383c842941e17ca5e961d0f9d3f0dda91c2ce31ca8ca11634e613927dbcc75259e39ed5e39ad5406a0ed4316576e0dc7a77 \
    24687b9ea919eb20f5e27e47274f2aa711e98eb332d4769d34044a3b4952a71393831d0a3f61ba726dc8fe220673a76138c11a0716f304999e5b029146fe88eb
# API 34
prepare_sdk 14-robolectric-10818077-i7 \
    fb97a3028bb1eb4c4b3d1ab9c23c8b6b245842139f76194afc16afe002a212c2f93baff400a83cb6f35e525d0753e5b13aeda172fbdf0f628b25d21aa4a065d6 \
    7cdc0b1306e7865f1acd25a363073149654caee5b8e278c5ae37ff4724185724eff39f0b0111800b521e640bb28698d9d2e655134a801569a0f07470e7b5f455
# API 36
prepare_sdk 16-robolectric-13921718-i7 \
    1638998c677480fb21c074cc66ce286123f581b6c6a9c7b82fdc13f2b1f3ae806bcadb790c8fb73c2606e63bcef71ef9e26c75e874bf94a02caf028a098333d6 \
    0576318b89abb0a1c9a760a61bb68ccd2d509b33164b8265d6b1fb587a4b7629e1e805b6c7f8fbefab94fc03c8db8100b1d4856a32728803c242d2677aa7ec76
