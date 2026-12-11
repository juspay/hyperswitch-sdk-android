#!/bin/bash
set -Eeo pipefail

cd "$(dirname "$0")"
ROOT_DIR="$PWD"
MAVEN_DIR="$ROOT_DIR/maven"
GROUP_PATH="io/hyperswitch"
GROUP_DIR="$MAVEN_DIR/$GROUP_PATH"
SETTINGS_FILE="$ROOT_DIR/settings.gradle"
MAVEN_CENTRAL_BASE_URL="https://repo1.maven.org/maven2"
SONATYPE_UPLOAD_URL="https://central.sonatype.com/api/v1/publisher/upload?publishingType=USER_MANAGED"
BUNDLE_NAME="hyperswitch-sdk-bundle.zip"
GRADLE_PLUGIN="hyperswitch-gradle-plugin"
GRADLE_PLUGIN_MARKERS=(
    "plugin/io.hyperswitch.plugin.gradle.plugin"
    "settings/plugin/io.hyperswitch.settings.plugin.gradle.plugin"
)
SIZE_WARNING_PERCENT=20

INTERACTIVE=true
if [ -n "$SELECTED_LIBRARIES" ]; then
    INTERACTIVE=false
fi
SKIP_UPLOAD="${SKIP_UPLOAD:-false}"
WORK_DIR=""

log() {
    echo
    echo "==> $*"
}

fail() {
    echo "ERROR: $*" >&2
    exit 1
}

cleanup() {
    if [ -f "$SETTINGS_FILE.bak" ]; then
        mv -f "$SETTINGS_FILE.bak" "$SETTINGS_FILE"
    fi
    if [ -n "$WORK_DIR" ] && [ -d "$WORK_DIR" ]; then
        rm -rf "$WORK_DIR"
    fi
}
trap cleanup EXIT

check_prerequisites() {
    local tool
    for tool in gpg zip curl awk sort; do
        command -v "$tool" >/dev/null 2>&1 || fail "'$tool' is not installed."
    done
    if [ "$SKIP_UPLOAD" != true ] && [ -z "$SONATYPE_TOKEN" ]; then
        fail "SONATYPE_TOKEN is not set. Set SKIP_UPLOAD=true to build and sign without uploading."
    fi
    if [ "$INTERACTIVE" = false ] && [ -z "$GPG_PASSPHRASE" ]; then
        fail "GPG_PASSPHRASE is not set."
    fi
    if [ "$INTERACTIVE" = true ] && [ ! -t 0 ]; then
        fail "No terminal to choose libraries from. Set SELECTED_LIBRARIES (comma-separated, or 'all')."
    fi
}

exclude_demo_apps() {
    cp "$SETTINGS_FILE" "$SETTINGS_FILE.bak"
    sed -i.tmp "/include ':demo-app'/d; /include ':demo-app-lite'/d" "$SETTINGS_FILE"
    rm -f "$SETTINGS_FILE.tmp"
}

build_artifacts() {
    log "Cleaning $MAVEN_DIR"
    rm -rf "$MAVEN_DIR"

    log "Building and publishing $GRADLE_PLUGIN"
    (cd "$GRADLE_PLUGIN" && ./gradlew build publish)

    log "Building and publishing the Hyperswitch Android libraries"
    ./gradlew clean
    ./gradlew assembleRelease
    ./gradlew publish

    [ -d "$GROUP_DIR" ] || fail "Nothing was published to $GROUP_DIR."
}

