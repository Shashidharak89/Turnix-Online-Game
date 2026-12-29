# Turnix Compose design system

## Palette

| Role | Dark | Light |
| --- | --- | --- |
| Background | #101827 | #EDF3FC |
| Surface | #1C293C | #F8FBFF |
| Raised surface | #25364D | #E8F1FF |
| Main text | #F1F6FF | #142344 |
| Supporting text | #A9B9D0 | #526581 |
| Blue accent | #83C4FA | #245BB1 |
| Teal accent | #69DFC5 | #0B6D63 |
| Reward ink | #FFD166 | #825700 |

Fresh installs use Light. The Settings selector offers Light, Dark and System and stores explicit choices locally. Plus Jakarta Sans uses one bundled variable font file, with weights 400–800 and system fallback for characters outside its coverage.

## Surfaces in use

- `raised` provides a modest upper-left light edge and lower lip for controls, navigation, and rows. `recessed` puts the dark edge at the upper left for trays, game boards, and selectable tracks. `clay` and `floating` use a 3dp sidewall, upper-left highlight, separate contact shadow and wider ambient falloff. Featured shadows use a shared 2.5 KB nine-patch texture that combines the wide ambient falloff and the closer contact shadow. Compact controls use cached rounded rectangles. The backdrop uses static ice and mint gradients with faint perspective lines.
- `SoftButton`, `SoftField`, `SoftSegments`, `SoftProgress` and `SoftDialog` supply control variants. Existing Material switches and icon buttons use the same palette. The navigation bar and drawer retain their own layout and apply shared surfaces.
- `SoftEmpty`, `SoftError` and `SkeletonScreen` are used beside the existing feature state and retry actions. Skeletons keep a single shared shimmer, read during drawing. The system motion preference and foreground state control the shimmer.
- Game cards use pre-rendered transparent WebP sprites. Artwork decodes on a background dispatcher and is shared between the dashboard, mode selection and appropriate feature pages within a bounded memory cache. Game interaction retains the existing validation, input mapping, and move animation. Pending and unsuccessful rewards do not trigger a coin animation.
- Drawer motion uses the existing 130 ms entrance and 115 ms exit with the prepared drawer composition. Pages switch directly, with stable keys in the dashboard’s lazy rows. Press offsets are read in the graphics layer.

## Device captures and measurements

The review uses the connected RMX3085 phone. The baseline is the installed Neumorphism and Claymorphism build. The gallery shows actual captures where present and marks missing views as pending. The tests preserve the signed-in account and registered App Check setup.

Place unedited device captures under `screenshots/{before,after}/{dark,light}/<screen-id>.png`. IDs come from `inventory.js`. Capture only the test account's UI, and keep captures with personal information in the local review directory.

For comparisons, capture the same device and theme before and after, run the same tap sequence in each version, and record the build, display refresh rate, and animation setting. Use the existing SidebarPerformanceTest for app callback timing and Android FrameTimeline for presented frames and missed deadlines. A callback or successful build alone does not establish tap-to-visible latency.
