#!/usr/bin/env bash
# Generate the offline APK v3 key-rotation lineage (old release key -> Google-registered
# developer key) and sign Expressive Launcher APKs with v1 + v2 + rotated v3 lineage.
#
# Usage:
#   scripts/sign-expressive-v3-rotated.sh --ensure-lineage
#   scripts/sign-expressive-v3-rotated.sh <input.apk> [--out <output.apk>]
set -euo pipefail
umask 077

OLD_STORE_PASS=""
OLD_KEY_PASS=""
NEW_STORE_PASS=""
NEW_KEY_PASS=""
TMP_OUT=""
cleanup() {
    unset OLD_STORE_PASS OLD_KEY_PASS NEW_STORE_PASS NEW_KEY_PASS
    if [[ -n "$TMP_OUT" ]]; then
        rm -f "$TMP_OUT" "${TMP_OUT}.idsig"
    fi
}
trap cleanup EXIT INT TERM

SIGNING_DIR="${EXPRESSIVE_SIGNING_DIR:-$HOME/Expressive Launcher Signing}"
OLD_PROPS="${EXPRESSIVE_OLD_CREDENTIALS_PROPERTIES:-$SIGNING_DIR/release-credentials.properties}"
NEW_PROPS="${EXPRESSIVE_NEW_CREDENTIALS_PROPERTIES:-$SIGNING_DIR/developer-credentials.properties}"
LINEAGE="${EXPRESSIVE_V3_LINEAGE_FILE:-$SIGNING_DIR/expressive-v3.lineage}"

find_apksigner() {
    if command -v apksigner >/dev/null 2>&1; then
        command -v apksigner
        return 0
    fi
    local sdk_roots=()
    [[ -n "${ANDROID_HOME:-}" ]] && sdk_roots+=("$ANDROID_HOME")
    [[ -n "${ANDROID_SDK_ROOT:-}" ]] && sdk_roots+=("$ANDROID_SDK_ROOT")
    sdk_roots+=("$HOME/Library/Android/sdk" "$HOME/Android/Sdk")
    local root latest=""
    for root in "${sdk_roots[@]}"; do
        if [[ -d "$root/build-tools" ]]; then
            latest="$(find "$root/build-tools" -maxdepth 2 -type f -name apksigner -perm -u+x 2>/dev/null | sort -V | tail -n 1 || true)"
            if [[ -n "$latest" ]]; then
                printf '%s\n' "$latest"
                return 0
            fi
        fi
    done
    return 1
}

