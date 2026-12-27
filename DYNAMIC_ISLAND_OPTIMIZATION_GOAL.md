# Dynamic Island Optimization — Main Goal & Phase 0 Audit

> **Status:** Phase 5 Complete (Measured on Release/Benchmark Build) — Awaiting User Approval before Phase 6  
> **Rule:** Do **NOT** rewrite the project. Optimize incrementally, one small reviewable phase at a time. Measure every phase on a **release build** (Macrobenchmark `FrameTimingMetric`, Perfetto, recomposition counts, idle CPU). Never claim an unmeasured improvement.

---

## Main Goal & Specification

**Role:** Senior Android engineer and motion designer. Optimize the existing working Dynamic Island overlay app until it feels as refined as Apple's Dynamic Island, while keeping CPU, GPU, and battery cost minimal. Keep the project's own visual identity; borrow iOS's behavior, physics, and spacing discipline.

### 1. Core Feel
- The island is **ONE continuous black physical object (`#000000`)** growing out of the camera cutout. It never fades in as a new popup, never cross-fades between two containers, never teleports.
- All states (idle, compact, minimal/split, expanded) are the same shape morphing: width, height, corner radius, and position.
- Every animation is interruptible and reversible mid-flight, retargeting from the **current value AND velocity**. No queued or restarted animations.

### 2. Geometry (start values in dp; derive from `DisplayCutout`, scale for screen width, expose as tokens)
- **Idle:** ~`126 × 37`, fully rounded.
- **Compact:** ~`230` wide, same height as idle; leading and trailing content split around the camera and read as one unit.
- **Minimal (two activities):** main pill plus a detached `37` circle, `~8` gap, separating and merging with a fluid "gooey" transition.
- **Expanded:** screen width minus `~22`, height `84–160` based on content, corner radius `44`.
- **Continuous (squircle) corners**, not plain circular arcs.
- **Concentric rule:** `inner radius = outer radius − padding`. Equal optical margins on all sides. Content hugs the edge but never clips the curve or the camera.
- **4dp spacing grid.** No magic numbers outside the token file.

### 3. Motion (tuning start points; mass = 1)
- **Expand:** `spring(dampingRatio = 0.75, stiffness = 250)`
- **Collapse:** `spring(dampingRatio = 0.9, stiffness = 320)`, faster and calmer than expand
- **Compact appear / content change:** `spring(dampingRatio = 0.85, stiffness = 320)`
- Width may lead height slightly (`20–30 ms`) for an organic feel.
- No linear or fixed-duration tweens for shape or position.
- **Content choreography:** outgoing content fades out fast (`~100 ms`). Incoming content starts at `~30%` of the morph: `alpha 0→1`, `scale 0.9→1`, `blur 8→0`, anchored toward the camera.
- **Shared elements** (album art, icons, timers) travel and resize between compact and expanded instead of disappearing and reappearing.
- Text never stretches or reflows during the morph.

### 4. Interaction / UX
- **Touch down:** immediate subtle response (`scale ~1.03`) within one frame.
- **Tap:** open the source app. **Long press:** expand. **Swipe up or tap outside:** collapse. **Horizontal swipe:** dismiss / restore.
- Drags follow the finger `1:1`, with rubber-band resistance past limits, and hand release velocity to the spring.
- **Haptics:** one crisp tick on expand threshold and dismiss. Never on every change.
- Touch targets at least `48dp`. Outside the visible island, touches must reach the app below.
- Define behavior for: landscape, fullscreen/video, lock screen, keyboard, notification shade, rotation, rapid successive events, activity priority.
- Respect the system "remove animations" setting (`ANIMATOR_DURATION_SCALE == 0`). Support TalkBack.

