# Turnix Compose design system

## Palette

| Role | Dark | Light |
| --- | --- | --- |
| Background | #171426 | #EEEAF7 |
| Surface | #252039 | #F8F5FF |
| Raised surface | #302943 | #FFFFFF |
| Main text | #F5F2FF | #252039 |
| Supporting text | #BDB6D3 | #625B76 |
| Violet accent | #A991F7 | #7041CC |
| Teal accent | #80E7CE | #126F62 |
| Reward ink | #FFD66B | #865800 |

The lighter theme uses deeper teal and gold ink so the accents remain readable on soft tinted cards. Settings starts in System appearance and stores a device-local Light or Dark override.

System typography uses 14/20sp for body copy and 16/23sp for larger copy. Small symbols and badges generally use 10–12dp corners, controls use 14–18dp, standard cards use 20dp, and featured cards use 24–26dp. Controls retain Compose semantics, ripple and selected states.

## Surfaces in use

- `raised` provides a modest upper-left light edge and lower lip for controls, navigation, and rows. `recessed` puts the dark edge at the upper left for trays, game boards, and selectable tracks. `clay` uses a taller lip and a broader highlight on featured cards and pieces. Each uses cached drawing instructions, without blur or raster shadows.
- `SoftButton`, `SoftField`, `SoftSegments`, `SoftProgress` and `SoftDialog` supply control variants. Existing Material switches and icon buttons use the same palette. The navigation bar and drawer retain their own layout and apply shared surfaces.
- `SoftEmpty`, `SoftError` and `SkeletonScreen` are used beside the existing feature state and retry actions. Skeletons keep a single shared shimmer, read during drawing. The system motion preference and foreground state control the shimmer.
- Game cards reuse existing art. Game interaction retains the existing validation, input mapping, and move animation. Pending and unsuccessful rewards do not trigger a coin animation.
- Drawer motion uses the existing 130 ms entrance and 115 ms exit with the prepared drawer composition. Page entrance fades the current content over 125 ms. The page switch itself remains immediate.

## Device captures and measurements

The configured ADB executable returned an empty device list. No AVD was configured. The screenshot gallery currently shows pending captures rather than substituting mockups or files from the old design pack.

Place unedited device captures under `screenshots/{before,after}/{dark,light}/<screen-id>.png`. IDs come from `inventory.js`. Capture only the test account's UI, and keep captures with personal information in the local review directory.

For comparisons, capture the same device and theme before and after, run the same tap sequence in each version, and record the build, display refresh rate, and animation setting. Use the existing SidebarPerformanceTest for app callback timing and Android FrameTimeline for presented frames and missed deadlines. A callback or successful build alone does not establish tap-to-visible latency.
