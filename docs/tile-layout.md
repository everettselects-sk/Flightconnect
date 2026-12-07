> Historical version notes. See [README](../README.md) for current 1.8 build 23 behavior and validation.

# TravelConnect 1.7: two controls

The home screen has a single pair of square tiles in two columns:

- Connect Wi-Fi: uses the existing automatic flight/hotel detection and persistent-profile connection flow. The same action resumes a disconnected connection. There are no separate flight, hotel, reconnect or scan tiles.
- Airplane Mode: shows the actual On/Off state and opens Android settings. It does not silently toggle the radio, and remains optional for Wi-Fi connections.

Tiles are transparent with a colored outline while inactive. The Wi-Fi tile fills mint green only after the physical Wi-Fi monitor reports association. A found network or accepted connection request cannot fill it. The tile and status card distinguish sign-in required, internet checking, and validated internet. Airplane Mode fills green when the phone reports it is on.

Connection help is a small text link below the tiles. Existing diagnostic actions, scan, internet verification and log sharing are available there. The screen scrolls, and tile height grows with large text rather than cutting off labels. The persistent randomized MAC request, retained profiles, browser session selection, exact-network join checks and timeout fallback from 1.6 remain unchanged.

Acceptance: check narrow/foldable screens and large font sizes; join a flight and hotel network; verify outline while discovered/connecting, green while joined, sign-in text before internet validation, and outline after disconnection. Toggle Airplane Mode in settings and return. Reconnect and app-restart checks remain in reconnect-protection.md. Device and live-network checks remain pending until performed.
