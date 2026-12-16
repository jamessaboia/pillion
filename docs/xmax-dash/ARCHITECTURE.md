# Architecture — XMAX Dash

## Upstream Baseline
This project builds upon `alexandrevega/pillion` (Kotlin Multiplatform / Android), leveraging the NaviLite dash communication layer (`navilite`), frame streaming pipeline, and the Android application module (`androidApp`).

## Architectural Guideline
Decouple the **frame/UI source** from the **Bluetooth transport layer**, allowing the dashboard to evolve without breaking communication with the bike or depending exclusively on full-screen phone mirroring.

## Planned Components
1. **Bluetooth Transport Layer (`navilite` / stream):**
   - Maintains the connection to the XMAX dash/CCU and consumes frames ready to be sent.
   - Receives raw bytes/events sent back by the bike from handlebar inputs.
2. **Frame Source and Dashboard (Jetpack Compose):**
   - Renders a custom UI tailored for the scooter display (high contrast, minimal visual clutter, focused on map, zoom, Maps/Waze selector, and media).
   - Supports switching between the custom dashboard/map rendering and Google Maps or Waze flows.
3. **Background Service (`ForegroundService`):**
   - Keeps the Bluetooth link, navigation/media state, and frame generation alive when the phone screen is locked or out of focus.
   - Applies performance and stability controls (such as frame rate pacing and compression) to prevent freezes and overheating.
4. **Handlebar Input Controller:**
   - Maps Bluetooth events received from the bike to app actions (zoom in/out, focus/menu navigation, play/pause, next/previous).
5. **Media Integration (Spotify):**
   - Reads active Spotify session metadata and dispatches playback commands.

## Open Decisions
- Final strategy for rendering the map in Maps vs. Waze mode with controllable zoom (e.g., isolated `VirtualDisplay`, embedded map SDK in custom UI, or a hybrid approach).
- Exact focus/state machine for switching between map zoom control and media control via handlebar buttons.