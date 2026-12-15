#!/usr/bin/env bash
set -euo pipefail

# Robolectric 4.16 resolves Android API 34 at test runtime, outside Gradle's
# dependency cache. Pin the Maven Central bytes and warm its local repository
# before launching the tests so transient HTTP failures do not abort suites.
repository="${1:?Usage: prepare-robolectric-sdk.sh MAVEN_LOCAL_REPOSITORY}"
version=14-robolectric-10818077-i7
module="org/robolectric/android-all-instrumented/$version"
directory="$repository/$module"
mkdir -p "$directory"
scratch="$(mktemp -d "$directory/.provision.XXXXXXXX")"
trap 'rm -f -- "$scratch"/sdk.pom "$scratch"/sdk.jar; rmdir -- "$scratch"' EXIT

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

# SHA-512 digests published for this artifact by both Maven Central endpoints.
provision pom fb97a3028bb1eb4c4b3d1ab9c23c8b6b245842139f76194afc16afe002a212c2f93baff400a83cb6f35e525d0753e5b13aeda172fbdf0f628b25d21aa4a065d6
provision jar 7cdc0b1306e7865f1acd25a363073149654caee5b8e278c5ae37ff4724185724eff39f0b0111800b521e640bb28698d9d2e655134a801569a0f07470e7b5f455
