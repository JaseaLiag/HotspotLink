#!/usr/bin/env bash
# Usage: bash tests/check-fix1.sh Fix1.apk HotspotLink.apk /path/to/sdk/build-tools/36.0.0
set -euo pipefail
fix=$1
app=$2
tools=$3
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
echo "b0f29c25b98409a2683763fa6e4f15ca93e9a86b5551057d2d91a56a199f8f07  $fix" | sha256sum -c -
"$tools/apksigner" verify --min-sdk-version 34 "$fix"
"$tools/apksigner" verify --min-sdk-version 34 "$app"
"$tools/aapt" dump badging "$fix" >"$tmp/fix-meta"
"$tools/aapt" dump xmltree "$app" AndroidManifest.xml >"$tmp/manifest"
grep -Fq "package: name='com.airsim.phonecontrol.vowlan143test' versionCode='160' versionName='0.9.12-vowlanfix.1'" "$tmp/fix-meta"
grep -Fq 'com.airsim.phonecontrol.vowlan143test' "$tmp/manifest"
grep -Fq 'com.airsim.phonecontrol.standalone' "$tmp/manifest"
unzip -p "$fix" classes.dex | strings >"$tmp/fix-signals"
unzip -p "$app" classes.dex | strings >"$tmp/hotspot-signals"
for key in 'AirSIMBridge' 'vowlan_control_forwarded method=' 'vowlan_service_destroyed'; do
    grep -Fq "$key" "$tmp/fix-signals"
    grep -Fq "$key" "$tmp/hotspot-signals"
done
grep -Fq 'com.airsim.phonecontrol.vowlan143test' "$tmp/hotspot-signals"
grep -Fq 'com.airsim.phonecontrol.standalone' "$tmp/hotspot-signals"
echo "Static comparison passed for Fix1 build 160 and HotspotLink. This does not exercise an Android device."
