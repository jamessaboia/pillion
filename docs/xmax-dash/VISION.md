# Project Vision — XMAX Dash (Pillion Fork)

## Goal
Build a CarPlay/Android Auto-style navigation and media dashboard for the **Yamaha XMAX 300** TFT display, built on top of the open-source Bluetooth transport layer from **Pillion** (`alexandrevega/pillion`), for **strictly personal use**.

## Target Experience
Instead of relying solely on raw phone screen mirroring, the goal is a dedicated interface tailored to the scooter display, featuring:
- **Selection between Google Maps and Waze** (and/or an embedded map view as the prototype evolves).
- **Zoom In / Zoom Out** and basic map interactions.
- **Control via the handlebar buttons** over Bluetooth.
- **Spotify integration** (current track display plus playback controls such as play/pause and next/previous).
- **Full freedom to iterate**, since the codebase is personal and open to continuous adjustments.

## Current Scope vs. Future Scope
- **Initial focus (MVP):** validate the fork against the baseline build, map handlebar button events on the XMAX 300, and build a clean UI with map/zoom, navigation selector, and media controls.
- **Out of immediate scope:** complex features that require heavy reading while riding or deep refactors before the core loop is proven on the bike.

## Constraints and Assumptions
- **Non-commercial use:** personal project built on an open-source upstream (`alexandrevega/pillion`); no commercial intent.
- **No bike modifications:** all logic runs on the phone over Bluetooth; does not alter the XMAX ECU, wiring, or stock firmware.
- **Display and link limits:** small/low-resolution screen and Bluetooth Classic (NaviLite) frame streaming with limited FPS — requires high contrast, clean layout, and readable typography.
- **Background execution:** Android must not kill the connection, location, or media service when the screen locks or the phone is stored away.