#!/usr/bin/env bash
set -euo pipefail
# No key generation, password arguments, or fallback to debug signing.
: "${ANDROID_HOME:?Set ANDROID_HOME}"
: "${TRAVELCONNECT_KEYSTORE:?Set the path to the existing permanent PKCS12 key}"
: "${TRAVELCONNECT_STORE_PASSWORD:?Set the keystore password privately in the environment}"
unsigned_apk=${1:?Usage: sign-release.sh unsigned.apk signed.apk}
signed_apk=${2:?Usage: sign-release.sh unsigned.apk signed.apk}
expected=8c2ea74d49d4847dbd761b4a125e736534ceb354f9864e4af193e53176dadaa4
build_tools="$ANDROID_HOME/build-tools/35.0.0"
cert=$(keytool -exportcert -keystore "$TRAVELCONNECT_KEYSTORE" -storetype PKCS12 \
  -storepass:env TRAVELCONNECT_STORE_PASSWORD -alias flightconnect-release | sha256sum | cut -d ' ' -f1)
[[ "$cert" == "$expected" ]] || { echo 'Wrong signing certificate; refusing to sign.' >&2; exit 1; }
[[ "$unsigned_apk" != "$signed_apk" ]] || exit 1
badging=$("$build_tools/aapt" dump badging "$unsigned_apk")
grep -q "^package: name='com.flightconnect.app' versionCode='15'" <<< "$badging" || {
  echo 'Unexpected app identity or version; refusing to sign.' >&2; exit 1;
}
aligned=$(mktemp --suffix=.apk)
trap 'rm -f "$aligned"' EXIT
"$build_tools/zipalign" -f -p 4 "$unsigned_apk" "$aligned"
"$build_tools/apksigner" sign --ks "$TRAVELCONNECT_KEYSTORE" --ks-type PKCS12 \
  --ks-key-alias flightconnect-release --ks-pass env:TRAVELCONNECT_STORE_PASSWORD \
  --out "$signed_apk" "$aligned"
"$build_tools/apksigner" verify --print-certs "$signed_apk"
"$build_tools/aapt" dump badging "$signed_apk" | sed -n '1p'
