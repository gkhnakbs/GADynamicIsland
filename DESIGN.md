\---

name: Obsidian Island System

colors:

&#x20; surface: '#131315'

&#x20; surface-dim: '#131315'

&#x20; surface-bright: '#39393b'

&#x20; surface-container-lowest: '#0e0e10'

&#x20; surface-container-low: '#1c1b1d'

&#x20; surface-container: '#201f21'

&#x20; surface-container-high: '#2a2a2c'

&#x20; surface-container-highest: '#353437'

&#x20; on-surface: '#e5e1e4'

&#x20; on-surface-variant: '#b9cbbd'

&#x20; inverse-surface: '#e5e1e4'

&#x20; inverse-on-surface: '#313032'

&#x20; outline: '#849588'

&#x20; outline-variant: '#3b4a40'

&#x20; surface-tint: '#00e293'

&#x20; primary: '#cdffde'

&#x20; on-primary: '#003921'

&#x20; primary-container: '#00f5a0'

&#x20; on-primary-container: '#006b43'

&#x20; inverse-primary: '#006c44'

&#x20; secondary: '#a5e7ff'

&#x20; on-secondary: '#003543'

&#x20; secondary-container: '#00d2ff'

&#x20; on-secondary-container: '#00566a'

&#x20; tertiary: '#fff1e4'

&#x20; on-tertiary: '#452b00'

&#x20; tertiary-container: '#ffcf91'

&#x20; on-tertiary-container: '#815400'

&#x20; error: '#ffb4ab'

&#x20; on-error: '#690005'

&#x20; error-container: '#93000a'

&#x20; on-error-container: '#ffdad6'

&#x20; primary-fixed: '#50ffaf'

&#x20; primary-fixed-dim: '#00e293'

&#x20; on-primary-fixed: '#002111'

&#x20; on-primary-fixed-variant: '#005232'

&#x20; secondary-fixed: '#b6ebff'

&#x20; secondary-fixed-dim: '#47d6ff'

&#x20; on-secondary-fixed: '#001f28'

&#x20; on-secondary-fixed-variant: '#004e60'

&#x20; tertiary-fixed: '#ffddb4'

&#x20; tertiary-fixed-dim: '#ffb955'

&#x20; on-tertiary-fixed: '#291800'

&#x20; on-tertiary-fixed-variant: '#633f00'

&#x20; background: '#131315'

&#x20; on-background: '#e5e1e4'

&#x20; surface-variant: '#353437'

typography:

&#x20; headline-lg:

&#x20;   fontFamily: Geist

&#x20;   fontSize: 22px

&#x20;   fontWeight: '600'

&#x20;   lineHeight: 28px

&#x20;   letterSpacing: -0.02em

&#x20; headline-md:

&#x20;   fontFamily: Geist

&#x20;   fontSize: 18px

&#x20;   fontWeight: '600'

&#x20;   lineHeight: 24px

&#x20;   letterSpacing: -0.015em

&#x20; headline-sm:

&#x20;   fontFamily: Geist

&#x20;   fontSize: 15px

&#x20;   fontWeight: '600'

&#x20;   lineHeight: 20px

&#x20;   letterSpacing: -0.01em

&#x20; body-lg:

&#x20;   fontFamily: Geist

&#x20;   fontSize: 15px

&#x20;   fontWeight: '400'

&#x20;   lineHeight: 20px

&#x20;   letterSpacing: '0'

&#x20; body-md:

&#x20;   fontFamily: Geist

&#x20;   fontSize: 13px

&#x20;   fontWeight: '400'

&#x20;   lineHeight: 18px

&#x20;   letterSpacing: '0'

&#x20; body-sm:

&#x20;   fontFamily: Geist

&#x20;   fontSize: 11px

&#x20;   fontWeight: '400'

&#x20;   lineHeight: 14px

&#x20;   letterSpacing: 0.01em

&#x20; label-lg:

&#x20;   fontFamily: Geist

&#x20;   fontSize: 13px

&#x20;   fontWeight: '500'

&#x20;   lineHeight: 16px

&#x20;   letterSpacing: 0.01em

&#x20; label-md:

&#x20;   fontFamily: Geist

&#x20;   fontSize: 11px

&#x20;   fontWeight: '600'

&#x20;   lineHeight: 14px

&#x20;   letterSpacing: 0.02em

&#x20; label-sm:

&#x20;   fontFamily: Geist

&#x20;   fontSize: 9px

&#x20;   fontWeight: '700'

&#x20;   lineHeight: 12px

&#x20;   letterSpacing: 0.04em

rounded:

&#x20; sm: 0.5rem

&#x20; DEFAULT: 1rem

&#x20; md: 1.5rem

&#x20; lg: 2rem

&#x20; xl: 3rem

&#x20; full: 9999px

spacing:

&#x20; gutter: 0.5rem

