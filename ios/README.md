# Travel Connect for the iPhone SE (3rd generation)

Native SwiftUI iOS app, version 1.8, iOS build 1. Target: iOS 17 and later; small-screen layout for the established iPhone SE test device. The Android version remains in `app/`.

## One Wi-Fi box

The left box starts as **Connect Wi-Fi**. Once a physical Wi-Fi path is available it turns green and becomes **Open Alaska sign-in** (or the identified airline) / **Open Wi-Fi sign-in** for hotels. The box itself opens sign-in; there is no tiny sign-in link to hunt for. A separate Airplane Mode box gives Control Center instructions. iOS has no public API to read/toggle airplane mode, so its state is never fabricated.

## Supported iOS behavior

- iOS has no general nearby-network scanning API for ordinary apps. First choose the exact airline SSID or enter the guest-network name/password. Do not describe this as Android-style autodetection of nearby networks.
- Native `NEHotspotConfigurationManager.apply` asks the user for approval and attempts to join. Acceptance is not shown as a successful connection; current-network information and the Wi-Fi path are observed separately.
- `joinOnce = false` retains the platform configuration. Remembered open networks can be requested automatically on returning to the app; iOS owns subsequent autojoin. Passwords are passed to the platform and are not saved in app preferences or logs. Secured networks rely on their retained system configuration for later autojoin rather than reconstructing a passwordless configuration.
- Associated known airlines can open their official page in the user's normal browser, preserving that browser's cookies. Automatic opening is deduplicated; the same box always permits manual reopening.
- Hotel sign-in discovers the network's redirect/intercepted HTML using a Wi-Fi-only URLSession probe. The sign-in WebView retains its own cookies. WebKit navigation uses iOS routing; unlike Android, this implementation cannot bind the WebView process to a particular physical Network. The sign-in sheet closes when the Wi-Fi path is lost. Live hotel/VPN/cellular-fallback behavior needs handset testing.
- No configuration removal, Wi-Fi reset, raw MAC reading/spoofing, or cookie clearing is used. iOS owns Private Wi-Fi Address settings. For sessions requiring address continuity, use the network's **Fixed** Private Wi-Fi Address setting in iOS Settings (iOS 18+), keeping a private per-network address. The app cannot enforce that mode or prevent provider-side session expiry.

## Build and install using the established Mac workflow

The cloud workspace is Linux, so Xcode/device signing runs on the Mac. The Xcode project is checked in; no XcodeGen dependency is required. Bundle ID: `com.ysscorekeeper.travelconnect`. Automatic signing defaults to the existing Apple Development team `F55NXA883B`; no signing certificate or account secret is copied from Scorekeeper or committed here.

1. Pull this branch on the Mac. Connect/unlock the iPhone SE, with its established trust and Developer Mode enabled.
2. Make sure Xcode is signed into the same Apple account used for the SE builds. The new app ID needs **Hotspot Configuration** and **Access WiFi Information** capabilities and a matching provisioning profile. Account/capability support must be confirmed by the actual signing run.
3. From the repository root run:

```sh
bash ios/scripts/install-on-se.sh
```

The script finds the connected SE, builds/signs through Xcode, installs using `devicectl`, and launches the app. Override `APPLE_TEAM_ID` or `IOS_DEVICE_ID` only when necessary. It installs this new app separately from Scorekeeper. Do not substitute the Android signing key: iOS uses Apple provisioning.

Alternatively open `ios/TravelConnect.xcodeproj`, choose the TravelConnect scheme and physical SE destination, review Signing & Capabilities, then Run. No TestFlight publication is performed. A simulator app or unsigned iPhone build is not a phone-installable IPA.

## Checks and boundaries

The GitHub workflow `.github/workflows/ios-se.yml` builds/tests an SE simulator and compiles the physical iPhone SDK without signing. Unit tests cover SSID validation, exact airline aliases, portal URL handling and primary-box labels. UI tests use a DEBUG-only simulated network, so they verify controls and the changing box rather than actual Wi-Fi joining.

Xcode compilation, simulator results, Apple provisioning/device installation, live aircraft/hotel login, and physical MAC continuity are separate checks. Do not call any of them passed without an observed result. See `VALIDATION.md` for current evidence.

## Apple references

- https://developer.apple.com/documentation/technotes/tn3111-ios-wifi-api-overview
- https://developer.apple.com/documentation/networkextension/nehotspotconfigurationmanager
- https://developer.apple.com/documentation/networkextension/nehotspotconfiguration/joinonce
- https://support.apple.com/en-us/102509
