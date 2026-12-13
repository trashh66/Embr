#!/usr/bin/env bash
# Build embr, install it on the Fire TV and re-enable its Home button service.
set -euo pipefail
cd "$(dirname "$0")/.."
ADB="${ADB:-adb}"
DEVICE="${1:-${EMBR_DEVICE:-}}"
if [ -z "$DEVICE" ]; then
  DEVICE=$("$ADB" devices | awk 'NR>1 && $2=="device" {print $1; exit}')
  [ -n "$DEVICE" ] || { echo "No Fire TV connected. Run: adb connect <address from embr Settings > System>" >&2; exit 1; }
fi
case "$DEVICE" in *:*) ;; *) DEVICE="$DEVICE:5555" ;; esac
SERVICE="app.embr/app.embr.HomeKeyService"
a() { "$ADB" -s "$DEVICE" "$@"; }

./gradlew :app:assembleRelease --console=plain -q
"$ADB" connect "$DEVICE" >/dev/null
a install -r app/build/outputs/apk/release/app-release.apk
others=$(a shell settings get secure enabled_accessibility_services | tr -d '\r' \
  | tr ':' '\n' | grep -v -e "^$SERVICE\$" -e '^null$' -e '^$' | paste -sd: || true)

for attempt in 1 2 3 4; do
  sleep 2
  a shell settings put secure enabled_accessibility_services "${others:-\"\"}"
  sleep 2
  a shell settings put secure enabled_accessibility_services "${others:+$others:}$SERVICE"
  a shell settings put secure accessibility_enabled 1
  sleep 3
  a shell am start -n com.amazon.tv.settings.v2/.tv.TvSettingsActivity >/dev/null 2>&1 || true
  sleep 3
  a logcat -c
  a shell input keyevent KEYCODE_HOME
  sleep 8 # events can lag several seconds when the stick is busy
  if a logcat -d -s EmbrHome | grep -q "overlay drawn"; then
    echo "Deployed to $DEVICE (Home takeover verified, attempt $attempt)"
    exit 0
  fi
done
echo "Deployed to $DEVICE, but Home takeover didn't verify; toggle the service in Accessibility settings." >&2
exit 1
