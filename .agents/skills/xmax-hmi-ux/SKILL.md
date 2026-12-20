---
name: xmax-hmi-ux
description: >-
  Motorcycle HMI and UI/UX design rules for the Yamaha XMAX 300 480x234 TFT.
  Use when designing, redesigning, or reviewing XMAX Dash screens, layouts,
  handlebar controls, or visual feedback.
---

# XMAX 300 Motorcycle HMI & UI/UX

Applies to every screen rendered for the Yamaha XMAX 300 right-hand TFT (`480x234`, `MODEL_IXWW22`). Consult `docs/xmax-dash/XMAX_NOTES.md` when checking field measurements.

## 1. Dual-Screen Cockpit Split (Zero Redundancy)
- The XMAX 300 **left LCD** permanently displays Speedometer, Clock, ODO/Trip, and Fuel.
- Reserve 100% of the right TFT for **phone-exclusive information** the bike cannot show: navigation/launcher, Spotify Now Playing, phone battery %, Bluetooth link status, and active route/action state.
- Consume `svc=65` (vehicle speed) silently in background logic (e.g., future speed-based auto-zoom or motion safety) rather than rendering a duplicate speedometer.

## 2. Canvas Geometry & Safe Zones (`480x234`)
- Design on a `480x234` virtual coordinate space and scale proportionally to negotiated `width x height`.
- Keep `x = 0..50 px` (left **`50 px`**) as an Obsidian dark gutter (`#090C10`) so the Yamaha cluster's native left-edge **▲ / ▼** overlay icons never obscure UI elements or card borders without introducing JPEG `#000000` border halos on the transmissive TFT (verified physically on XMAX 300; `30 px` allowed arrows to overlap left card borders).
- Keep `y = 188..234 px` (bottom **`46 px`**) as an Obsidian dark safe zone (`#090C10`) because the Yamaha XMAX 300 CCU permanently draws its native **`CUR_ROAD_NAME_UPDATE (svc=3)`** bar (*"Estrada"*) over the bottom of the `480x234` canvas. Keep all rendered UI inside **`y <= 186 px`**.
- Preserve **1:1 vertical natural mapping** with the physical handlebar arrows: stack navigable lists vertically so **Up (`51`)** moves focus physically up and **Down (`52`)** moves focus physically down.

## 3. Glanceability & Unmistakable Feedback (Gloves + Sunlight)
- Target **≤ 0.5 s glance comprehension** at arm's length: use Obsidian `#090C10` base canvas with high-contrast dark elevated cards (`#0F141D` / `#102A47`), subtle `1 px` `#1E293B` borders, bold typography (`≥ 16 px` primary labels, `≥ 20 px` hero readouts), solid status dots (avoiding thin diagonal glyphs that alias at `480×234`), and bright Yamaha-blue (`#2997FF`) active focus indicators.
- Render confirmations, errors, and mode changes as a **prominent hero panel or full-card state change** (high-contrast green/amber fill), never a slim footer strip (`22 px` banners go unnoticed on the 4.2" TFT).
- Account for physical controls: only **Up (`51`)** and **Down (`52`)** arrive without leaving the canvas; **Select** opens Yamaha's native menu (`svc=56`), returning semantic commands (`49`, `53`, `54`) on confirmation.

## 4. Bluetooth RFCOMM JPEG Budget
- **Static deduplicated UI (`XmaxDashRenderer`):** sends 1 frame / `1.5 s` (`staticFrameKeepaliveMs = 1500L`), so JPEG quality **`80`** over `#090C10` (`~11–13 KB/frame`, `~90 ms` ACK) delivers razor-sharp typography, smooth card edges, and zero JPEG ringing artifacts with zero CCU flicker.
- **Continuous Live Map (`DashServer`, 5 fps + 65 ms post-ACK gap):** target `≤ 14 KB/frame` at quality `48` (`Scale22` `1056×528 @ 160 dpi`).
- Prefer flat dark fills (`#090C10` / `#0F141D`), subtle `1 px` `#1E293B` borders, and simple solid shapes.
- Verify exact byte size in the WYSIWYG `XmaxPreviewScreen` badge before field testing on the bike.

## 5. HMI Review Gate (Completion Criterion)
Before approving a UI mini-spec or finishing a renderer change, verify every item:
1. Zero duplicated left-LCD gauges (no speed, clock, ODO, or fuel).
2. All readable content and card borders start at `x >= 52 px` (clear of the `50 px` ▲/▼ gutter) and end at `y <= 186 px` (clear of the `46 px` bottom `"Estrada"` overlay bar).
3. Navigation direction matches physical ▲/▼ arrows vertically.
4. Confirmations and state transitions are unmistakable at riding distance.
5. Encoded `480x234` JPEG stays crisp and within `≤ 14 KB` for deduplicated static UI (verified in `XmaxPreviewScreen`).