version_dirs_of() {
    local dir="$1" version_dir
    for version_dir in "$dir"/*/; do
        [ -d "$version_dir" ] && basename "$version_dir"
    done
    return 0
}

is_releasable() {
    local library="$1" version
    for version in $(version_dirs_of "$GROUP_DIR/$library"); do
        if ls "$GROUP_DIR/$library/$version"/*.aar >/dev/null 2>&1; then
            return 0
        fi
        if [ "$library" = "$GRADLE_PLUGIN" ] && ls "$GROUP_DIR/$library/$version"/*.jar >/dev/null 2>&1; then
            return 0
        fi
    done
    return 1
}

discover_libraries() {
    AVAILABLE_LIBRARIES=()
    local dir library
    for dir in "$GROUP_DIR"/*/; do
        library="$(basename "$dir")"
        if is_releasable "$library"; then
            AVAILABLE_LIBRARIES+=("$library")
        fi
    done
    [ ${#AVAILABLE_LIBRARIES[@]} -gt 0 ] || fail "No releasable libraries found in $GROUP_DIR."
}

is_available() {
    local wanted="$1" library
    for library in "${AVAILABLE_LIBRARIES[@]}"; do
        [ "$library" = "$wanted" ] && return 0
    done
    return 1
}

choose_libraries() {
    SELECTED=()
    local requested=() library index selection

    if [ "$INTERACTIVE" = false ]; then
        if [ "$SELECTED_LIBRARIES" = "all" ]; then
            SELECTED=("${AVAILABLE_LIBRARIES[@]}")
            return
        fi
        IFS=',' read -ra requested <<< "$SELECTED_LIBRARIES"
    else
        echo
        echo "Available libraries:"
        index=1
        for library in "${AVAILABLE_LIBRARIES[@]}"; do
            echo "  $index) $library"
            index=$((index + 1))
        done
        read -r -p "Numbers to release (space-separated), or 'all': " selection
        if [ "$selection" = "all" ]; then
            SELECTED=("${AVAILABLE_LIBRARIES[@]}")
            return
        fi
        for index in $selection; do
            if [[ "$index" =~ ^[0-9]+$ ]] && [ "$index" -ge 1 ] && [ "$index" -le ${#AVAILABLE_LIBRARIES[@]} ]; then
                requested+=("${AVAILABLE_LIBRARIES[$((index - 1))]}")
            else
                fail "Invalid selection: $index"
            fi
        done
    fi

    for library in "${requested[@]}"; do
        library="$(echo "$library" | tr -d '[:space:]')"
        [ -n "$library" ] || continue
        is_available "$library" || fail "'$library' was not built. Available: ${AVAILABLE_LIBRARIES[*]}"
        SELECTED+=("$library")
    done
    [ ${#SELECTED[@]} -gt 0 ] || fail "No libraries selected."
}

library_paths() {
    local library="$1" marker
    echo "$GROUP_PATH/$library"
    if [ "$library" = "$GRADLE_PLUGIN" ]; then
        for marker in "${GRADLE_PLUGIN_MARKERS[@]}"; do
            [ -d "$GROUP_DIR/$marker" ] || fail "Plugin marker $GROUP_PATH/$marker was not published."
            echo "$GROUP_PATH/$marker"
        done
    fi
}

format_size() {
    awk -v bytes="$1" 'BEGIN {
        if (bytes < 1024) printf "%d B", bytes
        else if (bytes < 1048576) printf "%.2f KB", bytes / 1024
        else printf "%.2f MB", bytes / 1048576
    }'
}

latest_central_version() {
    local library="$1" new_version="$2" metadata latest
    metadata="$(curl -fsSL --retry 3 --retry-delay 5 "$MAVEN_CENTRAL_BASE_URL/$GROUP_PATH/$library/maven-metadata.xml" 2>/dev/null || true)"
    [ -n "$metadata" ] || return 0
    latest="$(echo "$metadata" | sed -n 's#.*<release>\(.*\)</release>.*#\1#p' | head -n 1)"
    if [ -z "$latest" ] || [ "$latest" = "$new_version" ]; then
        latest="$(echo "$metadata" | sed -n 's#.*<version>\(.*\)</version>.*#\1#p' | grep -vx "$new_version" | sort -V | tail -n 1 || true)"
    fi
    echo "$latest"
}

size_report() {
    local library="$1" version new_aar new_size old_version old_aar old_size
    version="$(version_dirs_of "$GROUP_DIR/$library" | sort -V | tail -n 1)"
    new_aar="$GROUP_DIR/$library/$version/$library-$version.aar"
    [ -f "$new_aar" ] || return 0

    new_size=$(wc -c < "$new_aar" | tr -d ' ')
    echo "  $library $version: $(format_size "$new_size")"

    old_version="$(latest_central_version "$library" "$version")"
    if [ -z "$old_version" ]; then
        echo "  No earlier version on Maven Central to compare with."
        return 0
    fi

    old_aar="$WORK_DIR/previous-$library-$old_version.aar"
    if ! curl -fsSL --retry 3 --retry-delay 5 -o "$old_aar" "$MAVEN_CENTRAL_BASE_URL/$GROUP_PATH/$library/$old_version/$library-$old_version.aar"; then
        echo "  Could not download $library $old_version from Maven Central to compare."
        return 0
    fi
    old_size=$(wc -c < "$old_aar" | tr -d ' ')
    rm -f "$old_aar"

    awk -v old="$old_size" -v new="$new_size" -v previous="$old_version" -v limit="$SIZE_WARNING_PERCENT" 'BEGIN {
        change = (new - old) / old * 100
        printf "  Previous %s: %.2f KB, change: %+.2f KB (%+.1f%%)\n", previous, old / 1024, (new - old) / 1024, change
        if (change >= limit) printf "  WARNING: the AAR grew by %.1f%%\n", change
    }'
}

sign_file() {
    local file="$1"
    if [ "$INTERACTIVE" = true ]; then
        gpg --yes --armor --output "$file.asc" --detach-sign "$file"
    else
        gpg --batch --yes --pinentry-mode loopback --passphrase "$GPG_PASSPHRASE" --armor --output "$file.asc" --detach-sign "$file"
    fi
    [ -s "$file.asc" ] || fail "Signing $file produced no signature."
}

sign_library() {
    local library="$1" path file
    for path in $(library_paths "$library"); do
        while IFS= read -r file; do
            sign_file "$file"
        done < <(find "$MAVEN_DIR/$path" -type f \( -name '*.aar' -o -name '*.pom' -o -name '*.jar' -o -name '*.module' \))
    done
}

create_bundle() {
    local library path
    mkdir -p "$WORK_DIR/bundle"
    for library in "${SELECTED[@]}"; do
        for path in $(library_paths "$library"); do
            mkdir -p "$WORK_DIR/bundle/$(dirname "$path")"
            cp -R "$MAVEN_DIR/$path" "$WORK_DIR/bundle/$path"
        done
    done
    (cd "$WORK_DIR/bundle" && zip -qr "$WORK_DIR/$BUNDLE_NAME" io)
}

upload_bundle() {
    local response
    if ! response="$(curl --fail-with-body -sS --request POST \
        --header "Authorization: Bearer $SONATYPE_TOKEN" \
        --form "bundle=@$WORK_DIR/$BUNDLE_NAME" \
        "$SONATYPE_UPLOAD_URL")"; then
        fail "Upload to Sonatype Central failed: $response"
    fi
    echo "Deployment ID: $response"
    echo "Publish it from https://central.sonatype.com/publishing/deployments once validation passes."
    if [ -n "$GITHUB_STEP_SUMMARY" ]; then
        {
            echo "### Sonatype Central deployment"
            echo
            echo "- Libraries: ${SELECTED[*]}"
            echo "- Deployment ID: \`$response\`"
            echo "- Publish it from https://central.sonatype.com/publishing/deployments once validation passes."
        } >> "$GITHUB_STEP_SUMMARY"
    fi
}

main() {
    check_prerequisites
    exclude_demo_apps
    build_artifacts

    discover_libraries
    choose_libraries
    log "Releasing: ${SELECTED[*]}"

    WORK_DIR="$(mktemp -d)"
    export GPG_TTY
    GPG_TTY="$(tty 2>/dev/null || true)"
    gpg-connect-agent reloadagent /bye >/dev/null 2>&1 || true

    local library
    for library in "${SELECTED[@]}"; do
        log "$library"
        size_report "$library"
        sign_library "$library"
    done

    create_bundle
    if [ "$SKIP_UPLOAD" = true ]; then
        cp "$WORK_DIR/$BUNDLE_NAME" "$ROOT_DIR/$BUNDLE_NAME"
        log "SKIP_UPLOAD=true: bundle saved to $ROOT_DIR/$BUNDLE_NAME, nothing uploaded."
        return
    fi

    log "Uploading $BUNDLE_NAME to Sonatype Central"
    upload_bundle
    log "Done."
}

main "$@"