read_prop() {
    local file="$1"
    local target_key="$2"
    local raw_line key val
    while IFS= read -r raw_line || [[ -n "$raw_line" ]]; do
        raw_line="${raw_line%$'\r'}"
        [[ -z "$raw_line" || "$raw_line" == \#* || "$raw_line" == \!* || "$raw_line" != *=* ]] && continue
        key="${raw_line%%=*}"
        val="${raw_line#*=}"
        key="${key#"${key%%[![:space:]]*}"}"
        key="${key%"${key##*[![:space:]]}"}"
        if [[ "$key" == "$target_key" ]]; then
            val="${val#"${val%%[![:space:]]*}"}"
            printf '%s' "$val"
            return 0
        fi
    done < "$file"
    return 1
}

APKSIGNER="${EXPRESSIVE_APKSIGNER:-}"
if [[ -z "$APKSIGNER" ]]; then
    APKSIGNER="$(find_apksigner || true)"
fi
if [[ -z "$APKSIGNER" || ! -x "$APKSIGNER" ]]; then
    echo "ERROR: apksigner executable not found (set ANDROID_HOME or EXPRESSIVE_APKSIGNER)" >&2
    exit 1
fi

for f in "$OLD_PROPS" "$NEW_PROPS"; do
    if [[ ! -f "$f" ]]; then
        echo "ERROR: missing credentials file: $f" >&2
        exit 1
    fi
done

resolve_keystore() {
    local raw="$1"
    local props="$2"
    if [[ -f "$raw" ]]; then
        printf '%s' "$raw"
        return 0
    fi
    local base
    base="$(basename "$raw")"
    if [[ -f "$SIGNING_DIR/$base" ]]; then
        printf '%s' "$SIGNING_DIR/$base"
        return 0
    fi
    if [[ -f "$(dirname "$props")/$base" ]]; then
        printf '%s' "$(dirname "$props")/$base"
        return 0
    fi
    echo "ERROR: missing keystore file: $raw (also checked $SIGNING_DIR/$base)" >&2
    return 1
}

OLD_KS="$(resolve_keystore "$(read_prop "$OLD_PROPS" storeFile)" "$OLD_PROPS")"
OLD_ALIAS="$(read_prop "$OLD_PROPS" keyAlias)"
OLD_STORE_PASS="$(read_prop "$OLD_PROPS" storePassword)"
OLD_KEY_PASS="$(read_prop "$OLD_PROPS" keyPassword)"

NEW_KS="$(resolve_keystore "$(read_prop "$NEW_PROPS" storeFile)" "$NEW_PROPS")"
NEW_ALIAS="$(read_prop "$NEW_PROPS" keyAlias)"
NEW_STORE_PASS="$(read_prop "$NEW_PROPS" storePassword)"
NEW_KEY_PASS="$(read_prop "$NEW_PROPS" keyPassword)"

export OLD_STORE_PASS OLD_KEY_PASS NEW_STORE_PASS NEW_KEY_PASS

ensure_lineage() {
    mkdir -p "$(dirname "$LINEAGE")"
    if [[ ! -s "$LINEAGE" ]]; then
        "$APKSIGNER" rotate \
            --out "$LINEAGE" \
            --old-signer \
                --ks "$OLD_KS" \
                --ks-key-alias "$OLD_ALIAS" \
                --ks-pass env:OLD_STORE_PASS \
                --key-pass env:OLD_KEY_PASS \
            --new-signer \
                --ks "$NEW_KS" \
                --ks-key-alias "$NEW_ALIAS" \
                --ks-pass env:NEW_STORE_PASS \
                --key-pass env:NEW_KEY_PASS
        chmod 600 "$LINEAGE"
        echo "Created v3 rotation lineage: $LINEAGE"
    fi
}

if [[ $# -eq 0 ]]; then
    echo "Usage: $0 --ensure-lineage | <input.apk> [--out <output.apk>]" >&2
    exit 2
fi

if [[ "$1" == "--ensure-lineage" ]]; then
    ensure_lineage
    "$APKSIGNER" lineage --print-certs -v --in "$LINEAGE"
    exit 0
fi

INPUT_APK="$1"
shift
OUTPUT_APK="$INPUT_APK"
if [[ $# -ge 2 && "$1" == "--out" ]]; then
    OUTPUT_APK="$2"
    shift 2
fi
if [[ $# -ne 0 ]]; then
    echo "ERROR: unexpected arguments: $*" >&2
    exit 2
fi
if [[ ! -f "$INPUT_APK" ]]; then
    echo "ERROR: input APK not found: $INPUT_APK" >&2
    exit 1
fi

ensure_lineage
mkdir -p "$(dirname "$OUTPUT_APK")"

if [[ "$OUTPUT_APK" == "$INPUT_APK" ]]; then
    TMP_OUT="$(mktemp "$(dirname "$OUTPUT_APK")/.v3-rotated.apk.XXXXXX")"
    TARGET_APK="$TMP_OUT"
else
    TARGET_APK="$OUTPUT_APK"
fi

"$APKSIGNER" sign \
    --v1-signing-enabled true \
    --v2-signing-enabled true \
    --v3-signing-enabled true \
    --v4-signing-enabled false \
    --lineage "$LINEAGE" \
    --ks "$OLD_KS" \
    --ks-key-alias "$OLD_ALIAS" \
    --ks-pass env:OLD_STORE_PASS \
    --key-pass env:OLD_KEY_PASS \
    --next-signer \
    --ks "$NEW_KS" \
    --ks-key-alias "$NEW_ALIAS" \
    --ks-pass env:NEW_STORE_PASS \
    --key-pass env:NEW_KEY_PASS \
    --in "$INPUT_APK" \
    --out "$TARGET_APK"

if [[ "$OUTPUT_APK" == "$INPUT_APK" ]]; then
    mv -f "$TMP_OUT" "$OUTPUT_APK"
    rm -f "${TMP_OUT}.idsig"
    TMP_OUT=""
fi

# Verify against the APK's declared manifest minSdkVersion (covers both minSdk 31 helpers and minSdk 37 Quickstep APKs).
"$APKSIGNER" verify --verbose --print-certs "$OUTPUT_APK"