&#x20; margin: 0.75rem

&#x20; space-xs: 0.25rem

&#x20; space-sm: 0.5rem

&#x20; space-md: 0.75rem

&#x20; space-lg: 1rem

&#x20; space-xl: 1.25rem

\---



\## Brand \& Style



This design system establishes a high-performance system-level overlay language specifically engineered for modern OLED mobile displays. Merging the dynamic fluid morphing of iOS Dynamic Island with the expressive contextual feedback of Material You, the aesthetic focuses on ultra-dense glanceability, surgical edge precision, and seamless hardware-to-software continuity.



\### Core Visual Principles

\- \*\*Hardware Harmonization:\*\* Deep pitch black (`#000000`) anchors directly over physical punch-hole cutouts, dissolving the boundary between camera glass and display pixels.

\- \*\*Micro-Machined Depth:\*\* Surfaces reject diffuse drop shadows in favor of ultra-fine sub-pixel gradient borders, mimicking precision milled matte glass with internal ambient luminance.

\- \*\*Glanceable Kinetic States:\*\* Instant visual triage via radiant, calibrated status accents set against ink-black canvases. Information priority dictates footprint, scaling from compact pill anchors to expansive interactive heads-up cards.

\- \*\*Fluid Morphometry:\*\* Shapes prioritize seamless squircle geometry (`corner-smoothing: 100%`) ensuring natural transitions between resting cutouts and expanded multi-app controllers.



\## Colors



The palette is tuned specifically for emissive OLED screens to eliminate power draw on inactive pixels while maintaining stark contrast under direct sunlight.



\### Color Tiers

\- \*\*Void Base (`#000000`):\*\* Pitch black foundation reserved strictly for punch-hole masking, camera cutouts, and edge-blending base surfaces.

\- \*\*Elevated Canvas (`#0A0A0C`):\*\* The primary container fill for active pills and expanded cards, providing a distinct separation from `#000000` system backgrounds without washing out deep blacks.

\- \*\*Elevated Sub-Surface (`#141418`):\*\* Internal chips, segmented buttons, and scrubbing tracks nested within the primary island.

\- \*\*Subtle Surface Strokes:\*\* Linear border gradient running from top-left (`#2A2A2E`) to bottom-right (`#121214`) giving tactile, light-catching physical edges to floating elements.

\- \*\*Functional Status Accents:\*\*

&#x20; - \*\*Active / Connected (`#00F5A0`):\*\* Radiant Emerald for micro-mic indicators, calls, charging pings, and secure authentication tokens.

&#x20; - \*\*In-Progress / Transit (`#00D2FF`):\*\* Electric Cyan for navigational turns, media scrub points, and Bluetooth streaming indicators.

&#x20; - \*\*Cautionary / Pending (`#FFB340`):\*\* Bright Amber for timers, battery warnings (<20%), and sensor privacy warnings.

&#x20; - \*\*Critical / Alert (`#FF4757`):\*\* Vivid Coral Red for immediate disconnection, critical recording, and stop timers.

\- \*\*Typography \& Monochrome Scales:\*\*

&#x20; - \*\*Primary Text:\*\* `#FFFFFF` (100% opacity, crisp glanceability)

&#x20; - \*\*Secondary Text:\*\* `#A1A1AA` (Zinc 400, structural clarity)

&#x20; - \*\*Tertiary Text / Inactive Icons:\*\* `#52525B` (Zinc 600)



\## Typography



Typography relies on `Geist` to combine clean geometric precision with high-density tabular numerical legibility required for timers, audio durations, and status telemetry.



\### Typographic Rules

\- \*\*Tabular Figures Enabled:\*\* All time indicators, step counts, and telemetry text must utilize `font-variant-numeric: tabular-nums` to prevent horizontal jitter during real-time layout updates.

\- \*\*Optical Compactness:\*\* Because Island real estate is at a premium, labels under 12px utilize semi-bold to bold weights (`600`–`700`) with tracked uppercase characters (`letter-spacing: 0.04em`) to maintain crisp readability on dense pixel grids.

\- \*\*Truncation Standards:\*\* Any title exceeding island width boundaries terminates with single-line strict truncation (`text-overflow: ellipsis`) and never wraps unless in full card presentation mode.



\## Layout \& Spacing



Layout geometry follows Android status-bar dynamic inset parameters. It operates under a contextual morphological layout model spanning 3 core dynamic states:



\### Dynamic Expansion Modes

1\. \*\*Compact Resting / Pill:\*\* Anchored around screen punch-hole cutouts (centered or offset corner depending on target device hardware definition). Height fixed at `36px` to `40px`, horizontal auto-padding based on trailing badges.

2\. \*\*Minimal Dual:\*\* Spans two islands when two simultaneous background services run (e.g., Audio playback + Navigation turn). Major pill left/center; minor detached circular bubble right (`36px x 36px`).

