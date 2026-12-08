#!/bin/bash
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/.." && pwd)
TEAM=${APPLE_TEAM_ID:-F55NXA883B}
DEVICE=${IOS_DEVICE_ID:-}
BUILD=${TRAVELCONNECT_BUILD_DIR:-"$HOME/Library/Developer/Xcode/DerivedData/TravelConnect-SE"}
if [[ -z "$DEVICE" ]]; then
  discovery=$(mktemp -d)
  trap 'rm -rf "$discovery"' EXIT
  # CoreDevice reports the hardware model even when the owner renamed the phone.
  xcrun devicectl list devices --json-output "$discovery/devices.json" > "$discovery/discovery.log" 2>&1 || true
  DEVICE=$(python3 - "$discovery/devices.json" <<'PYDEVICE'
import json,pathlib,sys
p=pathlib.Path(sys.argv[1])
try: devices=json.loads(p.read_text()).get('result',{}).get('devices',[])
except (OSError,ValueError): devices=[]
choices=[]
for device in devices:
 hardware=device.get('hardwareProperties',{})
 if hardware.get('productType')=='iPhone14,6' or 'iPhone SE' in hardware.get('marketingName',''):
  identifier=hardware.get('udid') or device.get('identifier')
  if identifier: choices.append(str(identifier))
if len(set(choices))==1: print(choices[0])
PYDEVICE
)
  if [[ -z "$DEVICE" ]]; then
    xcodebuild -project "$ROOT/TravelConnect.xcodeproj" -scheme TravelConnect -showdestinations > "$discovery/destinations.txt" 2>&1
    DEVICE=$(python3 - "$discovery/destinations.txt" <<'PYDEST'
import re,sys
choices=[]
for line in open(sys.argv[1]):
 if 'platform:iOS,' not in line or 'placeholder' in line: continue
 match=re.search(r'id:([^,}]+).*name:([^}]+)',line)
 if match and 'SE' in match.group(2): choices.append(match.group(1).strip())
if len(set(choices))!=1:
 sys.exit('The Mac did not identify one iPhone SE. Keep it unlocked, open Xcode → Window → Devices and Simulators, and wait until it is ready. If several SE devices are listed, set IOS_DEVICE_ID explicitly.')
print(choices[0])
PYDEST
)
  fi
fi

xcodebuild build -project "$ROOT/TravelConnect.xcodeproj" -scheme TravelConnect -configuration Debug -destination "platform=iOS,id=$DEVICE" -destination-timeout 120 -derivedDataPath "$BUILD" -allowProvisioningUpdates -allowProvisioningDeviceRegistration DEVELOPMENT_TEAM="$TEAM"
xcrun devicectl device install app --device "$DEVICE" "$BUILD/Build/Products/Debug-iphoneos/TravelConnect.app"
xcrun devicectl device process launch --device "$DEVICE" com.ysscorekeeper.travelconnect
