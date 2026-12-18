# XMAX Dash — Project Rules (GEMINI.md)

Personal fork of `alexandrevega/pillion` building a dedicated dashboard for the **Yamaha XMAX 300** (NaviLite over Bluetooth Classic RFCOMM). Target `:composeApp` and `:androidApp`; keep `iosApp/` and SDL (`androidApp/.../sdl/`) untouched unless explicitly requested.

## Sources of Truth (Context Pointers)

Load only the document matching the current branch:
- **Scope, goals, constraints:** `docs/xmax-dash/VISION.md` — read when scoping a new spec or checking feature boundaries.
- **Codebase map & integration seams:** `docs/xmax-dash/ARCHITECTURE.md` — read first before touching code to jump directly to verified files instead of scanning the repo.
- **Bike field evidence:** `docs/xmax-dash/XMAX_NOTES.md` — read before mapping buttons, tuning display/FPS, or debugging bike behavior; record real test results here.
- **Active & past specs:** `docs/xmax-dash/specs/SPEC-XX-<slug>.md` — read the active spec during implementation and review.
- **Upstream protocol & profiles:** `docs/PROTOCOL.md` (NaviLite frames/service IDs) and `docs/ARCHITECTURE_HEADUNITS.md` (head-unit registry) — read only when modifying wire framing, service IDs, or profile negotiation.

## Spec-Driven Development (SDD) Workflow

1. **Draft a mini-spec first:** For every feature or behavior change, create a concise spec at `docs/xmax-dash/specs/SPEC-XX-<slug>.md` containing: objective, in-scope / out-of-scope, exact files to touch, observable acceptance criteria, and verification steps.
2. **Gate on approval:** Present the mini-spec and wait for user approval before editing production code.
3. **Ship small, minimal diffs:** Implement strictly what the approved spec defines, keeping changes isolated to clean seams (such as a new `ScreenSource` or an inbound frame hook in `MirrorEngine`) so upstream Bluetooth transport stays intact.
4. **Verify & sync docs:** Run the relevant unit tests (`./gradlew :composeApp:testAndroidHostTest` or targeted test task) and update `docs/xmax-dash/ARCHITECTURE.md` whenever file paths, classes, or seams change.
5. **Mandatory PT-BR & EN Localization (No Hardcoded UI Copy):** Every new user-facing string (on the XMAX 300 TFT renderer, controller/executor feedback, or phone Compose UI) MUST be added to `composeApp/src/commonMain/kotlin/app/pillion/core/i18n/AppStrings.kt` (`Strings` data class) with **both `StringsPtBr` (PT-BR) and `StringsEn` (EN)** translations — never hardcode raw single-language strings in UI or renderer code. The app follows the device system locale automatically (`pt*` → PT-BR; any other language → EN).

## Token & Context Economy (Lightweight Orchestration)

- **Navigate by map:** Use `docs/xmax-dash/ARCHITECTURE.md` to read only the exact files and line ranges needed.
- **Model routing (`Frontier` vs `Fast`):** Use `flash` for `research` subagents (isolating multi-file searches) and well-scoped mechanical/parallel tasks; keep the main (*Frontier*) model for specs, critical code (protocol, Bluetooth, concurrency), and code reviews — always verifying subagent outputs (spot-checks, diff review, unit tests) before approving.
- **Subagents on demand:** Stick to built-in subagents (`research`, `self`) by default; propose creating a specialized subagent only when a recurring or parallel task clearly improves both token economy and quality (wait for user approval).
- **1 session = 1 Spec:** Keep sessions focused and clean; avoid carrying stale history across specs.

## Task Closure & Git Policy (Human-Owned Commits)

- **Never run `git commit` or `git push`.** Leave all staging, committing, and pushing to the user.
- **Close every finished task/spec with two items:**
  1. Explicit Git commands: `git add <exact-files>`, a suggested `git commit -m "..."`, and `git push origin <current-branch>` targeting the user's fork (`origin`, never `upstream`).
  2. A short recommendation to start a **new CLI session** (or run `/compact`) before the next spec, briefly explaining why (avoids re-sending stale history on every turn and keeps model reasoning sharp).

## Communication & Mentorship

- Communicate with the user in **Portuguese** (keep code identifiers and project docs in English unless requested otherwise).
- **Product-level explanation (for every spec & delivery):** Whenever presenting a mini-spec or summarizing a completed implementation, include a brief, plain-language section explaining the goal and practical impact at the **product/rider level** — as if explaining to an end user of the app (what changes in practice on the bike and what does not yet change) — alongside the technical summary.
- Pair engineering execution with brief, plain-language mentorship: explain the technical *why* behind the agentic practices applied in each step (context window budget, progressive disclosure, subagent delegation, spec boundaries, session resets, and model selection).