3\. \*\*Expanded Heads-Up Card:\*\* Triggered via long-press or direct priority alert. Expands to maximum width of `calc(100vw - 1.5rem)`, max height `180px`, presenting scrubbers, action buttons, or route previews.



\### Spacing Metrics

\- Component interior padding enforces micro-density: `space-xs` (4px) for micro-gap pill icons, `space-sm` (8px) for control cluster padding, and `space-md` (12px) for expanded perimeter margins.



\## Elevation \& Depth



To maximize pure black OLED power efficiency and create a stark edge boundary, this design system completely eliminates wide ambient drop shadows in standard pill forms.



\### Edge Definition \& Elevation Hierarchy

\- \*\*Level 0 (Punch Hole Inset):\*\* `#000000` absolute matte void. Seamlessly conceals physical optical sensors.

\- \*\*Level 1 (Compact Overlay):\*\* `#0A0A0C` background with an internal micro-stroke (`box-shadow: inset 0 0 0 1px rgba(255, 255, 255, 0.08)` or a directional border gradient from `#2A2A2E` down to `#121214`). This creates the illusion of floating directly on the glass surface without back-light bleed.

\- \*\*Level 2 (Expanded Island Card):\*\* `#0E0E12` with subtle directional drop shadow (`0 12px 32px -4px rgba(0, 0, 0, 0.85)` and `0 2px 6px rgba(0, 0, 0, 0.5)`) plus a top-lit 1px gradient rim border (`linear-gradient(180deg, rgba(255, 255, 255, 0.15) 0%, rgba(255, 255, 255, 0.02) 100%)`).

\- \*\*Surface Luminance Glow:\*\* Active states (e.g., active mic/call) can cast a restrained colored micro-glow along the outer boundary: `box-shadow: 0 0 12px -2px rgba(0, 245, 160, 0.25)`.



\## Shapes



The geometric identity relies entirely on continuous superellipses (squircles) and pure capsule pills to align with physical hardware display corners and device cutouts.



\### Squircle Radii Strategy

\- \*\*Compact Island Shell:\*\* True capsule (`border-radius: 9999px`) maintaining perfect circular end caps during default state animations.

\- \*\*Expanded Island Card:\*\* Continuous curvature squircle radius (`32px` on mobile displays) calibrated to match the inner corner curvature of modern flagship display corners.

\- \*\*Internal Sub-Elements (Media artwork, toggles):\*\* Soft pill or scaled squircle geometry (`border-radius: 12px` to `16px`). Small badges and live dot pills use absolute capsules (`9999px`).



\## Components



\### 1. Pill Shell (The Island Base)

\- \*\*Compact:\*\* Height `38px`, min-width `120px`. Background `#0A0A0C`, 1px dual-tone gradient border (`#2A2A2E` to `#121214`). Inner content padding: `4px 10px`.

\- \*\*Expanded:\*\* Height dynamic (up to `180px`), width `calc(100vw - 24px)`. Background `#0A0A0C`. Continuous smooth squircle corners (`32px`).



\### 2. Live Audio \& Visualizer Bars

\- 4-bar equalizer indicator with variable heights (`4px` to `16px`), `2.5px` bar width, `2px` rounded ends.

\- Tinted in `#00F5A0` (Active Streaming) or `#00D2FF` (Local Playback). Animated via hardware-accelerated transforms.



\### 3. Action Buttons \& Controls

\- \*\*Micro Circular Actions (Compact):\*\* `28px x 28px` hit target, background `#141418`, border `1px solid rgba(255,255,255,0.06)`, icon color `#FFFFFF`.

\- \*\*Primary Pill Action (Expanded):\*\* Height `36px`, rounded `9999px`, background `#FFFFFF`, text `#0A0A0C` with `label-md` bold styling. Micro-feedback ripple tint in `#000000/10`.



\### 4. Status Chips \& Telemetry Badges

\- Ultra-compact chip embedded within notifications. Height `20px`, padding `0 6px`, background `rgba(255, 255, 255, 0.06)`.

\- Live telemetry indicator: `6px` circular dot with status color ping (`#00F5A0`, `#FF4757`, or `#FFB340`) placed adjacent to label-sm text.



\### 5. Progress \& Scrubbing Sliders

\- Continuous rail: Height `4px`, background `#222228`, border-radius `2px`.

\- Active fill: Solid accent (`#00D2FF` or `#00F5A0`) with an optional `8px` glowing scrubber head appearing only during user drag interaction.



\### 6. Dynamic Call \& Voice Strip

\- Left: Caller avatar (`24px` circle in compact, `44px` squircle in expanded) with an overlay emerald badge.

\- Center: Caller name (`label-lg`) and duration timer (`tabular-nums`, `#A1A1AA`).

\- Right: Dual interactive end/mute pill buttons (`#FF4757` coral red for disconnect, `#141418` for mute).