### 5. Visual Details
- Font: **Inter** (do not bundle Apple's SF fonts). Tabular figures (`tnum`) for timers and numbers so digits never jitter.
- Few weights, medium/semibold for legibility on black; secondary text `~60%` white.
- One accent color per activity. No drop shadows on the idle island, no borders, no Material ripple.

### 6. Performance (hard requirements)
- Hold **120 Hz** where supported: frame work under `8.3 ms`, no dropped frames during expand/collapse.
- Read animated values only in layout/draw phase (lambda offset, `graphicsLayer`, `drawWithCache`). **Zero recomposition per animation frame.**
- No allocations per frame; reuse `Path` and `Paint` objects.
- Do **NOT** call `WindowManager.updateViewLayout` every frame. Resize the window only at transition boundaries, without a visible jump, and animate inside it. Verify how to restrict the touchable region on each supported API level.
- **Idle = zero frames and zero wakeups.** Event-driven only, no polling. Stop equalizers and infinite animations when not visible or screen is off.
- Blur and AGSL effects only during transitions, with fallbacks for older Android versions.
- Downsample and cache bitmaps off the main thread.

### 7. Working Rules
- Keep existing architecture and features. One phase at a time, small reviewable changes.
- Verify APIs against current official docs; if something is impossible on Android, say so and propose the closest alternative instead of faking it.
- Add a hidden debug panel to tune spring values, sizes, and timings live, plus a slow-motion toggle (`0.1x`).
- After each phase, report before/after numbers from a release build (Macrobenchmark `FrameTimingMetric`, Perfetto, recomposition counts, idle CPU). Never claim an improvement you did not measure.

---

## Phase 0 — Audit Findings (No Code Changes)

### A. Window Type & Why (Plus Android API Reality)
- **Window type:** `WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY` owned by `IslandAccessibilityService` ([IslandWindowController.kt:78](app/src/main/java/com/gkhnakbs/gadynamicisland/core/ui/island/core/IslandWindowController.kt)).
  - **Why:** Avoids `SYSTEM_ALERT_WINDOW` permission friction, renders over status bar / cutout area with `LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS` ([IslandWindowController.kt:85-86](app/src/main/java/com/gkhnakbs/gadynamicisland/core/ui/island/core/IslandWindowController.kt)), and sits cleanly above apps with `FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCH_MODAL | FLAG_LAYOUT_IN_SCREEN | FLAG_LAYOUT_NO_LIMITS | FLAG_HARDWARE_ACCELERATED`.
  - **Hidden API note:** Uses reflection on private field `PRIVATE_FLAG_NO_MOVE_ANIMATION` (`0x40`) at [IslandWindowController.kt:87-91](app/src/main/java/com/gkhnakbs/gadynamicisland/core/ui/island/core/IslandWindowController.kt) to suppress WM resize animations.
- **Touchable region constraint (Android public SDK):**
  - Public Android SDK **does not expose** `TOUCHABLE_INSETS_REGION` (`ViewTreeObserver.InternalInsetsInfo`) for third-party overlay windows.
  - Sanctioned public strategy (already partially used): keep `WindowManager` window bounds tightly matched to the active `WindowBoundsProfile`, resize only at transition boundaries (never per frame), use `FLAG_NOT_TOUCHABLE` when hidden/idle non-interactive, and `FLAG_WATCH_OUTSIDE_TOUCH` while expanded so outside touches pass through or collapse.
  - **Current defect:** `layoutParams.x` jumps between `cutoutGeometry.centerX` (compact/split) and `0` (expanded) at [IslandWindowController.kt:756-760](app/src/main/java/com/gkhnakbs/gadynamicisland/core/ui/island/core/IslandWindowController.kt), causing a potential visual jump when a device has an off-center cutout. Additionally, `COLLAPSE_WINDOW_HOLD_DELAY_MS = 450L` holds the expanded touch-intercepting window blindly instead of shrinking when the spring actually settles.

### B. How Size Changes Are Animated (and 6 Critical Defects)
- `DynamicIslandHost.kt` drives `animWidthDp`, `animHeightDp`, `animCornerDp`, and `horizontalReboundDp` via `Animatable` inside `LaunchedEffect` ([DynamicIslandHost.kt:228-391](app/src/main/java/com/gkhnakbs/gadynamicisland/core/ui/island/ui/DynamicIslandHost.kt)) and reads them in `.layout {}`, `.graphicsLayer {}`, and `.drawWithCache {}`.
- **Six critical defects found:**
  1. **Container swap on Compact ↔ Split** ([DynamicIslandHost.kt:415-455](app/src/main/java/com/gkhnakbs/gadynamicisland/core/ui/island/ui/DynamicIslandHost.kt)): Branches between two separate Compose subtrees (`IslandSplitMetaballContent` vs the standard `Box`), violating the "one continuous object" rule.
  2. **Shell alpha fade-in + width snap on Hidden ↔ Active** ([DynamicIslandHost.kt:113-124, 286-298, 431, 484](app/src/main/java/com/gkhnakbs/gadynamicisland/core/ui/island/ui/DynamicIslandHost.kt)): Calls `computeShellAlpha` to fade the black shell and uses `snapTo(effectiveCutoutWidthDp)` + `withFrameNanos { }` wait before animating.
  3. **Non-velocity-preserving interruption on `horizontalReboundDp`** ([DynamicIslandHost.kt:338, 367](app/src/main/java/com/gkhnakbs/gadynamicisland/core/ui/island/ui/DynamicIslandHost.kt)): Calls `snapTo(0f)` whenever a new state interrupts a compact-to-compact transition instead of retargeting with current value & velocity.
  4. **Unused squircle path** ([DynamicIslandHost.kt:501-504, 668](app/src/main/java/com/gkhnakbs/gadynamicisland/core/ui/island/ui/DynamicIslandHost.kt)): `populateSquirclePath` is dead code; the shell actually renders plain circular arcs via `drawRoundRect`.
  5. **Non-uniform scaling stretches text** ([DynamicIslandHost.kt:623-624](app/src/main/java/com/gkhnakbs/gadynamicisland/core/ui/island/ui/DynamicIslandHost.kt)): Expanded content applies `scaleX = animWidthDp / activeExpandedWidthDp` and `scaleY = 0.62f + 0.38f * expandHeightFrac` (`scaleX != scaleY`), visibly distorting typography during the morph.
  6. **WindowManager `x` offset jump** ([IslandWindowController.kt:756-760](app/src/main/java/com/gkhnakbs/gadynamicisland/core/ui/island/core/IslandWindowController.kt)): Off-center cutouts shift anchor X between compact (`cutoutGeometry.centerX`) and expanded (`0`).

### C. Recomposition & GPU Hotspots
1. **`ExpandedTimerCard`** ([IslandExpandedContent.kt:1359-1391](app/src/main/java/com/gkhnakbs/gadynamicisland/core/ui/island/ui/IslandExpandedContent.kt)): `decisecondState` updates every `100 ms` (10 recompositions/sec) and allocates formatted strings with `"%02d:%02d.%d".format(...)`.
2. **`ExpandedMediaCard`** ([IslandExpandedContent.kt:259-299](app/src/main/java/com/gkhnakbs/gadynamicisland/core/ui/island/ui/IslandExpandedContent.kt)): Recomposes the entire expanded card `1×/sec` for `currentSecState` and runs a `withFrameMillis` polling loop for the scrubber.
3. **Hidden Compact layer stays composed & animating behind Expanded** ([DynamicIslandHost.kt:195, 573-606](app/src/main/java/com/gkhnakbs/gadynamicisland/core/ui/island/ui/DynamicIslandHost.kt)): While `Expanded` is active, the underlying `Compact` layer stays at `alpha = 0f`, keeping `DynamicColorAudioWaveform` ([IslandCompactContent.kt:321-336](app/src/main/java/com/gkhnakbs/gadynamicisland/core/ui/island/ui/IslandCompactContent.kt)), `CompactIncomingRingingIndicators` ([IslandCompactContent.kt:566-577](app/src/main/java/com/gkhnakbs/gadynamicisland/core/ui/island/ui/IslandCompactContent.kt)), and `CompactLiveTimerText` ([IslandCompactContent.kt:467-493](app/src/main/java/com/gkhnakbs/gadynamicisland/core/ui/island/ui/IslandCompactContent.kt)) running unnecessarily.
4. **Permanent `Offscreen` blur `RenderEffect` in Split state** ([IslandSplitMetaballContent.kt:164-167](app/src/main/java/com/gkhnakbs/gadynamicisland/core/ui/island/ui/IslandSplitMetaballContent.kt)): `CompositingStrategy.Offscreen` + `8.5.dp` blur `RenderEffect` remains active in steady Split state instead of only during detach/merge transitions.
5. **Theme token allocations** ([Theme.kt:103-109](app/src/main/java/com/gkhnakbs/gadynamicisland/ui/theme/Theme.kt)): `GADynamicIslandTheme` instantiates 5 new `Obsidian*Tokens()` objects on recomposition instead of reusing `remember`/singleton instances.

### D. Anything Running While Idle
1. **Unnecessary Accessibility IPC wakeups:** [island_accessibility_config.xml:3,5](app/src/main/res/xml/island_accessibility_config.xml) subscribes to `typeWindowStateChanged` and `flagRetrieveInteractiveWindows`, waking the service over Binder IPC on every app/window switch even though `onAccessibilityEvent` ([IslandAccessibilityService.kt:311](app/src/main/java/com/gkhnakbs/gadynamicisland/core/ui/island/service/IslandAccessibilityService.kt)) is a no-op.
2. **Event-driven subsystems (good):** `HardwareTelemetryManager`, `IslandMediaControllerManager`, and `IslandNotificationListenerService` are event-driven (no idle polling loops).
3. **FrameClock sleep (good):** `OverlayLifecycleOwner` drops to `CREATED` + `View.GONE` when `ZERO_HIDDEN` or `ACTION_SCREEN_OFF`, halting Compose's `MonotonicFrameClock`. (Note: If an always-visible Idle pill is enabled per spec, we must ensure it incurs zero continuous frames while still.)

### E. Gaps Against Spec — Ranked by User Impact

| Priority | Area | Current Gap | Primary Files |
|---|---|---|---|
| **P0** | Core Feel | Compact↔Split swaps two Compose trees; Hidden↔Active fades shell alpha; `snapTo` interrupts rebound velocity | `DynamicIslandHost.kt` |
| **P0** | Motion | Non-uniform `scaleX != scaleY` stretches expanded text; no width-leads-height staging; no outgoing 100ms fade / 30%-delayed incoming `alpha 0→1, scale 0.9→1, blur 8→0` | `DynamicIslandHost.kt`, `IslandExpandedContent.kt` |
| **P0** | Performance | Permanent Split blur `RenderEffect`; hidden compact layer runs waveforms/timers at `alpha=0f`; `10Hz` timer & `1Hz` media recompositions; idle `typeWindowStateChanged` IPC | `IslandSplitMetaballContent.kt`, `IslandCompactContent.kt`, `IslandExpandedContent.kt`, `island_accessibility_config.xml` |
| **P0** | Geometry / Windowing | Plain circular `drawRoundRect` instead of continuous squircle; `layoutParams.x` jumps on expand; blind `450ms` touch-blocking hold; magic numbers outside tokens | `DynamicIslandHost.kt`, `IslandWindowController.kt`, `ObsidianTokens.kt` |
| **P1** | Interaction / UX | Missing 1-frame `1.03` touch-down scale; tap expands instead of opening app / long-press doesn't match spec; no 1:1 rubber-band drag + velocity handoff (swipe up/horizontal dismiss); no crisp tick haptics | `DynamicIslandHost.kt`, `IslandExpandedContent.kt` |
| **P1** | Shared Elements | Album art, icons, and timers disappear/reappear between compact and expanded instead of traveling/resizing | `DynamicIslandHost.kt`, `IslandCompactContent.kt`, `IslandExpandedContent.kt` |
| **P1** | Accessibility & System States | No `ANIMATOR_DURATION_SCALE == 0` reduced-motion handling; missing TalkBack semantics & ≥48dp target enforcement; undefined policies for lock screen, IME, shade, fullscreen video | `IslandAccessibilityService.kt`, `DynamicIslandHost.kt`, `IslandCompactContent.kt`, `IslandExpandedContent.kt` |
| **P1** | Debug & Benchmark | No hidden live spring/geometry/0.1x slow-motion debug panel; no Macrobenchmark (`FrameTimingMetric`) module | Project-wide |
| **P2** | Visual Details | Uses `Geist` instead of `Inter`; `1dp` rim borders remain on idle/compact pills; secondary text palette not standardized to `~60%` white; multiple accent colors on some cards | `Type.kt`, `Color.kt`, `DynamicIslandHost.kt`, `IslandExpandedContent.kt` |
| **P2** | Geometry Token Targets | Current Compact `172×36`, Split bubble `36` / gap `10`, Expanded `screenWidth - 28` / radius `32` vs spec (`126×37` idle, `~230` compact, `37` / `~8` minimal, `screenWidth - 22` / radius `44`, 4dp grid) | `ObsidianTokens.kt`, `IslandWindowController.kt` |

---

## Phased Execution Plan (With Release-Build Verification After Every Phase)

Each phase ships as a small, reviewable change and is verified on a **release build** on the Samsung S23 (`SM_S911B` / `RFCW712V39X`) using Macrobenchmark `FrameTimingMetric`, Perfetto trace inspection, recomposition counts, and idle CPU sampling.

1. **Phase 1 — Performance Baseline, Idle Zero-Wakeup, Live Motion Debug Panel & Macrobenchmark Harness**
   - Remove idle `typeWindowStateChanged` / `flagRetrieveInteractiveWindows` IPC waste in `island_accessibility_config.xml`.
   - Stop hidden Compact animations (`DynamicColorAudioWaveform`, `CompactIncomingRingingIndicators`, `CompactLiveTimerText`) when `Expanded` is settled.
   - Eliminate `10Hz`/`1Hz` full-card recompositions in `ExpandedTimerCard` and `ExpandedMediaCard`; make Split metaball `RenderEffect` transition-only; reuse singleton theme tokens in `Theme.kt`.
   - Add a hidden live Motion Debug Panel (spring damping/stiffness, sizes, timings, `0.1x` slow-motion toggle).
   - Add Macrobenchmark harness (`FrameTimingMetric`) and capture baseline release-build numbers (idle CPU, frame times, recompositions).

2. **Phase 2 — Single Continuous Squircle Object, Concentric Geometry & Zero-Jump Windowing**
   - Unify Idle / Compact / Split / Expanded into **one** continuous `#000000` squircle-rendered object (no Compact↔Split tree swap, no shell alpha fade-in).
   - Activate `populateSquirclePath` (zero-allocation cached `Path` + `Paint` reuse) with concentric inner radii and 4dp grid tokens (`126×37` idle, `~230` compact, `37` / `~8` minimal, `screenWidth - 22`, `44dp` expanded radius).
   - Eliminate WM `layoutParams.x` jump for off-center cutouts and replace the blind `450ms` hold with spring-settled shrink callback.

3. **Phase 3 — iOS Spring Physics, Width-Leads-Height & Staged Content Choreography**
   - Configure interruptible velocity-preserving springs (`0.75/250` expand, `0.9/320` collapse, `0.85/320` compact) with `20–30 ms` width lead.
   - Fix `horizontalReboundDp` interruption snap so mid-flight changes retain velocity.
   - Remove non-uniform `scaleX != scaleY` stretching on Expanded content.
   - Implement fast `~100 ms` outgoing fade + `30%`-delayed incoming (`alpha 0→1`, `scale 0.9→1`, transition-only blur `8→0` anchored to camera) and shared-element travel/resize for album art, icons, and timers.

4. **Phase 4 — Tactile Interaction, 1:1 Rubber-Band Gestures, Haptics & Accessibility**
   - Immediate 1-frame `1.03` touch-down scale response.
   - Gesture mapping (pending user confirmation): Tap → open source app, Long press → expand, Swipe up / tap outside → collapse, Horizontal swipe → dismiss / restore.
   - 1:1 drag tracking with rubber-band resistance past bounds and release velocity handoff to springs.
   - Crisp tick haptics on expand threshold and dismiss only.
   - Minimum `48dp` touch targets, TalkBack semantics, and `ANIMATOR_DURATION_SCALE == 0` reduced-motion fallback.

5. **Phase 5 — Edge-Case & System-State Hardening**
   - Define and implement explicit behavior for: landscape, fullscreen/immersive video, lock screen (`KeyguardManager`), IME keyboard, notification shade, rotation/cutout changes, rapid successive event bursts, and priority arbitration.

6. **Phase 6 — Visual Polish & Final Release Benchmark**
   - Typography/identity polish (pending user confirmation on `Geist` → `Inter`), `tnum` everywhere for digits, `~60%` white secondary text, single accent per activity, zero idle borders/drop shadows/Material ripples.
   - Final release-build Macrobenchmark (`FrameTimingMetric`), Perfetto, recomposition counts, and idle CPU comparison report against Phase 0 baseline.

---

## Confirmed User Decisions
1. **Idle Pill:** Visible by default around the camera cutout, with a setting to hide it. `126×37` is a starting value only — adapt to the actual `DisplayCutout` and status bar height so it never covers the clock or status icons. Auto-hide in fullscreen and landscape. Must produce zero frames and zero wakeups while idle.
2. **Font:** Keep **Geist** (ignore the Inter suggestion). Enable tabular figures (`tnum`) for timers and numbers. **Verified all 6 bundled TTF files support OpenType `tnum`:**
   - `geist_light.ttf` (`90752` B): `GSUB=True`, `tnum=True`
   - `geist_regular.ttf` (`90768` B): `GSUB=True`, `tnum=True`
   - `geist_medium.ttf` (`90832` B): `GSUB=True`, `tnum=True`
   - `geist_semibold.ttf` (`90896` B): `GSUB=True`, `tnum=True`
   - `geist_bold.ttf` (`90852` B): `GSUB=True`, `tnum=True`
   - `geist_extrabold.ttf` (`90796` B): `GSUB=True`, `tnum=True`
3. **Gestures:** Switch to iOS mapping (**Tap = open source app, Long press = expand**). Move the current long-press secondary action into the expanded view as a visible control so no feature is lost. When idle (no activity), the idle pill only gives press feedback. Show a one-time hint about long press for existing users.

---

## Future Features Backlog (Sonra Bakılacak)
1. **Timer Özelliği:** Dinamik Ada için kapsamlı zamanlayıcı (timer) özelliği eklenecek (detaylar sonradan planlanacak).
2. **Boşta (Idle) Ada → Uygulama Kısayol Erişim Menüsü:**
   - Dinamik Ada boşta (`Idle`) iken tıklanınca kullanıcının seçtiği uygulamalara hızlı erişim sağlayan bir kısayol menüsü açılacak.
   - Kullanıcı henüz hiç uygulama seçmemişse adadaki bu menüde uygulama eklemek için **`+` butonu** görünecek.
   - *(Not: Bu özellik eklendiğinde Confirmed Decision #3'teki "Idle pill only gives press feedback" davranışı, Idle tap'te kısayol menüsünü açacak şekilde güncellenecek.)*
3. **Yeni Tasarım:** medya oynatıcı modunda şarkı kapağınının olduüu yerdeki arkaplan rengi kutucuğun dışına çıkıyor köşelerde. Aslında direkt şu tasarım ile değiştir. sorunsuz bir
  şekilde tasarımı eksiksiz geçir. kod olarak kontrol et telefonda ben kontrol ederim
  "https://stitch.google.com/projects/15972361485351062660?node-id=node_ba24a360d93e46d080e4b43cd8eafb09".

---

## Phase 1 Results — Trustworthy Re-Measurement on Samsung S23 (`SM_S911B` / `RFCW712V39X`, Android 17 / API 37)

> Old preliminary 3-iteration results (`MainActivity` + `GlowingStatusDot` contamination, `benchmark-macro-junit4:1.3.4`, `suppressErrors`, disabled accessibility service) have been **discarded**.

**Harness:** `androidx.benchmark:benchmark-macro-junit4:1.5.0`, `androidx.test.uiautomator:2.4.1`, `androidx.test:runner:1.7.0`, **zero `suppressErrors`**, non-debuggable R8 `benchmark` build (`isMinifyEnabled = true`, `isShrinkResources = true`, `<profileable android:shell="true" />`), `CompilationMode.Full()`, `iterations = 10`, isolated static `app/src/benchmark/.../IslandBenchmarkActivity`, custom `IslandBenchmarkTestRunner` (`FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES`), real `IslandAccessibilityService` overlay verified bound & attached before every iteration, real morph-completion / overlay-attach signals, `120.0 Hz` locked (`mActiveRenderFrameRate=120.00001Hz`), `Thermal Status: 0`, battery temp `34.1–35.6°C`, all device settings saved & restored.

### Stability & Noise Floor (Phase 1 Run A vs Run B — Identical Build, 7/7 Tests × 10 Iters, 0 Errors)

| Scenario | Metric | Run A | Run B | `\|A − B\|` (Noise) | % |
|---|---|---:|---:|---:|---:|
| `expandCollapseMorph` | `frameCount` | `707.5` | `706.0` | `1.5` | `0.2%` |
| `expandCollapseMorph` | `frameDurationCpuMs` p50 / p90 / p95 / p99 | `4.384 / 8.674 / 9.511 / 16.940` | `4.653 / 8.988 / 9.831 / 17.713` | `0.269 / 0.314 / 0.320 / 0.774` | `6.1 / 3.6 / 3.4 / 4.6%` |
| `expandCollapseMorph` | `frameOverrunMs` p50 / p90 / p95 / p99 | `-1.130 / 2.616 / 7.272 / 19.961` | `-1.109 / 2.895 / 7.381 / 21.432` | `0.022 / 0.279 / 0.109 / 1.471` | `1.9 / 10.6 / 1.5 / 7.4%` |
| `splitMergeDetach` | `frameCount` | `636.0` | `632.5` | `3.5` | `0.6%` |
| `splitMergeDetach` | `frameDurationCpuMs` p50 / p90 / p95 / p99 | `4.864 / 7.523 / 8.939 / 14.952` | `4.980 / 6.937 / 8.679 / 14.657` | `0.116 / 0.586 / 0.260 / 0.295` | `2.4 / 7.8 / 2.9 / 2.0%` |
| `splitMergeDetach` | `frameOverrunMs` p50 / p90 / p95 / p99 | `-1.190 / 1.865 / 7.121 / 19.285` | `-1.171 / 0.741 / 7.162 / 18.780` | `0.020 / 1.124 / 0.041 / 0.504` | `1.7 / 60.3 / 0.6 / 2.6%` |
| `steadyExpandedMedia` | `frameCount` | `107.5` | `109.5` | `2.0` | `1.9%` |
| `steadyExpandedMedia` | `frameDurationCpuMs` p50 / p90 / p95 / p99 | `3.799 / 6.392 / 6.702 / 7.628` | `3.292 / 6.295 / 6.641 / 7.448` | `0.507 / 0.098 / 0.060 / 0.180` | `13.3 / 1.5 / 0.9 / 2.4%` |
| `steadyExpandedMedia` | `frameOverrunMs` p50 / p90 / p95 / p99 | `-2.901 / 0.181 / 0.705 / 2.331` | `-3.540 / -0.165 / 0.531 / 2.122` | `0.639 / 0.347 / 0.174 / 0.209` | — |
| `steadyExpandedTimer` | `frameCount` | `33.0` | `32.0` | `1.0` | `3.0%` |
| `steadyExpandedTimer` | `frameDurationCpuMs` p50 / p90 / p95 / p99 | `4.710 / 7.355 / 7.627 / 8.118` | `4.717 / 7.329 / 7.564 / 8.296` | `0.007 / 0.026 / 0.063 / 0.178` | `0.2 / 0.4 / 0.8 / 2.2%` |
| `steadyExpandedTimer` | `frameOverrunMs` p50 / p90 / p95 / p99 | `-1.685 / 1.564 / 2.257 / 8.464` | `-1.507 / 1.580 / 2.050 / 6.197` | `0.178 / 0.016 / 0.206 / 2.267` | — |
| `idleAccessibilityBound` | `frames` (p50/p90/max), `cpuMs` (p50/p90/max), `a11yEvents` (p50/max) | `0/0/0`, `0/10/20`, `0/0` | `0/0/0`, `0/10/20`, `0/0` | `0 / 0 / 0` | `0.0%` |

### Before (Pre-Phase-1 Worktree) vs After (Phase 1 Avg of Run A & B)

| Scenario | Metric | Pre-Phase-1 | Phase 1 (Avg A/B) | Delta | Noise | Verdict |
|---|---|---:|---:|---:|---:|---|
| `expandCollapseMorph` (4 cycles) | `frameCount` | `699.5` | `706.8` | `+7.25` | `1.50` | More frames (softer expand spring `250/0.75` vs `340/0.80`) |
| `expandCollapseMorph` | `frameDurationCpuMs` p50 / p90 / p95 / p99 | `4.578 / 8.253 / 9.149 / 16.521` | `4.518 / 8.831 / 9.671 / 17.326` | `-0.060 / +0.578 / +0.522 / +0.805` | `0.269 / 0.314 / 0.320 / 0.774` | p50 **NOISE**; p90/p95/p99 **REGRESSED** (+5–7%) |
| `expandCollapseMorph` | `frameOverrunMs` p50 / p90 / p95 / p99 | `-1.113 / 2.445 / 7.438 / 20.520` | `-1.120 / 2.755 / 7.327 / 20.696` | `-0.007 / +0.310 / -0.112 / +0.176` | `0.022 / 0.279 / 0.109 / 1.471` | p50/p99 **NOISE**; p90 **+0.31 ms**; p95 **-0.11 ms** |
| `expandCollapseMorph` | Recomps (`host / compact / mediaExp`) | `12 / 0 / 8` | `12 / 8 / 4` | `mediaExp` `-50%`, `compact` **`+8`** | — | `isActive` toggle recomposes `IslandCompactContent` |
| `splitMergeDetach` (4 cycles) | `frameCount` | `630.5` | `634.3` | `+3.75` | `3.50` | Slightly higher |
| `splitMergeDetach` | `frameDurationCpuMs` p50 / p90 / p95 / p99 | `4.850 / 7.696 / 9.117 / 14.730` | `4.922 / 7.230 / 8.809 / 14.805` | `+0.072 / -0.466 / -0.308 / +0.075` | `0.116 / 0.586 / 0.260 / 0.295` | p50/p90/p99 **NOISE**; p95 **BETTER** (`-0.31 ms`) |
| `splitMergeDetach` | `frameOverrunMs` p50 / p90 / p95 / p99 | `-1.216 / 1.626 / 7.132 / 18.977` | `-1.181 / 1.303 / 7.142 / 19.033` | `+0.035 / -0.323 / +0.010 / +0.056` | `0.020 / 1.124 / 0.041 / 0.504` | p90/p95/p99 **NOISE**; p50 `+0.035 ms` (marginal) |
| `splitMergeDetach` | Recomps (`host / compact / split`) | `20 / 12 / 8` | `20 / 12 / 8` | `0` | — | Unchanged |
| `steadyExpandedMedia` (3.0s) | `frameCount` | `107.5` | `108.5` | `+1.00` | `2.00` | **NOISE** |
| `steadyExpandedMedia` | `frameDurationCpuMs` p50 / p90 / p95 / p99 | `3.889 / 6.634 / 6.915 / 9.209` | `3.546 / 6.344 / 6.672 / 7.538` | `-0.344 / -0.291 / -0.244 / -1.670` | `0.507 / 0.098 / 0.060 / 0.180` | p50 **NOISE**; p90/p95/p99 **BETTER** (**p99 -18.1%**) |
| `steadyExpandedMedia` | `frameOverrunMs` p50 / p90 / p95 / p99 | `-2.831 / 0.399 / 0.833 / 3.049` | `-3.221 / 0.008 / 0.618 / 2.227` | `-0.389 / -0.391 / -0.215 / -0.823` | `0.639 / 0.347 / 0.174 / 0.209` | p50 **NOISE**; p90/p95/p99 **BETTER** |
| `steadyExpandedMedia` | Recomps (`mediaExp`) | `3` | **`0`** | **-100%** | — | Eliminated |
| `steadyExpandedTimer` (3.0s) | `frameCount` | `36.0` | `32.5` | `-3.50` | `1.00` | **BETTER** (no extra text reflow frames) |
| `steadyExpandedTimer` | `frameDurationCpuMs` p50 / p90 / p95 / p99 | `5.890 / 9.096 / 9.543 / 10.117` | `4.713 / 7.342 / 7.595 / 8.207` | `-1.177 / -1.754 / -1.948 / -1.910` | `0.007 / 0.026 / 0.063 / 0.178` | **BETTER (-19% to -20% across all percentiles)** |
| `steadyExpandedTimer` | `frameOverrunMs` p50 / p90 / p95 / p99 | `-0.634 / 3.607 / 4.225 / 8.864` | `-1.596 / 1.572 / 2.153 / 7.331` | `-0.962 / -2.035 / -2.072 / -1.534` | `0.178 / 0.016 / 0.206 / 2.267` | **BETTER** (p99 within noise) |
| `steadyExpandedTimer` | Recomps (`timerExp`) | **`30`** (10 Hz) | **`0`** | **-100%** | — | Eliminated |
| `idleAccessibilityBound` (10×3.0s) | `frames` p50 / p90 / max | `0 / 0 / 0` | `0 / 0 / 0` | `0` | `0` | Zero frames |
| `idleAccessibilityBound` | `cpuMs` p50 / p90 / max | `0.00 / 10.00 / 10.00` | `0.00 / 10.00 / 20.00` | `0 / 0 / +10` (1 kernel tick) | `0` | 10 ms tick granularity (`CLK_TCK=100`) |
| `idleAccessibilityBound` | `a11yEvents` p50 / max | `0 / 2` | `0 / 0` | `0 / -2` | `0` | **IPC wakeups eliminated** |

### `TabularDigitsCanvas.draw` Perfetto Trace Cost (Phase 1 Only)
- **Media (`steady_expanded_media`, 3.0s):** avg `0.139–0.141 ms`/draw × `26–27` draws = `3.753–3.836 ms` total (4 Hz).
- **Timer (`steady_expanded_timer`, 3.0s):** avg `0.243–0.279 ms`/draw × `33` draws = `8.068–9.260 ms` total (10 Hz).

### Unit Tests & Build
- **Unit tests:** 14 classes, 105 tests, 0 failures, 0 errors (`Phase2GeometryAndWindowingTest` 3/3 passed).
- **Builds:** `:app:assembleBenchmark`, `:benchmark:assembleBenchmark`, and `:app:assembleRelease` all passing.

---

## Phase 2 Results — Morph Isolation, Hide Stall Fix, Single Continuous Squircle Object, Idle Pill & Zero-Jump Windowing

### Condition 1: `expandCollapseMorph` Regression Isolation (10 Iters Each on `RFCW712V39X`)

| Variant | Frames | `cpuP50` | `cpuP90` | `cpuP95` | `cpuP99` | `ovP50` | `ovP90` | `ov > 0%` | `host/cmp/med` |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| Pre-Phase-1 | `699.5` | `4.578` | **`8.253`** | `9.149` | `16.521` | `-1.113` | `2.445` | `22.45%` | `12/0/8` |
| Phase 1 Run A | `707.5` | `4.384` | **`8.674`** | `9.511` | `16.940` | `-1.130` | `2.616` | `24.91%` | `12/8/4` |
| Phase 1 Run B | `706.0` | `4.653` | **`8.988`** | `9.831` | `17.713` | `-1.109` | `2.895` | `29.91%` | `12/8/4` |
| Ablation 1 (`isActive = true` only) | `709.0` | `4.299` | **`8.151`** | `9.197` | `16.802` | `-1.374` | `1.714` | `20.27%` | `12/0/4` |
| Ablation 2 (`collapseStiffness = 380f` only) | `695.0` | `4.520` | **`8.522`** | `9.490` | `17.516` | `-1.255` | `2.351` | `24.19%` | `12/8/4` |

- **~70% of the regression** (and 100% of exceeding `8.25 ms`) came from passing `isActive: Boolean` directly to `IslandCompactContent`, causing `8` extra recompositions (`compact: 0 → 8`).
- **~30%** came from `collapseStiffness = 360f` vs `380f`.
- **Phase 2 fix:** Replaced direct `isActive` recomposition with a stable `State<Boolean>` read via `snapshotFlow` in leaf animation coroutines (`0` compact recomps while still pausing hidden animations), restored `collapseStiffness = 380f`, and added `TabularGlyphCache` (0 re-measurement on expand).

### Condition 2: Real-App Mid-Animation Hide Stall Fix
- In `IslandEventOrchestrator` + `IslandAccessibilityService` + `DynamicIslandHost`:
  - Replaced the blind `450 ms` shrink timer (when a renderer is attached) with spring-settle completion (`onVisualTransitionSettled()`) plus a safety fallback timeout (`2.5 s`, or `12 s` in `0.1x` slow-motion).
  - `ACTION_SCREEN_OFF` settles `Hidden`/`Idle` bounds immediately before sleeping `OverlayLifecycleOwner`.
  - Instant force-hide (`forceHiddenBySystem` landscape / `forceHiddenByFullscreen` status bars hidden) immediately snaps animatables and clears retained states when `ZERO_HIDDEN` arrives so no ghost frame stalls.

### Pre-Phase-1 vs Phase 1 (Avg A/B) vs Phase 2 (Full 8-Test Suite × 10 Iters, 0 Errors)

- **Environment:** `RFCW712V39X` (`SM-S911B`, API 37), `120.0 Hz` locked (`mActiveRenderFrameRate=120.00001Hz`), `Thermal Status: 0`, battery `100%`, `32.5–34.5°C`, settings restored.

| Scenario | `overrun > 0%` (Pre → P1 → **P2**) | `cpuMs` p50 / p90 / p95 / p99 (Pre → **P2**) | `overrunMs` p50 / p90 / p95 / p99 (Pre → **P2**) | `frameCount` (Pre → **P2**) | Recomps (`host/cmp/med/tmr/spl`) |
|---|---|---|---|---|---|
| `expandCollapseMorph` | `22.45%` → `27.41%` → **`12.03%`** (`-10.43pp`) | `4.578 / 8.253 / 9.149 / 16.521` → **`4.512 / 7.053 / 8.145 / 11.894`** (**p90 PASS ≤ 8.25**) | `-1.113 / 2.445 / 7.438 / 20.520` → **`-1.256 / 0.439 / 1.969 / 19.398`** | `699.5` → `666.0` | **`12 / 0 / 4 / 0 / 0`** |
| `splitMergeDetach` | `15.07%` → `13.39%` → **`5.28%`** (`-9.78pp`) | `4.850 / 7.696 / 9.117 / 14.730` → **`4.759 / 5.909 / 6.588 / 10.994`** | `-1.216 / 1.626 / 7.132 / 18.977` → **`-1.293 / -0.699 / 0.093 / 19.220`** | `630.5` → `609.0` | **`16 / 8 / 0 / 0 / 0`** |
| `steadyExpandedMedia` | `13.47%` → `10.58%` → **`9.66%`** (`-3.81pp`) | `3.889 / 6.634 / 6.915 / 9.209` → **`3.611 / 6.387 / 6.798 / 7.479`** | `-2.831 / 0.399 / 0.833 / 3.049` → **`-3.337 / -0.048 / 0.656 / 1.782`** | `107.5` → `107.5` | **`0 / 0 / 0 / 0 / 0`** |
| `steadyExpandedTimer` | `43.79%` → `33.43%` → **`30.65%`** (`-13.14pp`) | `5.890 / 9.096 / 9.543 / 10.117` → **`4.762 / 7.582 / 7.800 / 8.521`** | `-0.634 / 3.607 / 4.225 / 8.864` → **`-1.783 / 1.865 / 2.355 / 3.177`** | `36.0` → `32.0` | **`0 / 0 / 0 / 0 / 0`** |
| `idleAccessibilityBound` | `0` frames | — | — | `0` (`0/0/0`) | `cpuMs`: `0 / 10 / 20`, `a11y`: `0 / 0` |
| `idlePillVisibleBound` (P2) | `0` frames | — | — | `0` (`0/0/0`) | `cpuMs`: `0 / 10 / 20`, `a11y`: `0 / 0` |

- **`TabularDigitsCanvas.draw` trace cost (P1 → P2):** Media avg `0.140 → 0.111 ms` (sum `3.795 → 2.954 ms`, `-22%`); Timer avg `0.261 → 0.254 ms` (sum `8.664 → 8.514 ms`).

---

## Phase 3 Results — Motion, Choreography, Shared Elements & Blur Analysis

### Pre-Check A: Fullscreen Video & Landscape Return (`RFCW712V39X`, Android 17 / API 37)
- **Landscape → Portrait:** Passed both before and after fix (`Idle 331×88, vis=0` → `Hidden 0×0, vis=8` → `Idle 331×88, vis=0`).
- **Fullscreen (`statusBars visible=false`):** **Failed** before fix using `OnApplyWindowInsetsListener` on both `composeView` (`331×88`) and a `1 × MATCH_PARENT` `TYPE_ACCESSIBILITY_OVERLAY` sentinel (`ISLAND_INSETS: insetsStableTop=0 insetsVis=false wmStableTop=98 wmVis=true` — Android 17's `mAboveInsetsState` omits `statusBars` for `TYPE_ACCESSIBILITY_OVERLAY` windows positioned above `StatusBar`, and `maximumWindowMetrics`/`currentWindowMetrics` never re-dispatch on app fullscreen toggles).
- **Fix applied:** In `island_accessibility_config.xml`, subscribed strictly to `android:accessibilityEventTypes="typeWindowsChanged"` with `flagRetrieveInteractiveWindows` and `canRetrieveWindowContent="true"`. In `IslandAccessibilityService.kt`, added zero-allocation `evaluateFullscreenFromWindows()` (reusing a single `Rect`) checking whether any `TYPE_SYSTEM` window occupies the top status-bar band while a `TYPE_APPLICATION` window covers `y == 0` full-height.
- **Verified on `RFCW712V39X`:** Normal (`Idle 331×88`) → Fullscreen (`Hidden 0×0`) → Exit (`Idle 331×88`) → Landscape (`Hidden 0×0`) → Portrait (`Idle 331×88`). Idle impact: `idleAccessibilityBound` `0/0` a11y events, `idlePillVisibleBound` `0` p50 a11y events (1 attach event on iter 0 only), both **`0` frames**.

### Pre-Check B: `steadyExpandedTimer` ~30.65% Positive Overrun (Perfetto Evidence)
- **Perfetto SQL findings** (`DynamicIslandMacrobenchmark_steadyExpandedTimer_iter005_*.perfetto-trace` on `SM-S911B`, API 37):
  - **0 frames exceeded `8.33 ms` of actual work** (`2.49–7.85 ms`).
  - While mid-cores (CPU 3–6) stayed at `1920–2458 MHz`, every frame finished on time (`-5.52..-1.28 ms` overrun).
  - After ~1.8 s of 10 Hz (`100 ms` idle gaps, `"Non Animating"`), Snapdragon 8 Gen 2 EAS/schedutil downclocked CPU 3–6 to **`614 MHz`** (3.1× slower), inflating identical `eglSwapBuffersWithDamageKHR` (`0.99→2.58 ms`), `Choreographer#doFrame` (`0.53→1.75 ms`; `TabularDigitsCanvas.draw` only `0.405 ms`), and `start_delay_ms` (`2.3–3.1 ms`) past `8.33 ms`.
- **Step 3.0B attempt (reverted):** VSYNC-aligned `withFrameNanos` + `.graphicsLayer {}` on `TabularDigitsCanvas` **regressed** `steadyExpandedTimer` (`30.65% → 35.87%`, `cpuP90 7.58 → 8.39 ms`, `ovP99 3.18 → 12.30 ms`) due to extra RenderNode overhead at `614 MHz`; reverted cleanly. No DVFS override/boost hack was added to preserve battery.

### Shared Elements Architecture Decision (`SharedTransitionLayout` vs Manual `graphicsLayer`)
- **Chosen:** Manual `graphicsLayer`/`layout`-phase **transition-only** shared-element overlay (`SharedSlotAnchors.kt` + `Layer C` in `DynamicIslandHost.kt`).
- **Why it beats `SharedTransitionLayout`:**
  - Zero double-measure / `LookaheadScope` passes per frame, zero `AnimatedContent` subtree swaps, zero per-frame allocations, and 100% velocity-preserving mid-flight interruptibility.
  - Anchor coordinates are captured relative to each layer's untransformed horizontal center via `layerRootCoords.localPositionOf(slotCoords, center)` inside `onPlaced` (avoiding `graphicsLayer` scale skew).
  - Making `Layer C` **transition-only** (unmounting on settle) with zero-RenderNode `drawWithContent` / `TabularDigitsCanvas.isVisibleProvider` masking keeps `compactRecompositions = 0` on `expandCollapseMorph` and restores settled `Expanded` RenderNode trees to match Phase 2.
- **Cutout-avoiding Timer arc:** `xT = p * p`, `yT = 1 - (1 - p)^2` (vertical drop leads horizontal crossing on expand; rises last on collapse).

### Incremental Step Measurements (`RFCW712V39X`, 10 Iters Each, `120.0 Hz`)

| Step | Change Isolated | `expandCollapseMorph` `cpuP90` | `ovP90` | `ov > 0%` | `splitMergeDetach` `cpuP90` / `ov>0%` | `interruptMidFlight` `cpuP90` / `ov>0%` | Steady Media / Timer `cpuP90` |
|---|---|---:|---:|---:|---|---|---|
| Phase 2 | Baseline | `7.053` | `+0.439` | `12.03%` | `5.909 / 5.28%` | — | `6.387 / 7.582` |
| Step 3.0B | `withFrameNanos` + Timer `.graphicsLayer{}` (**reverted**) | — | — | — | — | — | `— / 8.387 (35.87%)` |
| Step 3.1 | Springs (`0.75/250`, `0.90/320`, `0.85/320`), `24 ms` lead, velocity interrupt, reduce-motion | `6.741` | `-0.102` | `9.30%` | `5.881 / 4.14%` | `7.155 / 14.03%` | — |
| Step 3.2 | Choreography (`100 ms` fade, `30%` reveal, uniform `0.9→1`), zero-measure, squircle `clipPath` | `6.545` | `+0.023` | `10.10%` | `5.949 / 4.64%` | `7.422 / 15.54%` | — |
| Step 3.3 | Permanent Layer C shared elements (**steady regressed**) | `6.618` | `-0.047` | `9.78%` | `6.236 / 5.14%` | `6.788 / 14.22%` | `6.884 / 7.778` |
| Step 3.3b | **Transition-only** Layer C + `drawWithContent` slot masking | **`6.592`** | **`-0.153`** | **`8.92%`** | — | — | `6.553 / 7.800` |
| Step 3.4 | + 8-step linear incoming blur (`8→0`, `0..0.94`) (**FAIL**) | `7.441` | `+1.394` | `15.87%` | `5.760 / 3.74%` | `8.564 / 22.88%` | — |
| Step 3.4b | + 4-step quadratic incoming blur (`8→0`, `0..0.55`) (**FAIL**) | `7.413` | `+1.228` | `14.49%` | `5.915 / 4.56%` | `7.547 / 17.20%` | — |
| **Phase 3 Final** | Option A: `incomingBlurMaxDp = 0f` default (4-step quantized path kept live-tunable `0..12 dp` in debug panel) | **`6.650`** (avg) | `+1.084` | **`11.32%`** (avg) | **`5.967 / 5.49%`** | **`7.521 / 17.74%`** | **`6.497 / 7.438`** |

- **Why blur default is `0f`:** Perfetto SQL (`Step 3.4 expandCollapseMorph_iter005`) proved applying `RenderEffect.createBlurEffect` on a `1022×527` Layer B forces HWUI/Skia Ganesh `flush layers` + `drawLayer` offscreen FBO passes (96 frames/iter in 8-step linear), triggering 1-frame `Buffer Stuffing` cascades (`+0.82–0.85 ms` `cpuP90`, `+5.57–6.95pp` overrun). Disabling by default keeps both acceptance targets passing cleanly while leaving the 4-step quantized blur path available in the hidden Motion Debug Panel (`0..12 dp`) if the user prefers visual blur over the `120 Hz` overrun budget.

### Final Spring & Choreography Values (`IslandMotionTuning.kt`)
- **Expand:** `dampingRatio = 0.75f`, `stiffness = 250f` (spec start point; hits `6.650 ms` p90 / `11.32%` overrun cleanly with tactile settle).
- **Collapse:** `dampingRatio = 0.90f`, `stiffness = 320f` (spec start point; calmer and faster than expand, zero bounce).
- **Compact appear / content change:** `dampingRatio = 0.85f`, `stiffness = 320f` (spec start point).
- **Width lead:** `widthLeadDelayMs = 24 ms` (width leads on expand, mirrored height-leads-width on collapse; skipped on mid-flight interruptions so both axes retarget immediately).
- **Outgoing fade:** `outgoingFadeDurationMs = 100 ms` (`FastOutLinearInEasing`, interruptible gates).
- **Incoming reveal:** `incomingRevealStartFraction = 0.30f`, uniform scale `0.90f → 1.00f`, `TransformOrigin(0.5f, 0f)`.
- **Incoming blur:** `incomingBlurMaxDp = 0f` default (4-step quantized quadratic `0..0.55` curve intact; live-tunable `0..12 dp` in debug panel; API 31+ guarded with `null` fallback).
- **Remove animations:** Event-driven `ContentObserver` on `Settings.Global.ANIMATOR_DURATION_SCALE` (snaps immediately when `<= 0f`, zero polling).
- **Real bug caught by `interruptMidFlightMorph`:** `expandedWidthDp = min(deviceGeometry.expandedWidthDp, containerMaxWidthDp)` inside `BoxWithConstraints` re-triggered the spring `LaunchedEffect` when WM shrank bounds on settle; decoupled target widths from `containerMaxWidthDp`.

### Phase 2 vs Phase 3 (Average of Two Full 9-Test Runs × 10 Iters, `Thermal Status: 0`, `120.0 Hz`, 0 Errors)

| Scenario | `overrun > 0%` (P2 → **P3 Avg**, A / B) | `cpuMs` p50 / p90 / p95 / p99 (P2 → **P3 Avg**) | `overrunMs` p50 / p90 / p95 / p99 (P2 → **P3 Avg**) | `frameCount` | Recomps (`host/cmp/med/tmr/spl`) |
|---|---|---|---|---|---|
| `expandCollapseMorph` | `12.03%` → **`11.32%`** (`7.97%` / `14.68%`, `-0.70pp`, **PASS ≤12%**) | `4.512 / 7.053 / 8.145 / 11.894` → **`4.094 / 6.650 / 7.705 / 12.261`** (**p90 PASS ≤8.25**) | `-1.256 / 0.439 / 1.969 / 19.398` → **`-1.264 / 1.084 / 4.094 / 18.978`** | `666.0` → `788.0` | `12 / 0 / 4 / 0 / 0` |
| `splitMergeDetach` | `5.28%` → **`5.49%`** (`6.13%` / `4.84%`, `+0.21pp`) | `4.759 / 5.909 / 6.588 / 10.994` → **`4.516 / 5.967 / 6.799 / 12.182`** (p99 `+1.188` **WORSE**) | `-1.293 / -0.699 / 0.093 / 19.220` → **`-1.431 / -0.674 / 0.246 / 18.637`** | `609.0` → `609.2` | `16 / 8 / 0 / 0 / 0` |
| `steadyExpandedMedia` | `9.66%` → **`12.33%`** (`13.27%` / `11.40%`, `+2.68pp` **WORSE**) | `3.611 / 6.387 / 6.798 / 7.479` → **`3.583 / 6.497 / 6.890 / 7.746`** (p90 `+0.109`, p99 `+0.267`) | `-3.337 / -0.048 / 0.656 / 1.782` → **`-3.162 / 0.205 / 0.773 / 2.263`** | `107.5` → `109.0` | `0 / 0 / 0 / 0 / 0` |
| `steadyExpandedTimer` | `30.65%` → **`32.10%`** (`34.66%` / `29.54%`, `+1.45pp`) | `4.762 / 7.582 / 7.800 / 8.521` → **`4.371 / 7.438 / 7.680 / 8.127`** (p50/p99 **BETTER**) | `-1.783 / 1.865 / 2.355 / 3.177` → **`-1.944 / 1.674 / 2.297 / 7.297`** (p99 `+4.121` **WORSE**) | `32.0` → `32.5` | `0 / 0 / 0 / 0 / 0` |
| `interruptMidFlightMorph` | — → **`17.74%`** (`20.59%` / `14.89%`) | — → **`4.606 / 7.521 / 9.395 / 15.337`** | — → **`-1.080 / 4.451 / 7.385 / 25.495`** | `1563.0` | 10/10 PASS both runs |
| `idleAccessibilityBound` | `0` frames | — | — | **`0` (`0/0/0`)** | `cpuMs`: `0/10/10–30`, `a11y`: **`0 / 0`** |
| `idlePillVisibleBound` | `0` frames | — | — | **`0` (`0/0/0`)** | `cpuMs`: `0/10/10`, `a11y`: `0 p50 / 1 max` (attach only) |

- **`TabularDigitsCanvas.draw` trace cost (P2 → P3 Avg):** Media avg `0.111 → 0.144 ms` (sum `2.954 → 3.753 ms`, `+0.799 ms`); Timer avg `0.254 → 0.261 ms` (sum `8.514 → 8.716 ms`, `+0.202 ms`).
- **Builds & Unit tests:** `:app:testDebugUnitTest` (all existing + `Phase3MotionAndChoreographyTest` passing), `:app:assembleRelease`, `:app:assembleBenchmark`, and `:benchmark:assembleBenchmark` all green.

### `0.1x` Slow-Motion Screen Recordings (`RFCW712V39X`, `#EAECEF` Light Background)
- `01_expand_collapse_media_01x.mp4` (`9.6 MB`): Compact ↔ Expanded Media (width-leads-height, collapse mirror, `100 ms` fade, `30%` reveal, shared Album Art).
- `02_expand_collapse_timer_01x.mp4` (`7.1 MB`): Compact ↔ Expanded Timer (shared Timer cutout-avoiding arc).
- `03_expand_collapse_nav_01x.mp4` (`7.6 MB`): Compact ↔ Expanded Navigation (shared turn/app icon).
- `04_split_detach_merge_01x.mp4` (`3.7 MB`): Split gooey metaball detach & merge.
- `05_interrupt_mid_flight_01x.mp4` (`18.4 MB`): Mid-flight expand→collapse & collapse→expand velocity-preserving interruptions.

---

## Phase 4 Results — Tactile Interaction, 1:1 Rubber-Band Gestures, Haptics & Accessibility

**Locked Phase 3 Decision:** `incomingBlurMaxDp = 0f` default (4-step quantized quadratic blur path remains live-tunable `0..12 dp` in the hidden Motion Debug Panel).

### Summary of Changes
- **Pure gesture kinematics, haptics & TalkBack helpers** ([IslandGestureKinematics.kt](app/src/main/java/com/gkhnakbs/gadynamicisland/core/ui/island/ui/IslandGestureKinematics.kt)): 1-frame `1.03` touch-down scale constants, rubber-band damping, collapse-up (`40 dp`) & horizontal dismiss (`56 dp`) thresholds, velocity handoff with `NaN`/`Infinity` guards, rising-edge `ThresholdHapticLatch` (`0.70` hysteresis), API-34+ `GESTURE_THRESHOLD_ACTIVATE` / API 31–33 `CLOCK_TICK` haptics (no deprecated `FLAG_IGNORE_GLOBAL_SETTING`), and Turkish TalkBack `contentDescription`/`stateDescription` builders.
- **Unified untransformed gesture engine** ([DynamicIslandHost.kt](app/src/main/java/com/gkhnakbs/gadynamicisland/core/ui/island/ui/DynamicIslandHost.kt)): moved `.pointerInput(Unit)` onto the root `Box` *before* `.graphicsLayer { ... }` so 1:1 drag coordinates stay in untransformed window space; synchronous `liveDragXPx`/`liveDragYPx`/`isDraggingGesture` updates avoid coroutine allocations on `ACTION_MOVE`; iOS gesture mapping (tap → open source app, long-press → expand + haptic, swipe up / tap outside → collapse, horizontal swipe → dismiss / restore); TalkBack semantics & `customActions`; `≥48 dp` hit regions including centered Split droplet.
- **Companion switcher, expanded targets & one-time hint** ([IslandEventOrchestrator.kt](app/src/main/java/com/gkhnakbs/gadynamicisland/core/ui/island/orchestrator/IslandEventOrchestrator.kt), [IslandExpandedContent.kt](app/src/main/java/com/gkhnakbs/gadynamicisland/core/ui/island/ui/IslandExpandedContent.kt), [ObsidianSymbolGlyph.kt](app/src/main/java/com/gkhnakbs/gadynamicisland/core/ui/island/ui/ObsidianSymbolGlyph.kt), [RichNotificationParser.kt](app/src/main/java/com/gkhnakbs/gadynamicisland/core/ui/island/notification/RichNotificationParser.kt), [IslandPreferences.kt](app/src/main/java/com/gkhnakbs/gadynamicisland/core/ui/island/core/IslandPreferences.kt), [IslandServiceBridge.kt](app/src/main/java/com/gkhnakbs/gadynamicisland/core/ui/island/core/IslandServiceBridge.kt), [MainActivity.kt](app/src/main/java/com/gkhnakbs/gadynamicisland/MainActivity.kt)): added `dismissedOrder` / `canRestoreDismissed` / `switchToCompanionAndSwapOrder()`, top-end `"Geç"` companion switcher pill (zero extra wrapper `Box` when `companionPayload == null`), `SWAP_HORIZ` glyph, `contentIntent`/`packageName` on `Timer`/`Delivery`/`TransientSystemAlert`, `≥48 dp` touch targets & TalkBack labels across expanded cards, and dismissible `"Yeni Hareketler"` hint banner (+ `"İpucunu Sıfırla"` in `MotionDebugPanelCard`).
- **Windowing & service hardening** ([IslandWindowController.kt](app/src/main/java/com/gkhnakbs/gadynamicisland/core/ui/island/core/IslandWindowController.kt), [IslandAccessibilityService.kt](app/src/main/java/com/gkhnakbs/gadynamicisland/core/ui/island/service/IslandAccessibilityService.kt)): shared `computeWindowSizePx(...)` with `48 dp` min interactive height & per-profile horizontal drag buffers; `IMPORTANT_FOR_ACCESSIBILITY_YES` on `IslandOverlayComposeView`; disabled shade-pull hijack while expanded and raised swipe-down threshold to `52 dp`.
- **Benchmark harness & isolation** ([IslandBenchmarkDriver.kt](app/src/benchmark/java/com/gkhnakbs/gadynamicisland/benchmark/IslandBenchmarkDriver.kt), [DynamicIslandMacrobenchmark.kt](benchmark/src/main/java/com/gkhnakbs/gadynamicisland/benchmark/DynamicIslandMacrobenchmark.kt), [DeviceEnvironmentController.kt](benchmark/src/main/java/com/gkhnakbs/gadynamicisland/benchmark/DeviceEnvironmentController.kt)): added `gestureTouchDragDismiss` (frame-aligned synthetic 1:1 dismiss → restore → expand → swipe-up collapse), isolated `com.gkhnakbs.gadynamicisland/` from `enabled_notification_listeners` during benchmarks (restored in `restore()`), and fixed `svc power stayon usb` → `svc power stayon true` (removing `svc power stayon false` so `stay_on_while_plugged_in` is preserved).

### Phase 3 vs Phase 4 — Final Installed APKs (`RFCW712V39X`, 10/10 Tests × 10 Iters, `Thermal Status: 0`, `120.0 Hz`, 0 Errors)

- **Environment:** `SM-S911B` (Android 17 / API 37), `120.0 Hz` locked (`mActiveRenderFrameRate=120.00001Hz`), `Thermal Status: 0`, battery `100%`, `30.2–33.4°C`, `AC powered: true`.
- **Runs:** Executed via `am instrument` on identical final Phase 4 APKs (solo `gestureTouchDragDismiss`, Batch A: 5 scenarios, Batch B: 4 scenarios). *(Note: running `am instrument` without `-e additionalTestOutputDir` reports `frameCount`, `cpuMs`, and `overrunMs` percentiles directly in `INSTRUMENTATION_STATUS` without emitting a raw `benchmarkData.json`; therefore exact `overrun > 0%` is omitted rather than estimated, and upper bounds implied by negative `ovP90`/`ovP95` are noted explicitly.)*

| Scenario | `cpuMs` p50 / p90 / p95 / p99 (P3 Avg → **P4**) | `overrunMs` p50 / p90 / p95 / p99 (P3 Avg → **P4**) | `ov > 0%` Bound | `frameCount` (P3 → **P4**) | Recomps (`host/cmp/med/tmr/spl`) | `a11yEvents` |
|---|---|---|---|---|---|---|
| `expandCollapseMorph` | `4.094 / 6.650 / 7.705 / 12.261` → **`4.265 / 6.642 / 7.588 / 11.914`** (**p90 PASS ≤8.25**) | `-1.264 / +1.084 / +4.094 / +18.978` → **`-1.240 / -0.494 / +0.777 / +18.347`** | **`< 10%`** (`ovP90 < 0`, **PASS ≤12.5%**) | `788.0` → `785.5` | **`12 / 0 / 4 / 0 / 0`** | `1` |
| `splitMergeDetach` | `4.516 / 5.967 / 6.799 / 12.182` → **`4.604 / 6.435 / 6.740 / 9.895`** (p99 **`-2.287 ms`**) | `-1.431 / -0.674 / +0.246 / +18.637` → **`-1.750 / -0.665 / -0.254 / +18.092`** | **`< 5%`** (`ovP95 < 0`) | `609.2` → `606.5` | `16 / 8 / 0 / 0 / 0` | `1` |
| `steadyExpandedMedia` | `3.583 / 6.497 / 6.890 / 7.746` → **`3.401 / 6.444 / 6.752 / 7.394`** (all percentiles better) | `-3.162 / +0.205 / +0.773 / +2.263` → **`-3.316 / -0.213 / +0.402 / +1.450`** | **`< 10%`** (`ovP90 < 0`) | `109.0` → `105.0` | **`0 / 0 / 0 / 0 / 0`** | **`0`** |
| `steadyExpandedTimer` | `4.371 / 7.438 / 7.680 / 8.127` → **`4.246 / 7.094 / 7.401 / 7.869`** (all percentiles better) | `-1.944 / +1.674 / +2.297 / +7.297` → **`-2.027 / +2.061 / +9.080 / +10.397`** | Not emitted (`ovP90 > 0`) | `32.5` → `31.0` | **`0 / 0 / 0 / 0 / 0`** | **`0`** |
| `interruptMidFlightMorph` | `4.606 / 7.521 / 9.395 / 15.337` → **`4.718 / 6.668 / 8.322 / 16.173`** (p90 **`-0.853 ms`**) | `-1.080 / +4.451 / +7.385 / +25.495` → **`-1.228 / -0.355 / +7.221 / +22.715`** | **`< 10%`** (`ovP90 < 0`) | `1563.0` → `1558.0` | `32 / 0 / 8 / 0 / 0` | `5–6` |
| `gestureTouchDragDismiss` | — → **`3.079 / 6.571 / 7.707 / 10.984`** (**10/10 PASS**) | — → **`-1.365 / -0.546 / +0.812 / +10.218`** | **`< 10%`** (`ovP90 < 0`) | — → `391.0` | **`5 / 1 / 1 / 0 / 0`** (**0 drag recomps**) | `3` |
| `idleAccessibilityBound` | `frames=0/0/0`, `cpuMs=0.00/10.00/20.00` | — | `0` frames | **`0`** | — | **`0 / 0`** |
| `idlePillVisibleBound` | `frames=0/0/0`, `cpuMs=0.00/10.00/10.00` | — | `0` frames | **`0`** | — | **`0 / 0`** |

- **`TabularDigitsCanvas.draw` trace cost (P3 Avg → P4 median):**
  - **Media (`steady_expanded_media`, 3.0s):** avg `0.144 → 0.169 ms` (min `0.129`, max `0.195`), count `26.0` (min `26.0`, max `28.0`), sum `3.753 → 4.402 ms` (`frameCount` median `104.0`, `cpu` `3.384 / 6.432 / 6.852 / 7.454 ms`, `ov` `-3.241 / -0.170 / +0.549 / +1.396 ms`).
  - **Timer (`steady_expanded_timer`, 3.0s):** avg `0.261 → 0.279 ms` (min `0.242`, max `0.305`), count `32.0` (min `32.0`, max `33.0`), sum `8.716 → 9.054 ms` (`frameCount` median `31.0`, `cpu` `4.365 / 7.218 / 7.443 / 8.109 ms`, `ov` `-2.087 / +3.085 / +9.851 / +10.764 ms`).
- **Root cause fixed during Phase 4 verification:**
  - `gestureTouchDragDismiss` initially timed out on `step3_expand` after Perfetto SQL showed `VRI[]@bd7a33d-Not drawing due to screen off` at `t = 1.919 s` (`AC powered: true, USB powered: false` caused `svc power stayon usb` to miss AC charging, allowing the 30 s screen timeout to fire). Fixed with `svc power stayon true` and removing `svc power stayon false` from `restore()`.
- **Unit tests & builds:** `:app:testDebugUnitTest` (`16` suites, `123` tests, `0` failures, `0` errors, incl. `Phase4GesturesHapticsAccessibilityTest`); `:app:assembleRelease`, `:app:assembleBenchmark`, and `:benchmark:assembleBenchmark` all green.
- **Git state:** Phase 4 changes are intentionally left **uncommitted** in the working tree awaiting user review before Phase 5.

---

## Phase 5 Results — Edge-Case & System-State Hardening

### Explicit 8-Item Edge-Case & System-State Behavior Matrix

| # | Dimension | Policy & Implementation | Primary Files |
|---|---|---|---|
| 1 | **Landscape & Inverted Portrait** | `ORIENTATION_LANDSCAPE`, `ROTATION_90`/`270`, and `ROTATION_180` (only when punch-hole moved to bottom: `!hasTopCutout && hasBottomCutout`) immediately force `ZERO_HIDDEN` + `Hidden`, clearing stale non-ringing `expandedId`. Portrait return refreshes `detectDisplayCutout` and window state **before** clearing `forceHiddenBySystem` to avoid stale cutout bounds. | `IslandSystemStatePolicy.kt`, `IslandAccessibilityService.kt`, `IslandEventOrchestrator.kt` |
| 2 | **Fullscreen Video / Immersive** | Zero-allocation `evaluateWindowFlags` checks missing top `TYPE_SYSTEM` status bar + full-height `TYPE_APPLICATION` (`width ≥ 80%`), ignoring PiP (`isInPictureInPictureMode`) and narrow popups. Hides Idle/Compact/Expanded/Ongoing call; **ringing `IncomingCall` breaks through**. | `IslandSystemStatePolicy.kt`, `IslandAccessibilityService.kt`, `IslandEventOrchestrator.kt` |
| 3 | **Lock Screen (`KeyguardManager`)** | Synced via `onServiceConnected`, `ACTION_SCREEN_ON`/`OFF`, `ACTION_USER_PRESENT`, and `TYPE_WINDOWS_CHANGED`. Hides Idle pill (protects Face Unlock ring), suppresses OTP (`copyableText != null`), Navigation, Delivery, and NotchShelf; allows `IncomingCall`, hardware alerts (`hw_*`/battery), `Media`, and `Timer`. Collapses non-ringing expanded cards on lock and blocks non-call tap-to-open behind Keyguard. | `IslandSystemStatePolicy.kt`, `IslandAccessibilityService.kt`, `IslandEventOrchestrator.kt`, `DynamicIslandHost.kt` |
| 4 | **IME Keyboard** | Detects `TYPE_INPUT_METHOD` windows `≥ 80 dp` (ignores smaller stubs). Edge-triggered `false → true` auto-collapses non-focusable (`!requiresKeyboardFocus`), non-ringing `Expanded` cards to `Compact` while keeping Compact OTP visible. | `IslandSystemStatePolicy.kt`, `IslandEventOrchestrator.kt` |
| 5 | **Notification Shade** | Full-screen `TYPE_SYSTEM` overlay (`top == 0`, `w ≥ 85%`, `h ≥ 40%`) gated with **`!isKeyguardLocked`** (disambiguates One UI Keyguard sharing the `NotificationShade` window). Hides normal states and ongoing calls; **ringing `IncomingCall` breaks through**. | `IslandSystemStatePolicy.kt`, `IslandAccessibilityService.kt`, `IslandEventOrchestrator.kt` |
| 6 | **Rotation / Display Changes** | `DisplayManager.DisplayListener` (default display only) caches `rotation`, `orientation`, `widthPx`, `heightPx`, and `densityDpi` to ignore Samsung LTPO refresh-rate/brightness churn. `IslandWindowController` fixes `layoutParams.x = userOffsetXInPx` in warmup & offset updates and tracks `lastMeasuredScreenWidthPx`/`lastMeasuredDensity`. | `IslandAccessibilityService.kt`, `IslandWindowController.kt` |
| 7 | **Rapid Successive Event Bursts** | `postTransientAlert` gates preemption by urgency (`hint_=0`, standard=`1`, OTP/hardware=`2`; equal urgency replaces cleanly preserving Charge-over-OTP spec). `dismissTransientAlertAfterDelay` uses target-scoped `compareAndSet`. `IslandNotificationListenerService` uses per-key `pendingByKey` latest-wins conflation (cleared on remove/evict/disconnect) and caps `signatureDebounceMap` at `256` keys (`!activeKeySlotMap.containsKey(it)`). `IslandMediaControllerManager` keeps a live `activeControllers` list and deduplicates timeline jitter `≤ 500 ms`. | `IslandSystemStatePolicy.kt`, `IslandEventOrchestrator.kt`, `IslandNotificationListenerService.kt`, `IslandMediaControllerManager.kt` |
| 8 | **Priority Arbitration** | Strict weight order (`CRITICAL_CALL > TRANSIENT_ALERT > NAVIGATION > TIMER > DELIVERY > MEDIA > SHELF`). New ringing calls clear stale non-call `expandedId`. Fixed Phase 4 `"Geç"` companion switcher bug via `companionExpandedOverPreemptor` (switching from expanded ongoing call / transient alert to a regular companion and back). Resets `isSplitSwapped` when `< 2` regular payloads remain. | `IslandEventOrchestrator.kt` |

### Root Causes Caught & Fixed During Phase 5 Hardware Verification
1. **`ConcurrentHashMap` contains semantics:** Kotlin compiler flagged `it !in activeKeySlotMap` (calls `containsValue` instead of `containsKey`) in `IslandNotificationListenerService.kt`; replaced with `!activeKeySlotMap.containsKey(it)`.
2. **Android 17 NLS benchmark isolation:** `settings put secure enabled_notification_listeners` did **not** unbind `IslandNotificationListenerService` inside `NotificationManagerService`, allowing it to re-bind mid-test and publish `updateMedia(null)` (causing `expandCollapseMorph` iter000 3000 ms timeout, `interruptMidFlightMorph` Cycle 1 `height=126`, and `steadyExpandedTimer` iter0..1 `host=1/3`). Switched `DeviceEnvironmentController.kt` to `cmd notification disallow_listener` / `allow_listener` (restoration confirmed in `dumpsys notification --noredact`).
3. **Samsung LTPO `onDisplayChanged` noise:** Added rotation/orientation/resolution/density cache guard inside `IslandAccessibilityService.displayListener` so refresh-rate/brightness changes never re-run geometry or window evaluation.
4. **Live S23 Notification Shade Verification (`RFCW712V39X`, Android 17 / API 37):**
   - Before shade: `Compact:Media` (`667×126`, `visibility=0`).
   - During shade (`cmd statusbar expand-notifications`; `TYPE_SYSTEM`, `Rect(0, 0 - 1080, 2340)`): **`Hidden` (`0×0`, `visibility=8`)**.
   - After shade (`cmd statusbar collapse`): **`Compact:Media` (`667×126`, `visibility=0`)**.

### Phase 4 vs Phase 5 — Final Installed APKs (`RFCW712V39X`, 11/11 Tests × 10 Iters, `Thermal Status: 0`, `120.0 Hz`, 0 Errors)

- **Environment:** `SM-S911B` (Android 17 / API 37), `120.0 Hz` locked (`mActiveRenderFrameRate=120.00001Hz`), `Thermal Status: 0`, battery `100%`, `AC powered: true`.
- **Runs:** Executed via `am instrument -e additionalTestOutputDir ...` across 3 batches on identical final Phase 5 APKs (`phase5_final_b1.json`, `phase5_final_b2.json`, `phase5_final_b3.json`) with exact `overrun > 0%` computed from raw `sampledMetrics.frameOverrunMs.runs`. `IslandNotificationListenerService` confirmed restored and bound after Batch 3.

| Scenario | `ov > 0%` (P5 Exact) | `cpuMs` p50 / p90 / p95 / p99 (P4 → **P5**) | `overrunMs` p50 / p90 / p95 / p99 (P4 → **P5**) | `frameCount` (P4 → **P5**) | Recomps (`host/cmp/med/tmr/spl`) | `a11yEvents` |
|---|---|---|---|---|---|---|
| `expandCollapseMorph` | **`10.25%`** (**PASS ≤12.5%**) | `4.265 / 6.642 / 7.588 / 11.914` → **`4.063 / 6.968 / 8.768 / 12.452`** (**p90 PASS ≤8.25**) | `-1.240 / -0.494 / +0.777 / +18.347` → **`-1.247 / +0.165 / +2.955 / +18.302`** | `785.5` → `788.0` | **`12 / 0 / 4 / 0 / 0`** | `1` |
| `splitMergeDetach` | **`3.10%`** | `4.604 / 6.435 / 6.740 / 9.895` → **`4.612 / 6.070 / 6.532 / 10.733`** (p90 **`-0.365 ms`**) | `-1.750 / -0.665 / -0.254 / +18.092` → **`-1.292 / -0.871 / -0.522 / +17.807`** | `606.5` → `606.5` | `16 / 8 / 0 / 0 / 0` | `1` |
| `steadyExpandedMedia` | **`8.22%`** | `3.401 / 6.444 / 6.752 / 7.394` → **`3.480 / 6.509 / 6.926 / 7.696`** | `-3.316 / -0.213 / +0.402 / +1.450` → **`-3.300 / -0.197 / +0.559 / +1.565`** | `105.0` → `105.0` | **`0 / 0 / 0 / 0 / 0`** | **`0`** |
| `steadyExpandedTimer` | `34.71%` *(614 MHz EAS)* | `4.246 / 7.094 / 7.401 / 7.869` → **`4.197 / 7.419 / 7.640 / 8.126`** | `-2.027 / +2.061 / +9.080 / +10.397` → **`-2.122 / +7.400 / +9.539 / +10.550`** | `31.0` → `31.0` | **`0 / 0 / 0 / 0 / 0`** | **`0`** |
| `interruptMidFlightMorph` | **`10.99%`** | `4.718 / 6.668 / 8.322 / 16.173` → **`4.584 / 7.032 / 9.499 / 14.833`** (p99 **`-1.340 ms`**) | `-1.228 / -0.355 / +7.221 / +22.715` → **`-1.129 / +0.570 / +7.423 / +20.915`** | `1558.0` → `1564.5` | `32 / 0 / 8 / 0 / 0` | `5–6` |
| `gestureTouchDragDismiss` | **`6.66%`** | `3.079 / 6.571 / 7.707 / 10.984` → **`2.724 / 6.477 / 7.834 / 11.280`** | `-1.365 / -0.546 / +0.812 / +10.218` → **`-2.994 / -0.676 / +0.956 / +10.346`** | `391.0` → `392.0` | **`5 / 1 / 1 / 0 / 0`** (**0 drag recomps**) | `3` |
| `rapidEventBurstArbitration` | **`7.85%`** (**10/10 PASS**) | — → **`2.614 / 4.534 / 9.625 / 13.374`** | — → **`-1.303 / -0.846 / +3.805 / +10.848`** | — → `98.0` | **`9 / 3 / 0 / 0 / 0`** | `2` |
| `idleAccessibilityBound` | **`0` frames** | `cpuMs`: `0.00 / 10.00 / 10.00` (`CLK_TCK=100`) | — | **`0` (`0/0/0`)** | — | **`0 / 0`** |
| `idlePillVisibleBound` | **`0` frames** | `cpuMs`: `0.00 / 0.00 / 10.00` (`CLK_TCK=100`) | — | **`0` (`0/0/0`)** | — | **`0 / 0`** |

- **`TabularDigitsCanvas.draw` trace cost (P4 → P5 median):**
  - **Media (`steady_expanded_media`, 3.0s):** avg `0.169 → 0.155 ms` (min `0.103`, max `0.200`), count `26.0` (min `26.0`, max `28.0`), sum `4.402 → 4.239 ms` (`frameCount` `106.0`, `ov>0=7.34%`, `cpu` `3.482/6.521/6.871/7.739 ms`, `ov` `-3.206/-0.252/+0.424/+1.533 ms`).
  - **Timer (`steady_expanded_timer`, 3.0s):** avg `0.279 → 0.275 ms` (min `0.242`, max `0.346`), count `32.0` (min `32.0`, max `33.0`), sum `9.054 → 8.912 ms` (`frameCount` `31.0`, `ov>0=28.43%`, `cpu` `4.303/7.288/7.590/7.850 ms`, `ov` `-2.212/+1.633/+8.215/+10.720 ms`).
- **Unit tests & builds:** `:app:testDebugUnitTest` (`17` suites, `131` tests, `0` failures, `0` errors, incl. `Phase5EdgeCasesAndSystemStateTest`); `:app:assembleRelease`, `:app:assembleBenchmark`, and `:benchmark:assembleBenchmark` all green.
- **Git state:** Phase 4 committed locally as `a015f91`. Phase 5 changes are intentionally left **uncommitted** in the working tree awaiting user review before Phase 6.

---

## Open Decisions — Resolved
Phase 3 locked `incomingBlurMaxDp = 0f` default. Phase 4 committed locally (`a015f91`). Phase 5 complete and verified (11/11 Macrobenchmark scenarios PASS, 131/131 unit tests PASS, live S23 Notification Shade verified); **waiting for user review before committing and starting Phase 6 (visual polish & final release benchmark)**.
