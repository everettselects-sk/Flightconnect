#!/bin/bash
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/.." && pwd)
TEAM=${APPLE_TEAM_ID:-F55NXA883B}
DEVICE=${IOS_DEVICE_ID:-}
BUILD=${TRAVELCONNECT_BUILD_DIR:-"$HOME/Library/Developer/Xcode/DerivedData/TravelConnect-SE"}
if [[ -z "$DEVICE" ]]; then
  destinations=$(mktemp)
  trap 'rm -f "$destinations"' EXIT
  xcodebuild -project "$ROOT/TravelConnect.xcodeproj" -scheme TravelConnect -showdestinations > "$destinations" 2>&1
  DEVICE=$(python3 - "$destinations" <<'PY'
import re,sys
lines=open(sys.argv[1]).read().splitlines()
choices=[]
for line in lines:
 if 'platform:iOS,' not in line or 'placeholder' in line: continue
 match=re.search(r'id:([^,}]+).*name:([^}]+)',line)
 if match and 'SE' in match.group(2): choices.append(match.group(1).strip())
if len(set(choices))!=1: sys.exit('Connect and unlock your iPhone SE, trust this Mac, and enable Developer Mode. If several SE devices are connected, set IOS_DEVICE_ID explicitly.')
print(choices[0])
PY
)
fi
xcodebuild build -project "$ROOT/TravelConnect.xcodeproj" -scheme TravelConnect -configuration Debug -destination "platform=iOS,id=$DEVICE" -derivedDataPath "$BUILD" -allowProvisioningUpdates -allowProvisioningDeviceRegistration DEVELOPMENT_TEAM="$TEAM"
xcrun devicectl device install app --device "$DEVICE" "$BUILD/Build/Products/Debug-iphoneos/TravelConnect.app"
xcrun devicectl device process launch --device "$DEVICE" com.ysscorekeeper.travelconnect
