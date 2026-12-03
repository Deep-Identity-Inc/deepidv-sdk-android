#!/usr/bin/env bash
# Publishes both SDK modules to the local Maven repository and checks the
# result: every artifact is there, and each POM carries the coordinates,
# dependencies, licence and SCM a host and Maven Central expect.
#
# Usage: tools/verify-publication.sh   (from anywhere; JAVA_HOME and
# ANDROID_HOME must already point at a JDK 17 and an Android SDK)
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
VERSION="1.3.1"
REPO="${HOME}/.m2/repository/com/deepidv"
PROJECT_URL="https://github.com/Deep-Identity-Inc/deepidv-sdk-android"

fail() {
    echo "publication FAILED: $*" >&2
    exit 1
}

# Start from nothing, so a publication that stops being produced fails here
# instead of passing against artifacts left by an earlier run.
rm -rf "${REPO}/deepidv-core/${VERSION}" "${REPO}/deepidv/${VERSION}"

(cd "$ROOT" && ./gradlew --console=plain publishToMavenLocal)

for artifact in deepidv-core deepidv; do
    dir="${REPO}/${artifact}/${VERSION}"
    [ -d "$dir" ] || fail "missing directory ${dir}"
    for suffix in .aar .pom .module -sources.jar -javadoc.jar; do
        file="${dir}/${artifact}-${VERSION}${suffix}"
        [ -s "$file" ] || fail "missing or empty ${file}"
    done
done

CORE_POM="${REPO}/deepidv-core/${VERSION}/deepidv-core-${VERSION}.pom"
UI_POM="${REPO}/deepidv/${VERSION}/deepidv-${VERSION}.pom"

# Prints the <dependency> block whose artifactId is $2 from POM $1, flattened
# to one line, or nothing when the POM does not declare it.
dependency() {
    tr -d '\n' < "$1" \
        | sed 's#</dependency>#</dependency>\n#g' \
        | grep "<artifactId>$2</artifactId>" || true
}

# Asserts POM $1 declares $2:$3 (group:artifact), with version $4 and scope
# $5 when those are non-empty.
expect_dependency() {
    local pom="$1" group="$2" artifact="$3" version="$4" scope="$5" block
    block="$(dependency "$pom" "$artifact")"
    [ -n "$block" ] || fail "$(basename "$pom") does not declare ${group}:${artifact}"
    grep -q "<groupId>${group}</groupId>" <<< "$block" \
        || fail "$(basename "$pom") declares ${artifact} with the wrong group"
    if [ -n "$version" ]; then
        grep -q "<version>${version}</version>" <<< "$block" \
            || fail "$(basename "$pom") declares ${group}:${artifact} without version ${version}"
    fi
    if [ -n "$scope" ]; then
        grep -q "<scope>${scope}</scope>" <<< "$block" \
            || fail "$(basename "$pom") declares ${group}:${artifact} without scope ${scope}"
    fi
}

expect_dependency "$UI_POM" com.deepidv deepidv-core "$VERSION" compile
expect_dependency "$UI_POM" androidx.compose.runtime runtime "" ""
expect_dependency "$UI_POM" androidx.compose.ui ui "" ""
expect_dependency "$UI_POM" androidx.compose.foundation foundation "" ""
expect_dependency "$UI_POM" androidx.camera camera-core "" ""
expect_dependency "$UI_POM" com.google.mlkit face-detection "" ""
expect_dependency "$CORE_POM" org.jetbrains.kotlinx kotlinx-coroutines-core "" compile

# Gradle consumers read the module metadata before the POM.
UI_MODULE="${REPO}/deepidv/${VERSION}/deepidv-${VERSION}.module"
tr -d ' \n' < "$UI_MODULE" \
    | grep -q "\"group\":\"com.deepidv\",\"module\":\"deepidv-core\",\"version\":{\"requires\":\"${VERSION}\"}" \
    || fail "$(basename "$UI_MODULE") does not require com.deepidv:deepidv-core ${VERSION}"

for pom in "$CORE_POM" "$UI_POM"; do
    name="$(basename "$pom")"
    if grep -q "<version>unspecified</version>" "$pom"; then
        fail "${name} contains <version>unspecified</version>"
    fi
    grep -q "<name>deepidv" "$pom" || fail "${name} has no <name>"
    grep -q "<description>." "$pom" || fail "${name} has no <description>"
    grep -q "<licenses>" "$pom" || fail "${name} has no <licenses>"
    grep -q "<name>MIT" "$pom" || fail "${name} does not name the MIT licence"
    grep -q "<scm>" "$pom" || fail "${name} has no <scm>"
    grep -q "<url>${PROJECT_URL}</url>" "$pom" || fail "${name} has no <url>${PROJECT_URL}</url>"
done

# The host compileSdk each AAR demands; the README's Requirements state it.
for artifact in deepidv-core deepidv; do
    aar="${REPO}/${artifact}/${VERSION}/${artifact}-${VERSION}.aar"
    unzip -p "$aar" META-INF/com/android/build/gradle/aar-metadata.properties \
        | grep -qx "minCompileSdk=37" \
        || fail "$(basename "$aar") does not declare minCompileSdk=37"
done

echo "publication OK"
