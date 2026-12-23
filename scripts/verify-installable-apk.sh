#!/usr/bin/env bash
# Verify only public metadata; this script never needs or accesses a private key.
set -euo pipefail
apk=${1:?APK path required}
expected_code=${2:?Version code required}
expected_cert=$(printf '%s' "${3:?Pinned public certificate SHA-256 required}" | tr -d '[:space:]:' | tr '[:upper:]' '[:lower:]')
android_tools="${ANDROID_HOME:?Android SDK required}/build-tools/36.0.0"
if [[ ! "$expected_code" =~ ^[1-9][0-9]*$ || ! "$expected_cert" =~ ^[a-f0-9]{64}$ ]]; then
  echo 'Invalid pinned certificate fingerprint or version code.' >&2
  exit 1
fi
certificate_report=$("$android_tools/apksigner" verify --print-certs "$apk")
actual_cert=$(printf '%s\n' "$certificate_report" | awk '/^Signer #[0-9]+ certificate SHA-256 digest:/ {print $NF}')
if [[ "$actual_cert" != "$expected_cert" ]]; then
  echo 'APK signing certificate differs from the pinned certificate. Refusing artifact.' >&2
  exit 1
fi
badging=$("$android_tools/aapt" dump badging "$apk")
package_line=$(printf '%s\n' "$badging" | sed -n '/^package: /p')
actual_package=$(printf '%s\n' "$package_line" | sed -n "s/^package: name='\([^']*\)'.*/\1/p")
actual_code=$(printf '%s\n' "$package_line" | sed -n "s/.*versionCode='\([^']*\)'.*/\1/p")
if [[ "$actual_package" != fr.deckandroid.app || "$actual_code" != "$expected_code" ]]; then
  echo 'Unexpected Android package or version code. Refusing artifact.' >&2
  exit 1
fi
printf 'Verified installable APK: package=%s versionCode=%s certificateSHA256=%s\n' "$actual_package" "$actual_code" "$actual_cert"
