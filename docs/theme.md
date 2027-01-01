# AgentLAN theme tokens (v1.0 record)

Status: **v1.0 record, superseded for v1.1 and v1.2.** This document is the
token specification that was implemented and verified for AgentLAN **v1.0**.
The current app uses the **v1.1** palette defined in
[`v1.1-interaction-spec.md`](v1.1-interaction-spec.md) section 2, which
replaces the green light page and mint/deep-green text roles with the exact
dual-mode palette: light page `#FFFFFF` with neutral near-white surfaces
(`#F8F9FA`, `#F1F3F4`), dark page `#000000` with neutral surfaces (`#121214`,
`#1E1F22`), Body `#202124`/`#E8EAED`, Accent `#1967D2`/`#8AB4F8`, Success
`#188038`/`#81C995`, Error `#C5221F`/`#F28B82`, Subtle `#3C4043`/`#BDC1C6`,
Muted `#80868B` in both modes, a neutral user bubble (`#E8EAED`/`#2A2B2E`) and
the five code token colours. **v1.2** keeps every v1.1 token, surface and the
launcher icon, and changes which roles a few elements use: assistant prose
moves from Success to Body, delivery ticks use Subtle/Success/Error inside the
user bubble, and the Work details header is Accent only while live running and
neutral Subtle otherwise. Section 7 records those current mappings and the
measured values; the v1.1 palette remains the token source of truth. The
v1.1/v1.2 implementation is in the same `Theme.kt`/`ThemeTest.kt`/
`ThemeContentColorTest` and was verified on the ASUS Android 15 testing phone
(see [verification/README.md](verification/README.md)). The token tables and
contrast numbers below are kept as the v1.0 release record; do not use them
for new work.

The design stays interaction-first and minimal: only colour tokens change.
Layout, typography, shapes, spacing, touch targets, elevation and component
structure stay as they are. No gradients, shadows, decorative borders or
additional surfaces are added.

## 1. User feedback and the resulting decisions

User feedback: in dark mode the pure black background is good, but the other
colours are bad, especially the text. Using the light-mode background
`#c8e3ce` for dark-mode text/accent was suggested, or otherwise making the dark
colours a bit brighter. Keep the light-mode page background `#c8e3ce`.

| Decision | Result |
| --- | --- |
| Dark page background | Stays pure black `#000000`. |
| Light page background | Stays `#c8e3ce`. |
| Dark primary text, `onBackground`, `onSurface` | The suggested light-mode background colour `#c8e3ce`. Contrast on black is 15.33:1 (AAA). |
| Dark primary accent and action | `#c8e3ce` as well, per the feedback. Filled actions use near-black text `#00210f` on it (12.52:1). |
| Dark secondary text | Brighter than before, `#b7d4c1` (old `#b6c9bc`), 13.20:1 on black and 10.93:1 on chips. |
| Dark accent/containers | Brighter, greener containers (`#234f3b`), brighter labels (`#dcf2e2`), explicit error/success/warning colours. |
| Light mode | Keeps the existing page, surface, text, deep-green accent and error tokens. Fixes the two borderline light tokens (outline and secondary) and fills in every missing Material 3 role. |
| Material 3 baseline leak | Define every `ColorScheme` role in both modes. Unspecified roles currently fall back to Material's purple-grey baseline palette. |
| Disabled text | Replace alpha-based text with explicit, AA-compliant disabled tokens. |

## 2. Current state and defects found

Inspected files: `app/src/main/kotlin/dev/agentlan/mobile/ui/theme/Theme.kt`,
`app/src/test/kotlin/dev/agentlan/mobile/ui/theme/ThemeTest.kt`, the Compose
screens under `app/src/main/kotlin/dev/agentlan/mobile/ui/`, and the launch
themes under `app/src/main/res/values/`.

1. **Dark text and accent were dim or awkward, not failing numeric contrast.**
   The old dark accent `#2fa26c` is 6.51:1 on black and 5.38:1 on the chip
   surface `#141c17`; the filled-button label `#00210f` on it is 5.31:1. This
   is legible but weak for the app's main interactive colour, and the old body
   text `#e8f2ec` is a cold near-white rather than the requested mint.
2. **Material 3 roles were left undefined and leaked the baseline palette.**
   `darkColorScheme(...)` and `lightColorScheme(...)` in `Theme.kt` only set
   some roles. `surfaceContainer*`, `surfaceBright`, `surfaceDim`,
   `tertiary*`, `inverse*`, `surfaceTint` and `scrim` keep Material 3 baseline
   values, which are purple-grey rather than AgentLAN green. In Material 3
   1.3.2 a filled `Card` defaults to `surfaceContainerHighest`, an elevated
   card and a modal bottom sheet default to `surfaceContainerLow`, an
   `AlertDialog` defaults to `surfaceContainerHigh`, and a `DropdownMenu`
   defaults to `surfaceContainer`. A dark device screenshot from the
   pre-polish verification run contains the baseline `surfaceContainerLow`
   value `#1d1b20` alongside the AgentLAN colours. This is the likely cause of
   the "other colours are bad" part of the feedback. The
   same leak exists in light mode (baseline values are lavender-ish white).
3. **Disabled text used alpha.** `PickerChip` in
   `ui/chat/ChatContent.kt` renders a disabled label as
   `onSurfaceVariant.copy(alpha = 0.55f)`. The blended dark colour is `#6d7b72`
   on `#141c17`, 3.91:1, which fails AA. The blended light colour is `#86988b`
   on `#DCEDE0`, 2.51:1, which also fails AA.
4. **Light outline was borderline for non-text contrast.** Old `#6b8372` on
   `#c8e3ce` is exactly 3.00:1 and 3.84:1 on `#f2f9f3`. A border needs a
   reliable margin above 3:1.
5. **Light secondary failed AA if used as text on the page.** Old `#496b57` on
   `#c8e3ce` is 4.35:1. It is not currently used directly in the UI, but it is
   a defined text token and must meet AA.
6. **Documentation conflict.** `docs/product-brief.md` section 13 and its
   summary table describe the dark theme as "pure black + deep green". With
   this spec the dark accent/text is mint `#c8e3ce`. The release documentation
   task must update that wording to "pure black + mint `#c8e3ce`".

## 3. Design rules

- **Dark:** pure black page, one mint `#c8e3ce` for primary text and primary
  actions, muted mint `#b7d4c1` for secondary text, slightly lifted
  green-tinted surfaces for cards and chips. Error, success and warning are
  the only strongly saturated semantic colours.
- **Light:** `#c8e3ce` page, near-white `#f2f9f3` cards, `#DCEDE0` chips and
  code blocks, `#0e1f14` primary text and deep green `#0b5d3b` for actions.
- **Hierarchy is carried by brightness and surfaces, not by extra decoration.**
  Cards stay flat and close to the page colour; borders are thin and only
  as strong as the 3:1 non-text requirement needs.
- **Never use alpha to fade text.** Use the explicit `disabledText` token.
  Alpha is acceptable only for decorative shapes and ripple/pressed state
  overlays controlled by Material 3.
- **Every `ColorScheme` role is set explicitly** so no Material baseline colour
  can appear.

## 4. Colour tokens

### 4.1 Anchors

| Token | Light | Dark | Rule |
| --- | --- | --- | --- |
| `background` | `#C8E3CE` | `#000000` | Fixed by user requirement. |
| `surface` | `#F2F9F3` | `#0B100D` | Cards, composer, sheets. |
| `surfaceVariant` | `#DCEDE0` | `#141C17` | Chips, code blocks, quote/tool/thinking cards, notices. |

### 4.2 Material 3 `ColorScheme` mapping

The names in the AgentLAN column are the existing `AgentLanPalette` entries or
new entries that should be added there. "changed" marks a new hex value
relative to the current implementation.

| Material 3 role | AgentLAN palette token | Light | Dark | Change |
| --- | --- | --- | --- | --- |
| `background` | `LightBackground` / `DarkBackground` | `#C8E3CE` | `#000000` | unchanged |
| `surface` | `LightSurface` / `DarkSurface` | `#F2F9F3` | `#0B100D` | unchanged |
| `surfaceVariant` | `LightSurfaceVariant` / `DarkSurfaceVariant` | `#DCEDE0` | `#141C17` | unchanged |
| `surfaceContainerLowest` | new | `#FFFFFF` | `#000000` | new |
| `surfaceContainerLow` | new | `#F8FCF9` | `#080D0A` | new |
| `surfaceContainer` | new | `#F2F9F3` | `#0B100D` | new |
| `surfaceContainerHigh` | new | `#E9F4EB` | `#101813` | new |
| `surfaceContainerHighest` | new | `#DCEDE0` | `#141C17` | new |
| `surfaceBright` | new | `#FFFFFF` | `#1C2A22` | new |
| `surfaceDim` | new | `#D4E8DA` | `#000000` | new |
| `onBackground` | `LightOnBackground` / `DarkOnBackground` | `#0E1F14` | `#C8E3CE` | dark changed |
| `onSurface` | same token as `onBackground` | `#0E1F14` | `#C8E3CE` | dark changed |
| `onSurfaceVariant` | `LightOnSurfaceVariant` / `DarkOnSurfaceVariant` | `#3F5246` | `#B7D4C1` | dark changed |
| `primary` | `DeepGreen` / `DarkAccent` | `#0B5D3B` | `#C8E3CE` | dark changed |
| `onPrimary` | inline | `#FFFFFF` | `#00210F` | unchanged |
| `primaryContainer` | `DeepGreenContainer` / `DarkAccentContainer` | `#B7E4C7` | `#234F3B` | dark changed |
| `onPrimaryContainer` | inline | `#00210F` | `#DCF2E2` | dark changed |
| `secondary` | `LightSecondary` / `DarkSecondary` | `#41614C` | `#9AD6B3` | both changed |
| `onSecondary` | inline | `#FFFFFF` | `#062015` | dark changed |
| `secondaryContainer` | inline | `#CBEAD6` | `#1F4D35` | unchanged |
| `onSecondaryContainer` | inline | `#062015` | `#CBEAD6` | unchanged |
| `tertiary` | same as `secondary` | `#41614C` | `#9AD6B3` | new (was baseline purple) |
| `onTertiary` | same as `onSecondary` | `#FFFFFF` | `#062015` | new |
| `tertiaryContainer` | same as `secondaryContainer` | `#CBEAD6` | `#1F4D35` | new |
| `onTertiaryContainer` | same as `onSecondaryContainer` | `#062015` | `#CBEAD6` | new |
| `error` | `LightError` / `DarkError` | `#B3261E` | `#FFB4AB` | unchanged |
| `onError` | inline | `#FFFFFF` | `#690005` | unchanged |
| `errorContainer` | inline | `#F9DEDC` | `#93000A` | unchanged |
| `onErrorContainer` | inline | `#410E0B` | `#FFDAD6` | unchanged |
| `outline` | `LightOutline` / `DarkOutline` | `#54705C` | `#638574` | both changed |
| `outlineVariant` | inline | `#B6CDBB` | `#2A382F` | dark changed |
| `inverseSurface` | inline | `#0E1F14` | `#C8E3CE` | new |
| `inverseOnSurface` | inline | `#C8E3CE` | `#07150E` | new |
| `inversePrimary` | inline | `#B7E4C7` | `#0B5D3B` | new |
| `surfaceTint` | `DeepGreen` / `DarkAccent` | `#0B5D3B` | `#C8E3CE` | explicit |
| `scrim` | inline | `#000000` | `#000000` | explicit |

### 4.3 Extra AgentLAN tokens (not Material 3 `ColorScheme` roles)

Material 3 has no success, warning or explicit disabled-text slots. Define these
as an `AgentLanExtraColors` value exposed through a `CompositionLocal` (see
section 5.1). They are required by this spec and must not be replaced with
ad-hoc colours in screens.

| Token | Light | Dark | Intended use |
| --- | --- | --- | --- |
| `disabledText` | `#4F6356` | `#90AE9A` | Disabled labels, placeholders and chip text. |
| `disabledContainer` | `#D6E5DA` | `#1B241E` | Container behind disabled text actions. |
| `disabledOutline` | `#93AB9B` | `#3A473F` | Disabled control borders. |
| `success` | `#176B3F` | `#86E3AC` | Connected / completed status text and icons. |
| `onSuccess` | `#FFFFFF` | `#00250F` | Text or icons on a `success` fill. |
| `successContainer` | `#C7F0D2` | `#0E3D24` | Positive status card or banner. |
| `onSuccessContainer` | `#00250F` | `#C4F5D4` | Text on a positive status card or banner. |
| `warning` | `#7A4A00` | `#FFD08A` | Warning status text and icons. |
| `onWarning` | `#FFFFFF` | `#3D2700` | Text or icons on a `warning` fill. |
| `warningContainer` | `#FFE2B0` | `#4A3000` | Warning card or banner. |
| `onWarningContainer` | `#3B2600` | `#FFE2B0` | Text on a warning card or banner. |

Contrast for these tokens against intended backgrounds:

| Token pair | Light | Dark | Minimum |
| --- | --- | --- | --- |
| `disabledText` on the worst neutral surface (`background` light, `surfaceBright` dark) | 4.72 | 6.20 | 4.5 |
| `disabledText` on `disabledContainer` | 4.95 | 6.61 | 4.5 |
| `success` on the worst neutral surface | 4.78 | 9.69 | 4.5 |
| `onSuccess` on `success` | 6.54 | 10.69 | 4.5 |
| `onSuccessContainer` on `successContainer` | 13.23 | 10.14 | 4.5 |
| `warning` on the worst neutral surface | 5.46 | 10.43 | 4.5 |
| `onWarning` on `warning` | 7.48 | 9.84 | 4.5 |
| `onWarningContainer` on `warningContainer` | 11.45 | 9.78 | 4.5 |
| `error` on the worst neutral surface | 4.77 | 8.81 | 4.5 |
| `onError` on `error` | 6.54 | 7.72 | 4.5 |
| `onErrorContainer` on `errorContainer` | 12.77 | 7.24 | 4.5 |

### 4.4 Existing screens and components: token mapping

| UI element (current code location) | Light | Dark | Notes |
| --- | --- | --- | --- |
| Page background (`MainActivity`, `AppRoot`, `ChatContent`, `ChatListContent`, `WorkspacePickerContent`, `SettingsContent`, `ConnectScreen`) | `background` | `background` | No change to layout. |
| Cards and composer (`ChatContent` composer `Surface`, `ChatListScreen`, `SettingsContent`, dialogs, sheets) | `surface` / `onSurface` | `surface` / `onSurface` | Use `surface` for explicit cards; M3 sheet/dialog/menu roles are now defined in section 4.2. |
| `PickerChip` label (`ChatContent.kt` `PickerChip`) | `onSurfaceVariant` on `surfaceVariant` | `onSurfaceVariant` on `surfaceVariant` | Disabled label must switch from `copy(alpha=0.55f)` to `ExtraColors.disabledText`. |
| `AttachmentChip`, notice cards, offline/auth banners, thinking/tool/quote cards (`ChatContent`, `ChatListContent`, `MarkdownView`) | `surfaceVariant` with `onSurfaceVariant` or `onSurface` | `surfaceVariant` with `onSurfaceVariant` or `onSurface` | Keep existing role choices. Error text inside stays `error`. |
| Connection chip (`ChatListContent.kt` `connection-chip`) | `surface` with `onSurface` label | `surface` with `onSurface` label | No border added. |
| User message bubble (`ChatContent.kt` `UserRow`) | `primaryContainer` `#B7E4C7` with `onPrimaryContainer` `#00210F` | `primaryContainer` `#234F3B` with `onPrimaryContainer` `#DCF2E2` | Bubble text 12.20:1 light, 7.92:1 dark. |
| New chat FAB (`ChatListContent.kt` `ExtendedFloatingActionButton`) | `primaryContainer` / `onPrimaryContainer` | `primaryContainer` / `onPrimaryContainer` | Material 3 FAB default; no call-site colours needed. |
| Filled `Button` (Stop, Retry, Allow notifications, Battery optimization, Connect submit) | `primary` `#0B5D3B`, `onPrimary` `#FFFFFF` | `primary` `#C8E3CE`, `onPrimary` `#00210F` | 7.95:1 light, 12.52:1 dark. |
| `TextButton`, `OutlinedButton`, links, active/status labels ("Working", "Streaming…", "thinking…", delivery tick "Read", edit banner, section headers) | `primary` | `primary` | Links stay underlined via the existing `TextLinkStyles`. |
| Secondary/status text: connection state, "Sent" tick, placeholders, supporting labels, timestamps, tool status "Completed" | `onSurfaceVariant` | `onSurfaceVariant` | Placeholder on composer: 7.83:1 light, 12.06:1 dark. |
| Error text and "waiting" counter (`state.error`, `top-waiting`, form errors, delivery failure) | `error` | `error` | 4.77:1 on light page, 12.37:1 on dark page. |
| Error cards and banners (`runError`, workspace error, connect error, `SystemRow` error) | `errorContainer` / `onErrorContainer` | `errorContainer` / `onErrorContainer` | Existing roles, unchanged. |
| Search field and text fields | text `onSurface`; placeholder/label `onSurfaceVariant`; unfocused border `outline`; focused `primary`; error `error`; disabled `disabledText` / `disabledOutline` | same roles | New hex values come from the scheme. |
| Code block (`MarkdownView.kt` `CodeBlockView`) | background `surfaceVariant` `#DCEDE0`; code `onSurface` `#0E1F14`; language label `onSurfaceVariant` `#3F5246`; Copy action `primary` `#0B5D3B` | background `surfaceVariant` `#141C17`; code `onSurface` `#C8E3CE`; language label `onSurfaceVariant` `#B7D4C1`; Copy action `primary` `#C8E3CE` | 14.07:1 code light, 12.69:1 dark; label 6.87 / 10.93; Copy 6.52 / 12.69. |
| Inline code (`MarkdownView.kt` `InlineSpan.Code`) | background `surfaceVariant` | background `surfaceVariant` | Text keeps the message text colour, `onSurface`. |
| Bottom sheets (`ConnectSheets`, `ChatListScreen`), `AlertDialog`s, `DropdownMenu`s | `surfaceContainerLow` / `surfaceContainerHigh` / `surfaceContainer` | same roles | M3 defaults now resolve to green-tinted surfaces, not purple. |
| Success and warning roles | `success` / `successContainer` / `warning` / `warningContainer` | same roles | Not consumed by current screens. Use them for new "Connected"/"completed" and "camera off"/attention states instead of reusing `primary` or `error`. |
| System bars | transparent, dark icons | transparent, light icons | `AgentLanTheme` already sets `isAppearanceLightStatusBars = !dark`. No change. |
| Launch window (`values/themes.xml`, `values-night/themes.xml`) | `#C8E3CE` | `#000000` | Already correct; no change. |

### 4.5 Contrast verification

Method: WCAG 2.x relative luminance. sRGB channels are linearised with the
0.03928 threshold, then combined with 0.2126, 0.7152 and 0.0722. Ratios are
rounded to two decimals. Targets: primary text 7.0:1 (AAA), every other text
token 4.5:1 (AA), `outline` 3.0:1 (non-text UI boundary).

Columns are the neutral surfaces text can sit on. Values are WCAG 2.x contrast
ratios.

#### Light mode

| Foreground token (hex) | `background` | `surface` | `surfaceVariant` | `surfaceContainerHigh` | `surfaceContainerHighest` | `surfaceContainerLow` | `surfaceBright` | min |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| Primary text, onBackground, onSurface (`#0E1F14`) | 12.52 | 16.02 | 14.07 | 15.19 | 14.07 | 16.56 | 17.15 | **12.52** |
| Secondary text, onSurfaceVariant (`#3F5246`) | 6.12 | 7.83 | 6.87 | 7.42 | 6.87 | 8.09 | 8.38 | **6.12** |
| Disabled text (`#4F6356`) | 4.72 | 6.03 | 5.30 | 5.72 | 5.30 | 6.24 | 6.46 | **4.72** |
| Primary accent / action (`#0B5D3B`) | 5.80 | 7.42 | 6.52 | 7.04 | 6.52 | 7.67 | 7.95 | **5.80** |
| Secondary accent (`#41614C`) | 5.05 | 6.46 | 5.67 | 6.12 | 5.67 | 6.67 | 6.91 | **5.05** |
| Error (`#B3261E`) | 4.77 | 6.11 | 5.36 | 5.79 | 5.36 | 6.31 | 6.54 | **4.77** |
| Success (`#176B3F`) | 4.78 | 6.11 | 5.37 | 5.79 | 5.37 | 6.32 | 6.54 | **4.78** |
| Warning (`#7A4A00`) | 5.46 | 6.99 | 6.14 | 6.63 | 6.14 | 7.23 | 7.48 | **5.46** |
| Outline, non-text (`#54705C`) | 3.98 | 5.10 | 4.48 | 4.83 | 4.48 | 5.27 | 5.46 | **3.98** |

#### Dark mode

| Foreground token (hex) | `background` | `surface` | `surfaceVariant` | `surfaceContainerHigh` | `surfaceContainerHighest` | `surfaceContainerLow` | `surfaceBright` | min |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| Primary text, onBackground, onSurface (`#C8E3CE`) | 15.33 | 14.02 | 12.69 | 13.20 | 12.69 | 14.30 | 10.92 | **10.92** |
| Secondary text, onSurfaceVariant (`#B7D4C1`) | 13.20 | 12.06 | 10.93 | 11.36 | 10.93 | 12.31 | 9.40 | **9.40** |
| Disabled text (`#90AE9A`) | 8.71 | 7.96 | 7.21 | 7.49 | 7.21 | 8.12 | 6.20 | **6.20** |
| Primary accent / action (`#C8E3CE`) | 15.33 | 14.02 | 12.69 | 13.20 | 12.69 | 14.30 | 10.92 | **10.92** |
| Secondary accent (`#9AD6B3`) | 12.64 | 11.56 | 10.46 | 10.88 | 10.46 | 11.79 | 9.01 | **9.01** |
| Error (`#FFB4AB`) | 12.37 | 11.30 | 10.24 | 10.64 | 10.24 | 11.53 | 8.81 | **8.81** |
| Success (`#86E3AC`) | 13.60 | 12.43 | 11.25 | 11.70 | 11.25 | 12.68 | 9.69 | **9.69** |
| Warning (`#FFD08A`) | 14.64 | 13.38 | 12.12 | 12.60 | 12.12 | 13.65 | 10.43 | **10.43** |
| Outline, non-text (`#638574`) | 5.14 | 4.70 | 4.25 | 4.42 | 4.25 | 4.79 | 3.66 | **3.66** |

#### Component, container and semantic pairs

| Pair | Light ratio | Dark ratio | Minimum |
| --- | --- | --- | --- |
| onPrimary on primary | 7.95 | 12.52 | 4.5 |
| onPrimaryContainer on primaryContainer | 12.20 | 7.92 | 4.5 |
| onSecondary on secondary | 6.91 | 10.32 | 4.5 |
| onSecondaryContainer on secondaryContainer | 13.29 | 7.50 | 4.5 |
| onTertiary on tertiary | 6.91 | 10.32 | 4.5 |
| onTertiaryContainer on tertiaryContainer | 13.29 | 7.50 | 4.5 |
| onError on error | 6.54 | 7.72 | 4.5 |
| onErrorContainer on errorContainer | 12.77 | 7.24 | 4.5 |
| onSuccess on success | 6.54 | 10.69 | 4.5 |
| onSuccessContainer on successContainer | 13.23 | 10.14 | 4.5 |
| onWarning on warning | 7.48 | 9.84 | 4.5 |
| onWarningContainer on warningContainer | 11.45 | 9.78 | 4.5 |
| inverseOnSurface on inverseSurface | 12.52 | 13.66 | 4.5 |
| inversePrimary on inverseSurface | 12.19 | 5.80 | 4.5 |
| disabledText on disabledContainer | 4.95 | 6.61 | 4.5 |
| Chip text (onSurfaceVariant) on chip background (surfaceVariant) | 6.87 | 10.93 | 4.5 |
| Chip disabled text (disabledText) on chip background (surfaceVariant) | 5.30 | 7.21 | 4.5 |
| Code text (onSurface) on code background (surfaceVariant) | 14.07 | 12.69 | 4.5 |
| Code language label (onSurfaceVariant) on code background (surfaceVariant) | 6.87 | 10.93 | 4.5 |
| Code Copy action (primary) on code background (surfaceVariant) | 6.52 | 12.69 | 4.5 |
| User bubble text (onPrimaryContainer) on bubble (primaryContainer) | 12.20 | 7.92 | 4.5 |

### 4.6 Key old-to-new deltas

| Pair | Old | Old ratio | New | New ratio |
| --- | --- | --- | --- | --- |
| Dark primary accent on background | `#2FA26C` on `#000000` | 6.51 | `#C8E3CE` on `#000000` | 15.33 |
| Dark onPrimary on primary (filled button label) | `#00210F` on `#2FA26C` | 5.31 | `#00210F` on `#C8E3CE` | 12.52 |
| Dark primary text / onBackground on background | `#E8F2EC` on `#000000` | 18.34 | `#C8E3CE` on `#000000` | 15.33 |
| Dark secondary text on surfaceVariant | `#B6C9BC` on `#141C17` | 9.99 | `#B7D4C1` on `#141C17` | 10.93 |
| Dark secondary text on background | `#B6C9BC` on `#000000` | 12.07 | `#B7D4C1` on `#000000` | 13.20 |
| Dark outline on background (non-text) | `#7E9385` on `#000000` | 6.40 | `#638574` on `#000000` | 5.14 |
| Dark user bubble text on container | `#B7E4C7` on `#0E3B27` | 8.92 | `#DCF2E2` on `#234F3B` | 7.92 |
| Dark disabled chip text (old 55% alpha) on chip | `#6D7B72` on `#141C17` | 3.91 | `#90AE9A` on `#141C17` | 7.21 |
| Light outline on background (non-text) | `#6B8372` on `#C8E3CE` | 3.00 | `#54705C` on `#C8E3CE` | 3.98 |
| Light secondary on background | `#496B57` on `#C8E3CE` | 4.35 | `#41614C` on `#C8E3CE` | 5.05 |
| Light disabled chip text (old 55% alpha) on chip | `#86988B` on `#DCEDE0` | 2.51 | `#4F6356` on `#DCEDE0` | 5.30 |
| Light primary text on background | `#0E1F14` on `#C8E3CE` | 12.52 | `#0E1F14` on `#C8E3CE` | 12.52 |

## 5. Implementation notes

### 5.1 Reference `Theme.kt` shape

This is the intended structure, not a copy of the file. Preserve the existing
`isDarkTheme`, `findActivity`, system-bar `SideEffect` and `AgentLanTheme`
signature. Only the colour values, extra tokens and provided composition local
change.

```kotlin
object AgentLanPalette {
    // Shared anchors
    val LightBackground = Color(0xFFC8E3CE) // unchanged
    val Mint = Color(0xFFC8E3CE)

    // Light scheme
    val LightSurface = Color(0xFFF2F9F3)
    val LightSurfaceVariant = Color(0xFFDCEDE0)
    val LightOnBackground = Color(0xFF0E1F14)
    val LightOnSurfaceVariant = Color(0xFF3F5246)
    val LightOutline = Color(0xFF54705C) // was 0xFF6B8372
    val DeepGreen = Color(0xFF0B5D3B)
    val DeepGreenContainer = Color(0xFFB7E4C7)
    val LightSecondary = Color(0xFF41614C) // was inline 0xFF496B57
    val LightError = Color(0xFFB3261E)

    // Light extras
    val LightDisabledContainer = Color(0xFFD6E5DA)
    val LightDisabledText = Color(0xFF4F6356)
    val LightDisabledOutline = Color(0xFF93AB9B)
    val LightSuccess = Color(0xFF176B3F)
    val LightSuccessContainer = Color(0xFFC7F0D2)
    val LightOnSuccessContainer = Color(0xFF00250F)
    val LightWarning = Color(0xFF7A4A00)
    val LightWarningContainer = Color(0xFFFFE2B0)
    val LightOnWarningContainer = Color(0xFF3B2600)

    // Dark scheme
    val DarkBackground = Color(0xFF000000)
    val DarkSurface = Color(0xFF0B100D)
    val DarkSurfaceVariant = Color(0xFF141C17)
    val DarkOnBackground = Color(0xFFC8E3CE) // was 0xFFE8F2EC
    val DarkOnSurfaceVariant = Color(0xFFB7D4C1) // was 0xFFB6C9BC
    val DarkOutline = Color(0xFF638574) // was 0xFF7E9385
    val DarkAccent = Color(0xFFC8E3CE) // was 0xFF2FA26C
    val DarkAccentContainer = Color(0xFF234F3B) // was 0xFF0E3B27
    val DarkSecondary = Color(0xFF9AD6B3) // was 0xFF8FCFA9
    val DarkError = Color(0xFFFFB4AB)

    // Dark extras
    val DarkDisabledContainer = Color(0xFF1B241E)
    val DarkDisabledText = Color(0xFF90AE9A)
    val DarkDisabledOutline = Color(0xFF3A473F)
    val DarkSuccess = Color(0xFF86E3AC)
    val DarkSuccessContainer = Color(0xFF0E3D24)
    val DarkOnSuccessContainer = Color(0xFFC4F5D4)
    val DarkWarning = Color(0xFFFFD08A)
    val DarkWarningContainer = Color(0xFF4A3000)
    val DarkOnWarningContainer = Color(0xFFFFE2B0)
}

private val LightColors = lightColorScheme(
    primary = AgentLanPalette.DeepGreen,
    onPrimary = Color.White,
    primaryContainer = AgentLanPalette.DeepGreenContainer,
    onPrimaryContainer = Color(0xFF00210F),
    inversePrimary = Color(0xFFB7E4C7),
    secondary = AgentLanPalette.LightSecondary,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFCBEAD6),
    onSecondaryContainer = Color(0xFF062015),
    tertiary = AgentLanPalette.LightSecondary,
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFCBEAD6),
    onTertiaryContainer = Color(0xFF062015),
    background = AgentLanPalette.LightBackground,
    onBackground = AgentLanPalette.LightOnBackground,
    surface = AgentLanPalette.LightSurface,
    onSurface = AgentLanPalette.LightOnBackground,
    surfaceVariant = AgentLanPalette.LightSurfaceVariant,
    onSurfaceVariant = AgentLanPalette.LightOnSurfaceVariant,
    surfaceTint = AgentLanPalette.DeepGreen,
    inverseSurface = Color(0xFF0E1F14),
    inverseOnSurface = Color(0xFFC8E3CE),
    error = AgentLanPalette.LightError,
    onError = Color.White,
    errorContainer = Color(0xFFF9DEDC),
    onErrorContainer = Color(0xFF410E0B),
    outline = AgentLanPalette.LightOutline,
    outlineVariant = Color(0xFFB6CDBB),
    scrim = Color.Black,
    surfaceBright = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFF2F9F3),
    surfaceContainerHigh = Color(0xFFE9F4EB),
    surfaceContainerHighest = Color(0xFFDCEDE0),
    surfaceContainerLow = Color(0xFFF8FCF9),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceDim = Color(0xFFD4E8DA),
)

private val DarkColors = darkColorScheme(
    primary = AgentLanPalette.DarkAccent,
    onPrimary = Color(0xFF00210F),
    primaryContainer = AgentLanPalette.DarkAccentContainer,
    onPrimaryContainer = Color(0xFFDCF2E2),
    inversePrimary = Color(0xFF0B5D3B),
    secondary = AgentLanPalette.DarkSecondary,
    onSecondary = Color(0xFF062015),
    secondaryContainer = Color(0xFF1F4D35),
    onSecondaryContainer = Color(0xFFCBEAD6),
    tertiary = AgentLanPalette.DarkSecondary,
    onTertiary = Color(0xFF062015),
    tertiaryContainer = Color(0xFF1F4D35),
    onTertiaryContainer = Color(0xFFCBEAD6),
    background = AgentLanPalette.DarkBackground,
    onBackground = AgentLanPalette.DarkOnBackground,
    surface = AgentLanPalette.DarkSurface,
    onSurface = AgentLanPalette.DarkOnBackground,
    surfaceVariant = AgentLanPalette.DarkSurfaceVariant,
    onSurfaceVariant = AgentLanPalette.DarkOnSurfaceVariant,
    surfaceTint = AgentLanPalette.DarkAccent,
    inverseSurface = Color(0xFFC8E3CE),
    inverseOnSurface = Color(0xFF07150E),
    error = AgentLanPalette.DarkError,
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    outline = AgentLanPalette.DarkOutline,
    outlineVariant = Color(0xFF2A382F),
    scrim = Color.Black,
    surfaceBright = Color(0xFF1C2A22),
    surfaceContainer = Color(0xFF0B100D),
    surfaceContainerHigh = Color(0xFF101813),
    surfaceContainerHighest = Color(0xFF141C17),
    surfaceContainerLow = Color(0xFF080D0A),
    surfaceContainerLowest = Color(0xFF000000),
    surfaceDim = Color(0xFF000000),
)

data class AgentLanExtraColors(
    val disabledText: Color,
    val disabledContainer: Color,
    val disabledOutline: Color,
    val success: Color,
    val onSuccess: Color,
    val successContainer: Color,
    val onSuccessContainer: Color,
    val warning: Color,
    val onWarning: Color,
    val warningContainer: Color,
    val onWarningContainer: Color,
)

private val LightExtraColors = AgentLanExtraColors(
    disabledText = AgentLanPalette.LightDisabledText,
    disabledContainer = AgentLanPalette.LightDisabledContainer,
    disabledOutline = AgentLanPalette.LightDisabledOutline,
    success = AgentLanPalette.LightSuccess,
    onSuccess = Color.White,
    successContainer = AgentLanPalette.LightSuccessContainer,
    onSuccessContainer = AgentLanPalette.LightOnSuccessContainer,
    warning = AgentLanPalette.LightWarning,
    onWarning = Color.White,
    warningContainer = AgentLanPalette.LightWarningContainer,
    onWarningContainer = AgentLanPalette.LightOnWarningContainer,
)

private val DarkExtraColors = AgentLanExtraColors(
    disabledText = AgentLanPalette.DarkDisabledText,
    disabledContainer = AgentLanPalette.DarkDisabledContainer,
    disabledOutline = AgentLanPalette.DarkDisabledOutline,
    success = AgentLanPalette.DarkSuccess,
    onSuccess = Color(0xFF00250F),
    successContainer = AgentLanPalette.DarkSuccessContainer,
    onSuccessContainer = AgentLanPalette.DarkOnSuccessContainer,
    warning = AgentLanPalette.DarkWarning,
    onWarning = Color(0xFF3D2700),
    warningContainer = AgentLanPalette.DarkWarningContainer,
    onWarningContainer = AgentLanPalette.DarkOnWarningContainer,
)

val LocalAgentLanExtraColors = staticCompositionLocalOf { LightExtraColors }

@Composable
fun AgentLanTheme(themeMode: ThemeMode, content: @Composable () -> Unit) {
    val dark = isDarkTheme(themeMode, isSystemInDarkTheme())
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val activity = view.context.findActivity() ?: return@SideEffect
            val controller = WindowCompat.getInsetsController(activity.window, view)
            controller.isAppearanceLightStatusBars = !dark
            controller.isAppearanceLightNavigationBars = !dark
        }
    }
    MaterialTheme(colorScheme = if (dark) DarkColors else LightColors) {
        CompositionLocalProvider(
            // Inherited text/icon colour: must be the mode's onBackground. A root
            // Surface outside AgentLanTheme would otherwise resolve against the
            // baseline light scheme and leak #1D1B20 into the dark UI. Provided
            // inside MaterialTheme so it wins over any future Material default.
            LocalContentColor provides if (dark) DarkColors.onBackground else LightColors.onBackground,
            LocalAgentLanExtraColors provides if (dark) DarkExtraColors else LightExtraColors,
        ) {
            content()
        }
    }
}
```

Required imports for the new pieces: `androidx.compose.runtime.CompositionLocalProvider`,
`androidx.compose.runtime.staticCompositionLocalOf` and
`androidx.compose.material3.LocalContentColor`. The header comment in
`Theme.kt` must also stop saying both schemes use a "deep green accent": dark
uses a mint `#c8e3ce` accent and text; light uses deep green.

`AgentLanTheme` must also provide `LocalContentColor` (the mode's
`onBackground`). Material 3 `Text` and `Icon` with no explicit colour inherit
`LocalContentColor`, and neither `MaterialTheme` nor the Compose runtime sets
it to the app scheme. If it is not provided here, the inherited colour comes
from the nearest ancestor `Surface`, which is usually composed before the
theme is known: that Surface resolves against Material's baseline light scheme
and provides `#1D1B20`, unreadable on the dark `#000000` page (1.23:1). For
the same reason the activity root must not wrap the app in a Material 3
`Surface(color = MaterialTheme.colorScheme.background)` before
`AgentLanTheme`: the themed background is drawn by `AppRoot` inside the
theme, and the launch window background comes from the theme resources.
Expected values after the fix: dark inherited text `#C8E3CE` on `#000000`
(15.33:1) and inline code `#C8E3CE` on `#141C17` (12.69:1); light inherited
text `#0E1F14` on `#C8E3CE` (12.52:1) instead of the baseline `#1D1B20`.

### 5.2 Call sites that must use the new tokens

- `ui/chat/ChatContent.kt` `PickerChip`: replace
  `MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)` with
  `LocalAgentLanExtraColors.current.disabledText`. This is the only place in
  the current UI that fades a text token with alpha.
- Disabled Material 3 controls: Material 3 defaults disabled text to
  `onSurface.copy(alpha = 0.38f)`, which is below AA. To make every visible
  disabled label meet AA, pass the explicit tokens at the call sites that keep
  a label or placeholder visible while disabled:
  - `Button`: `colors = ButtonDefaults.buttonColors(disabledContainerColor = extra.disabledContainer, disabledContentColor = extra.disabledText)`.
    Existing disabled `Button` uses: Stop in `ChatContent.kt`; Retry/connect
    buttons in `ConnectScreen.kt` and `ChatListContent.kt`; submit buttons in
    `ConnectSheets.kt`; notification and battery buttons in `SettingsContent.kt`
    where enabled state can change.
  - `TextButton`: `colors = ButtonDefaults.textButtonColors(disabledContentColor = extra.disabledText)`.
    Existing disabled text actions: Copy/Edit/Retry in `ChatContent.kt`;
    Edit/Remove in `ConnectScreen.kt`; Cancel in `ConnectSheets.kt`; Retry in
    `ChatListContent.kt`; approval actions in `ApprovalSheetContent.kt`.
  - `IconButton`: `colors = IconButtonDefaults.iconButtonColors(disabledContentColor = extra.disabledText)`.
    Existing disabled icon actions: Send, attachment remove, refresh, menu
    icons.
  - `OutlinedTextField` (`OutlinedTextFieldDefaults.colors`): set
    `disabledTextColor = extra.disabledText`,
    `disabledContainerColor = Color.Transparent`,
    `disabledBorderColor = extra.disabledOutline`,
    `disabledLabelColor = extra.disabledText`,
    `disabledPlaceholderColor = extra.disabledText`.
    For the filled composer `TextField` (`TextFieldDefaults.colors`), set
    `disabledTextColor = extra.disabledText`,
    `disabledContainerColor = Color.Transparent`,
    `disabledIndicatorColor = Color.Transparent`,
    `disabledLabelColor = extra.disabledText`,
    `disabledPlaceholderColor = extra.disabledText`.
    Applies to the search field, connection form fields and composer when
    disabled. In Material 3 1.3.2 the outlined border parameter is
    `disabledBorderColor`; `disabledOutlineColor` is the internal token getter
    name, not the public `colors(...)` parameter.
  - `Switch` / `RadioButton` with a disabled state: for `SwitchDefaults.colors`
    use `disabledUncheckedThumbColor = extra.disabledText`,
    `disabledUncheckedTrackColor = extra.disabledContainer`,
    `disabledCheckedThumbColor = extra.disabledOutline`,
    `disabledCheckedTrackColor = extra.disabledContainer`,
    `disabledUncheckedBorderColor = extra.disabledOutline`,
    `disabledCheckedBorderColor = extra.disabledOutline`,
    `disabledUncheckedIconColor = extra.disabledText`,
    `disabledCheckedIconColor = extra.disabledText`. For
    `RadioButtonDefaults.colors` use
    `disabledSelectedColor = extra.disabledText` and
    `disabledUnselectedColor = extra.disabledOutline`. These controls do not
    carry text today; treat them as non-text UI and keep them consistent.
- Success and warning: no current screen uses these roles. When a status such
  as "Connected", "Completed" or "Camera access is off" is added or restyled,
  use `LocalAgentLanExtraColors.current.success`/`warning` (and the matching
  containers) instead of overloading `primary`, `error` or `onSurfaceVariant`.
- `ThemeTest.kt`: existing assertions continue to pass. Extend the test with
  the new tokens:
  - `LightBackground == #C8E3CE`, `DarkBackground == Color.Black`.
  - `DarkAccent == #C8E3CE` and `DarkOnBackground == #C8E3CE`.
  - Primary text contrast is at least 7.0 on background, surface and
    surfaceVariant in both modes.
  - Secondary, disabled, primary accent, error, success and warning are at
    least 4.5 on background, surface and surfaceVariant.
  - `outline` is at least 3.0 on background, surface and surfaceVariant.
  - All on-colour pairs in the component table are at least 4.5.
  - Dark `onPrimary` stays `#00210F`, so the existing hardcoded value remains
    valid; add a named constant if the test grows more pairs.
- `app/src/main/res/values/colors.xml`, `values/themes.xml` and
  `values-night/themes.xml` already use `#C8E3CE` and `#000000` for the launch
  window. No change is required there.

### 5.3 Verification after implementation

Recompute the ratios in a unit test with the same WCAG 2.x formula used in
`ThemeTest.kt`, then run the Android unit tests and lint. Typography, layout and
component tests should need no changes because no layout or structure changes.

Verified for v1.0: `ThemeTest` checks every Material 3 role, the extra tokens,
the WCAG ratios, the outline and on-colour pairs, the camera-overlay text, the
explicit disabled text and the inherited content colour (343 JVM tests in 32
classes, 0 failures); `ThemeContentColorTest` (instrumented, 2 tests) checks
inherited text colour in both modes; lint reports 0 errors. The device check on
the Android 15 phone measured the expected page backgrounds and inherited text
and icon colours in the chat list, chat/composer, approval sheet, settings and
connect screens, with 0 pixels of the baseline `#1d1b20` in all 12 light/dark
screenshots. The v1.0 screenshots and measurements are preserved in the v1.0
release and repository history; the current [verification/README.md](verification/README.md)
holds the v1.1 set.

## 6. Acceptance checklist

- [x] Dark page background is exactly `#000000`.
- [x] Light page background is exactly `#C8E3CE`.
- [x] Dark primary text, `onBackground` and `onSurface` are exactly `#C8E3CE`.
- [x] Dark primary accent and action are `#C8E3CE`; light primary accent is
  `#0B5D3B`.
- [x] Every `ColorScheme` role in section 4.2 is set explicitly in both modes,
  so no Material 3 baseline purple leaks through cards, sheets, dialogs,
  menus, text fields, inverse surfaces or scrim.
- [x] `AgentLanTheme` provides `LocalContentColor` from the mode's
  `onBackground`, and no ancestor `Surface` composed outside the theme leaks
  the baseline `#1D1B20` content colour into text or icons that inherit it.
- [x] Every text token meets WCAG AA, with primary text at AAA:
  - primary text minimum 10.92:1 dark, 12.52:1 light;
  - secondary text minimum 9.40:1 dark, 6.12:1 light;
  - disabled text minimum 6.20:1 dark, 4.72:1 light;
  - error/success/warning minimum 8.81:1 dark, 4.77:1 light;
  - filled-action labels: 12.52:1 dark, 7.95:1 light.
- [x] `outline` meets 3:1 non-text contrast on every neutral surface, minimum
  3.66:1 dark and 3.98:1 light.
- [x] Chips use `surfaceVariant`/`onSurfaceVariant`, with
  `extra.disabledText` for the disabled label: 10.93:1 dark, 6.87:1 light,
  disabled 7.21:1 dark, 5.30:1 light.
- [x] Code blocks use `surfaceVariant`/`onSurface` with
  `onSurfaceVariant` labels and `primary` Copy action: 12.69:1 dark, 14.07:1
  light for code text.
- [x] Success and warning tokens exist for future status UI and are not
  replaced by ad-hoc colours.
- [x] No gradients, shadows, decorative borders, layout or elevation changes
  are added. The design remains interaction-first and minimal.
- [x] Release documentation updates `docs/product-brief.md` section 13 and its
  summary table to describe the dark accent as mint `#c8e3ce`.

All items above were verified for v1.0 by the JVM and instrumented suites, lint,
the v1.0 device check (preserved in the v1.0 release and repository history),
and the updated product-brief and release documentation. They record v1.0; the
v1.1 palette and its verification are in
[v1.1-interaction-spec.md](v1.1-interaction-spec.md) and
[verification/README.md](verification/README.md).

## 7. v1.2 colour changes

v1.2 adds no tokens, surfaces or palette changes: the v1.1 light/dark tokens
remain exactly as specified in [v1.1-interaction-spec.md](v1.1-interaction-spec.md)
section 2. Three element-to-role mappings changed, and the launcher icon is
still unchanged from v1.0.

| Element | Light | Dark | Role | Why |
| --- | --- | --- | --- | --- |
| Assistant message prose | `#202124` | `#E8EAED` | Body (`onBackground`) | v1.2 makes assistant text neutral body text instead of green; Success is reserved for real success markers. |
| Assistant link text | `#1967D2` | `#8AB4F8` | Accent (`primary`) | Unchanged from v1.1; links are underlined Accent text. |
| Inline-code chip background | `#F1F3F4` | `#1E1F22` | `surfaceVariant` | Unchanged from v1.1; inline code text stays Body. |
| Fenced code block | `#FFFFFF` | `#1A1A1D` | `codeBackground` | Unchanged from v1.1; language label, line-number gutter, five token colours and symbol-only Copy code. |
| User bubble | `#E8EAED` | `#2A2B2E` | `primaryContainer` | Unchanged from v1.1; Body text (`#202124`/`#E8EAED`). |
| Sent tick (single check) | `#3C4043` | `#BDC1C6` | Subtle (`onSurfaceVariant`) | Drawn glyph inside the user bubble; 8.68:1 light / 7.82:1 dark on the bubble. |
| Read tick (double check) | `#188038` | `#81C995` | Success (`extra.success`) | Drawn glyph inside the user bubble; 4.16:1 light / 7.23:1 dark on the bubble (3:1 non-text target). |
| Delivery failed tick (exclamation) | `#C5221F` | `#F28B82` | Error (`error`) | Drawn glyph inside the user bubble; 4.81:1 light / 5.93:1 dark on the bubble. |
| Work details header, live running | `#1967D2` | `#8AB4F8` | Accent (`primary`) | Only the live running header is Accent; 5.37:1 light / 9.96:1 dark on the page. |
| Work details header, completed/stopped/failed | `#3C4043` | `#BDC1C6` | Subtle (`onSurfaceVariant`) | Neutral headers, never Success/Error marked; 10.47:1 light / 11.61:1 dark on the page. |
| Connected label, expanded row `completed` status, diff additions | `#188038` | `#81C995` | Success (`extra.success`) | Success stays for real success markers; the completed Work details group header itself is neutral Subtle, not Success. |
| Checked task-list box | `#1967D2` | `#8AB4F8` | Accent | The checked task checkbox is an Accent-filled box with an accessible checked state. |
| Error / failed-run card | `#C5221F` | `#F28B82` | Error | Unchanged from v1.1. |

The Working label in the chat top bar is Accent; the Connected label and the
Read tick are Success. The old v1.0 mint/green palette
(`#C8E3CE`, `#0B5D3B`, `#234F3B`, `#B7D4C1`, `#0B100D`, `#141C17`, `#DCF2E2`,
`#0E1F14`, `#00210F`, `#57C896`) has **0 px** in all 27 v1.2 app screenshots;
the launcher icon and the three retained icon screenshots keep the documented
icon colours. The system keyboard, status bar and notification shade visible
in some screenshots are Android UI, not AgentLAN colours.

Measured on the public v1.2 screenshots
([verification/README.md](verification/README.md)), pixel by pixel:

| Sample | Light | Dark |
| --- | --- | --- |
| Assistant paragraph (`AgentLAN v1.2 renders full Markdown, inline code, and docs links.`, bounds `[33,636][1047,746]` at 1080×2400) | `#202124` 5,431 px; link `#1967D2` 1,159 px; inline-code chip `#F1F3F4` 12,189 px; page `#FFFFFF` 86,520 px | `#E8EAED` 5,431 px; link `#8AB4F8` 1,159 px; inline-code chip `#1E1F22` 12,189 px; page `#000000` 86,520 px |
| Old assistant green `#188038` inside the assistant paragraph region | 0 px | 0 px (`#81C995` also 0 px) |
| Work details completed header text (`Completed in 3 seconds`, y 380–520) | `#3C4043` 2,371 px | `#BDC1C6` 2,371 px |
| Read tick glyph on the user bubble | `#188038` 345 px (bbox 50×26 px in `tick-pi-read.png` / `tick-dsh-reopen-read.png`) | — (v1.2 dark captures do not include a tick state) |
| Failed delivery tick glyph | `#C5221F` 88 px (`tick-dsh-failed.png`) | — |
| Page backgrounds in markdown captures | `#FFFFFF` 1,942,072 px in `md-open.png` | `#000000` 1,705,617 px in `md-open-dark.png` |

Contrast for the new mappings follows the WCAG 2.x formula used by
`ThemeTest`: Body on page 16.10:1 light / 17.42:1 dark; assistant links
5.37:1 / 9.96:1; Subtle header text 10.47:1 / 11.61:1; user bubble text
13.36:1 / 11.75:1; Read tick 4.16:1 / 7.23:1 (non-text 3:1 target, which is
why the tick is drawn as a glyph rather than set as text); Sent tick
8.68:1 / 7.82:1; failed tick 4.81:1 / 5.93:1. `ThemeTest` (14 tests) asserts
the assistant-prose Body roles and the tick non-text contrast on the bubble;
`ThemeContentColorTest` (2 instrumented tests) checks inherited Body content
colour in both modes. The v1.1 token exceptions still apply: light Muted
`#80868B` is 3.68:1 on white and is used only for code line numbers/comments,
and light `outline` is a non-text boundary. The v1.2 palette applies to the
Android app; host pairing/desktop pages keep their existing colours.

## 8. v1.3 colour changes (v1.3 mappings, kept)

v1.3 adds no tokens, surfaces or palette changes: the v1.1 light/dark tokens
and the v1.2 mappings remain as recorded above. The agent-update rows, the
`Jump to latest` pill and the read-only sandbox section map to existing roles;
the launcher icon is still unchanged from v1.0.

| Element | Light | Dark | Role | Why |
| --- | --- | --- | --- | --- |
| Agent update row title (collapsed and expanded) | `#202124` | `#E8EAED` | Body (`onSurface`) | Unboxed DSH-web-style inline row; labelMedium SemiBold. |
| Agent update secondary line (`label · summary`), disclosure chevron, `Members`/`Tasks` headings | `#3C4043` | `#BDC1C6` | Subtle (`onSurfaceVariant`) | Secondary information on the page; the disclosure chevron is an 18dp Subtle glyph. |
| Agent update status: running / claimed / in progress | `#1967D2` | `#8AB4F8` | Accent (`primary`) | Same Accent as the live Work details header; 5.37:1 light / 9.96:1 dark on the page. |
| Agent update status: completed | `#188038` | `#81C995` | Success (`extra.success`) | Success stays for real success markers, as on the Connected label and expanded Work details rows; 5.02:1 light / 10.72:1 dark on the page. |
| Agent update status: failed | `#C5221F` | `#F28B82` | Error (`error`) | Same Error role as failed runs and error notices; 5.80:1 light / 8.79:1 dark on the page. |
| Agent update status: neutral (Staged, Pending, Stopped, cancelled) | `#3C4043` | `#BDC1C6` | Subtle (`onSurfaceVariant`) | Neutral state with no Accent/Success/Error meaning; 10.47:1 light / 11.61:1 dark on the page. |
| Agent update expanded body, roster and task lines | `#202124` | `#E8EAED` | Body (`onSurface`) | Full selectable durable text; `Copy notice` uses the 16dp content glyph. |
| `Jump to latest` pill fill | `#F8F9FA` + 3dp primary tonal elevation | `#121214` + 3dp primary tonal elevation | `surface` | Measured `#E6EDF7` in the light v1.3 capture; label Body `#202124`/`#E8EAED`. |
| `Jump to latest` arrow | `#1967D2` | `#8AB4F8` | Accent (`primary`) | 18dp `KeyboardArrowDown` inside the 48dp-tall pill. |
| Sandbox permissions section | `#1967D2` heading, `#F8F9FA` card, `#3C4043` labels, `#202124` values | `#8AB4F8`, `#121214`, `#BDC1C6`, `#E8EAED` | Accent / `surface` / Subtle / Body | Ordinary Settings section colours; no new status colour is added. |
| Message and composer action glyphs | unchanged | unchanged | Body/Subtle/Accent as before | v1.3 changes glyph sizes only (16dp content, 18dp composer), not colours. |

Measured on the public v1.3 screenshots
([verification/README.md](verification/README.md)), pixel by pixel:

| Sample | Light (the v1.3 app captures are light mode) |
| --- | --- |
| Old v1.0 mint/green palette (`#C8E3CE`, `#0B5D3B`, `#234F3B`, `#B7D4C1`, `#0B100D`, `#141C17`, `#DCF2E2`, `#0E1F14`, `#00210F`, `#57C896`) | **0 px** in all 13 v1.3 app screenshots; the launcher icon and the retained icon screenshots keep the documented icon colours. |
| `chat-open-bottom.png` | Page `#FFFFFF` 2,068,720 px; user bubble `#E8EAED` 195,008 px; Body `#202124` 27,740 px; Subtle `#3C4043` 20,648 px; Success `#188038` 2,455 px (Connected label, Read tick and the two `Completed` agent-update statuses); chips `#F1F3F4` 47,842 px. In the agent-update rows the right-aligned status column measures `#188038` 1,389 px (`Completed`) and `#3C4043` 470 px (`Staged`); the titles and summaries are `#202124`/`#3C4043`. |
| `agent-expanded-history.png` | Expanded row: durable text and `Members`/`Tasks` lines in Body `#202124` (25,843 px in the image) and headings/summary in Subtle `#3C4043` (21,505 px); `Completed` statuses `#188038` 2,455 px; page `#FFFFFF` 2,101,796 px. |
| `agent-live-expanded.png` | Live expanded row: Body `#202124` 29,090 px, Subtle `#3C4043` 17,317 px, `Completed` statuses `#188038` 3,145 px. |
| `jump-to-latest.png` | Pill fill measured `#E6EDF7` (38,065 px in the pill region: `surface` `#F8F9FA` with the 3dp primary tonal elevation), label `#202124` 2,044 px, arrow `#1967D2` 84 px. |
| `sandbox-dsh-readonly.png` | Page `#FFFFFF` 1,064,644 px; cards `#F8F9FA` 866,606 px; section headings Accent `#1967D2` 27,158 px; Body `#202124` 18,725 px; Subtle `#3C4043` 22,687 px (labels, read-only sentence). The dark `#2A2A2A` 201,255 px is the Android `Wireless debugging connected` heads-up banner, system UI rather than AgentLAN. |
| `sandbox-pi-unsupported.png` | Page `#FFFFFF` 1,807,753 px; cards `#F8F9FA` 624,743 px; Accent `#1967D2` 39,075 px; Body `#202124` 24,942 px (the `Not supported by this host` status is bodyMedium Medium in onSurface); Subtle `#3C4043` 26,198 px. |
| `keyboard-search-resume.png` | Page `#FFFFFF` 2,191,774 px; connection chip and search field surfaces `#F1F3F4` 46,352 px; Accent `#1967D2` 52,086 px (New chat button, Message match, clear icon); result card `#F8F9FA` 231,085 px; Body `#202124` 4,131 px; Subtle `#3C4043` 8,019 px; Muted `#80868B` 6,728 px (timestamp). |

Contrast for the v1.3 mappings follows the WCAG 2.x ratios recorded in
[v1.1-interaction-spec.md](v1.1-interaction-spec.md) section 2: Body on page
16.10:1 light / 17.42:1 dark; Accent on page 5.37:1 / 9.96:1; Success on page
5.02:1 / 10.72:1; Error on page 5.80:1 / 8.79:1; Subtle on page 10.47:1 /
11.61:1. `ThemeTest` (14 tests) still checks the v1.1 roles, contrast pairs and
the v1.2 assistant-prose/tick roles; the v1.3 additions reuse those roles, so
no new token test was added. The v1.1 token exceptions still apply: light
Muted `#80868B` is 3.68:1 on white and is used only for code line
numbers/comments, and light `outline` is a non-text boundary. The v1.1/v1.2/v1.3
palette applies to the Android app; host pairing/desktop pages keep their
existing colours. The system keyboard, status bar and notification shade or
heads-up banner visible in some screenshots are Android UI, not AgentLAN
colours.

## 9. v1.4 typography and control changes (current mappings)

v1.4 adds no colour tokens, surfaces or palette changes: the v1.1 light/dark
tokens and the v1.2 and v1.3 mappings remain as recorded above. v1.4 changes
typography and two controls that map to existing roles; the launcher icon is
still unchanged from v1.0.

| Element | Light | Dark | Role | Why |
| --- | --- | --- | --- | --- |
| Whole-app text size (Small / Normal / Large) | existing palette roles; sizes x1.0 / x1.15 / x1.30 | same | Material 3 `Typography` (all 15 styles: `fontSize`, `lineHeight`, `letterSpacing`) plus `LocalAgentLanTextScale` | Settings > Appearance applies the preset across the app: chat, Markdown and code, lists, settings labels, dialogs, sheets and controls. Small returns the base `Typography` unchanged; the platform font scale still applies on top when sp converts to pixels; dp geometry and 48dp touch targets are unchanged. |
| Text size radio rows | Accent `#1967D2` selected, `outline` unselected, Body `#202124` label | `#8AB4F8` selected, `outline` unselected, `#E8EAED` label | `primary` / `outline` / `onSurface` + Body | Ordinary Settings `RadioButton` rows (`text-size-small`, `text-size-normal`, `text-size-large`), 48dp-tall rows. |
| Text size description and preview caption | `#3C4043` | `#BDC1C6` | Subtle (`onSurfaceVariant`) | `bodySmall` secondary copy. |
| Text size preview card | card `#F8F9FA`; label `#1967D2`; chat sample `#202124`; code sample and caption `#3C4043` | card `#121214`; label `#8AB4F8`; chat sample `#E8EAED`; code and caption `#BDC1C6` | `surface` / `primary` / Body / Subtle | `text-size-preview` card with `Preview · <preset>` in `labelSmall` Accent, a `bodyMedium` chat sample, a monospace `bodySmall` code sample and a `bodySmall` caption. |
| `Jump to latest` button (v1.4) | fill measured `#E6EDF7`; icon `#1967D2` | fill `#121214` + 3dp primary tonal elevation; icon `#8AB4F8` | `surface` + 3dp primary tonal elevation (shadow 3dp) / `primary` | Icon-only 24dp `KeyboardArrowDown` in a 48dp circular button; replaces the v1.3 pill (Body label plus Accent arrow); accessible label `Jump to latest` retained; no visible text. |
| Chat action glyphs | unchanged | unchanged | Body / Subtle / Accent as before | Glyph sizes follow the text-size preset: 16dp content and 18dp composer at Small, 18.4dp / 20.7dp at Normal, 20.8dp / 23.4dp at Large; the 48dp touch targets, labels and placement stay. |
| Dialog and sheet text at Large | dialog surface `#F1F3F4` (`surfaceContainerHigh`), Body `#202124`, Accent `#1967D2` | `#1A1A1D`, `#E8EAED`, `#8AB4F8` | `surfaceContainerHigh` / Body / Accent | `AlertDialog` and `ModalBottomSheet` inherit the `MaterialTheme` typography even though they use their own window density; text scales 1.30x and actions remain clickable. |
| Top-bar, tick, chevron and other non-chat icons | unchanged | unchanged | as before | Only chat action glyphs follow the text-size preset; navigation, delivery ticks, Work details chevrons and the camera close icon keep their sizes. |

Measured on the public v1.4 screenshots
([verification/README.md](verification/README.md)), pixel by pixel:

| Sample | Light (the v1.4 app captures are light mode) |
| --- | --- |
| Old v1.0 mint/green palette (`#C8E3CE`, `#0B5D3B`, `#234F3B`, `#B7D4C1`, `#0B100D`, `#141C17`, `#DCF2E2`, `#0E1F14`, `#00210F`, `#57C896`) | **0 px** in all 19 v1.4 app screenshots; the launcher icon and the retained icon screenshots keep the documented icon colours. The App info capture is Android system UI, not the app palette. |
| `chat-open-bottom.png` | Page `#FFFFFF` 2,068,543 px; user bubble `#E8EAED` 195,005 px; Body `#202124` 27,764 px; Subtle `#3C4043` 20,648 px; Success `#188038` 2,455 px (Connected label, Read tick and the two `Completed` agent-update statuses); chips `#F1F3F4` 47,842 px. |
| `jump-to-latest-arrow.png` | Button region `[474,1881][606,2013]` (132 x 132 px = 48dp): fill `#E6EDF7` 13,198 px (`surface` `#F8F9FA` with the 3dp primary tonal elevation), arrow icon `#1967D2` 178 px. Page `#FFFFFF` 1,818,223 px; Body `#202124` 37,823 px; Subtle `#3C4043` 9,075 px; user bubble `#E8EAED` 430,833 px; chips `#F1F3F4` 47,842 px. |
| `settings-text-size-small.png` | Page `#FFFFFF` 2,147,184 px; cards `#F8F9FA` 330,320 px; Accent `#1967D2` 6,828 px (Appearance and Chat display headings, selected radio, preview label); Body `#202124` 16,943 px; Subtle `#3C4043` 16,693 px; Muted `#80868B` 2,768 px. In the preview card region `[56,1500][1048,1900]`: `#F8F9FA` 330,000 px, `#1967D2` 963 px, `#202124` 1,657 px, `#3C4043` 5,532 px. |
| `settings-text-size-large.png` | Page `#FFFFFF` 2,083,641 px; cards `#F8F9FA` 390,924 px; Accent `#1967D2` 10,211 px; Body `#202124` 25,169 px; Subtle `#3C4043` 25,666 px; Muted `#80868B` 2,768 px. The same text set at 1.30x occupies more pixels and wraps its description and caption; nothing is clipped. |
| `chat-large-bottom.png` | Page `#FFFFFF` 2,061,583 px; Body `#202124` 138,781 px (Large chat text); Subtle `#3C4043` 12,244 px; Success `#188038` 1,441 px; chips `#F1F3F4` 68,075 px. |
| `keyboard-lift-large.png` | Page `#FFFFFF` 1,162,269 px; Body `#202124` 62,368 px; Subtle `#3C4043` 12,265 px; Success `#188038` 1,441 px; chips `#F1F3F4` 68,075 px. The dark keyboard area is Android UI, not AgentLAN. |
| `dialog-large.png` | Dialog surface `#F1F3F4` 559,914 px (`surfaceContainerHigh`); title and field Body `#202124` 9,648 px; Accent `#1967D2` 3,610 px (Cancel and Rename); the dimmed chat list behind is Android's dialog scrim over the fixture page. Text renders at 1.30x. |
| `appinfo-version.png` | Android App info, not the app palette: `Version 1.4` / `dev.agentlan.mobile`. |

Contrast for the v1.4 mappings follows the WCAG 2.x ratios recorded in
[v1.1-interaction-spec.md](v1.1-interaction-spec.md) section 2: Body on page
16.10:1 light / 17.42:1 dark; Accent on page 5.37:1 / 9.96:1; Success on page
5.02:1 / 10.72:1; Error on page 5.80:1 / 8.79:1; Subtle on page 10.47:1 /
11.61:1. The v1.4 additions reuse those roles, so `ThemeTest` (14 tests) still
checks the v1.1 roles and the v1.2 assistant-prose/tick roles; `TextSizeTest`
(6 JVM tests) checks the preset labels, wire values and scales, the Small
fallback, that Small leaves the v1.3 typography exactly unchanged, and that
Normal and Large scale fontSize, lineHeight and letterSpacing of all 15
Material styles; the on-device `TextSizeUiTest` (9 tests) covers rendered
scaling, the live preview/apply, dialog scaling and clickability, Markdown
table/code layout, picker sheets, Large settings layouts, composer chips and
Large chat rendering. The v1.1 token exceptions still apply: light Muted
`#80868B` is 3.68:1 on white and is used only for code line numbers/comments,
and light `outline` is a non-text boundary. The v1.1/v1.2/v1.3/v1.4 palette
applies to the Android app; host pairing/desktop pages keep their existing
colours. The system keyboard, status bar and notification shade or heads-up
banner visible in some screenshots are Android UI, not AgentLAN colours.

## 10. v1.5 colour and control changes (v1.5 mappings, kept)

v1.5 changes the user bubble and the delivery ticks and adds the
user-navigation arrows and the Work details separator. It reuses existing
roles elsewhere (Subtle for action-row times, `outlineVariant` for the
separator, Error for a failed send, `disabledText` for a disabled arrow); no
new Material 3 role is defined and the rest of the v1.1 palette, surfaces and
typography remain as recorded above. Mappings and contrasts are below; the
measured public values are in [verification/README.md](verification/README.md).

| Element | Light | Dark | Role | Why |
| --- | --- | --- | --- | --- |
| User message bubble (v1.5) | `#DCF2E0` | `#1E3A2B` | new `AgentLanExtraColors.userBubble` (replaces the neutral `primaryContainer` `#E8EAED` / `#2A2B2E` for the bubble only) | Restful green chosen by the user; geometry and body colours are unchanged. `primaryContainer` keeps its old values for unrelated components. |
| User message body text | `#202124` | `#E8EAED` | Body (`onPrimaryContainer` role kept) | Unchanged; 13.66:1 light / 10.28:1 dark on the green bubble (AAA). |
| Sent / Read tick, on | `#1967D2` | `#8AB4F8` | Accent (`primary`) | Deeper in light mode, brighter in dark mode; 4.56:1 light / 5.88:1 dark on the green bubble. |
| Sent / Read tick, off | `#3C4043` | `#BDC1C6` | Subtle (`onSurfaceVariant`) | Both glyphs stay visible when off; 8.88:1 light / 6.85:1 dark on the bubble. |
| Failed-send exclamation | `#C5221F` | `#F28B82` | Error | Replaces both ticks on a failed send; 4.92:1 light / 5.19:1 dark on the bubble. Success is no longer used for ticks. |
| User-navigation arrow, enabled | `#000000` | `#FFFFFF` | new `AgentLanExtraColors.userNavGlyph` (via `agentLanUserNavColors()`) | Bare black (light) / white (dark) chevron overlaid on the content with no surface, background, border, elevation or ripple; pure neutral so it reads over any chat content. |
| User-navigation arrow, disabled | `#5F6368` | `#9AA0A6` | `disabledText` | Dimmed when there is no target; the 48dp touch target stays. |
| Work details separator (v1.5) | `#DADCE0` | `#3C4043` | `outlineVariant` | 1dp neutral-gray line at the top of the assistant answer that immediately follows a Work details group; 6dp entry gap above and 8dp spacer below. |
| Action-row message time (v1.5) | `#3C4043` | `#BDC1C6` | Subtle (`onSurfaceVariant`) | Real message time in `labelSmall`; user row right-aligned with the time immediately left of Copy/Edit, assistant row left-aligned with the time immediately right of Copy/Retry. |

Control geometry added or changed in v1.5:

| Control | Geometry | Notes |
| --- | --- | --- |
| User bubble | max width 17/20 (85%) of the transcript item width; 14dp horizontal / 10dp vertical padding; 18dp radius; 12dp transcript side margins | Long/wrapped text uses the full 17/20; a short single-line bubble is text + 6dp gap + ticks; no fixed 340dp cap and no reserved tick column. |
| Tick pair | two 11dp check glyphs in a 19dp x 11dp box, Read offset 8dp from Sent (3dp overlap) | Always visible bottom-right inside the bubble; the failed exclamation is 12dp. |
| User-navigation buttons | 48dp x 48dp bare Box at the right edge (8dp margin), vertically centred as a pair with an 8dp gap; 36dp x 7.5dp glyph, 2dp round stroke; no background | Custom Canvas chevron, `indication=null`; content description and disabled state merged on the clickable node. |
| Composer actions | 48dp targets, Add/Send/Stop centred on the composer box and input | `Alignment.CenterVertically`; no extra bottom padding. |
| Work details separator | 1dp `outlineVariant` divider | Only before an assistant answer immediately after a Work details group. |

Contrast for the new mappings (WCAG 2.x, as in
[v1.1-interaction-spec.md](v1.1-interaction-spec.md) section 2): Body on the
light green 13.66:1 / dark green 10.28:1; tick on 4.56:1 / 5.88:1; tick off
8.88:1 / 6.85:1; failed 4.92:1 / 5.19:1; tick on/off/failed all reach at least
4.5:1 on both greens. The enabled navigation arrows are pure black/white on
the page (21:1 light / 21:1 dark at the extrema) and the disabled arrows are
the documented `disabledText` tokens; Subtle times are 10.47:1 light /
11.61:1 dark on the page. `ThemeTest` (16 JVM tests) asserts the exact new
extra tokens, the green bubble's green dominance and separation from every
existing surface, the unchanged Body text colours, the tick and body contrasts
on the green, the black/white navigation arrows with no surface, and the
separator/timestamp roles; `ThemeContentColorTest` (2 tests) asserts the
runtime light/dark values (`#DCF2E0`/`#1E3A2B`, `#1967D2`/`#8AB4F8`,
`#3C4043`/`#BDC1C6`, `#C5221F`/`#F28B82`, `#000000`/`#FFFFFF`,
`#5F6368`/`#9AA0A6`). The v1.1 token exceptions still apply: light Muted
`#80868B` is 3.68:1 on white and is used only for code line numbers/comments,
and light `outline` is a non-text boundary. The v1.1-v1.5 palette applies to
the Android app; host pairing/desktop pages keep their existing colours. The
system keyboard, status bar and notification shade or heads-up banner visible
in some screenshots are Android UI, not AgentLAN colours.

## 11. v1.5.1 control changes (mappings; v1.5.2 reuses them in section 12)

v1.5.1 adds no colour tokens and changes no existing role. The composer
autocomplete menu, its status rows and its candidate rows reuse `surface`
(tonal elevation 3dp, 14dp corner radius) with a 1dp `outlineVariant` border,
candidate names in `onSurface`, descriptions and status text in
`onSurfaceVariant`, and the selected candidate row on `surfaceVariant` with
`onSurface` text and SemiBold weight; no new colour is defined. The
`Expand`/`Collapse` toggle is a standard `TextButton` (`primary` content,
48dp target) placed above the composer; the expanded input keeps the existing
`surface` composer card and its 26dp radius. The code-block per-line gutter
and code rows keep the existing code background, syntax palette, Muted gutter
and `outlineVariant` card border. The menu's 216dp list cap and 14dp/8dp
candidate padding, the 75% expanded-height cap with its compact-height floor,
and the per-line row layout are geometry only. Contrast: the menu pairs
`onSurface`/`onSurfaceVariant` with the existing `surface`/`surfaceVariant`
and `outlineVariant` boundary recorded in section 2 (v1.1 palette), so no new
contrast pair is introduced and the documented Muted/outline exceptions are
unchanged. `ThemeTest` (16) and `ThemeContentColorTest` (2) continue to assert
the unchanged tokens. The v1.5.1 and v1.5.2 public screenshots use the same
dark-mode tokens as v1.5; the v1.5 measured values remain in the v1.5 record
(kept in repository history). The v1.1-v1.5.2 palette applies to the Android
app; host pairing/desktop pages keep their existing colours, and the system
keyboard, status bar and notification shade visible in some screenshots are
Android UI.

## 12. v1.5.2 control changes (no new tokens)

v1.5.2 adds no colour tokens and changes no existing role. The extended
composer autocomplete adds host-command rows with the same
`surface`/`surfaceVariant`/`outlineVariant`/`onSurface`/`onSurfaceVariant`
treatment as the v1.5.1 menu: the optional `label` replaces the `name` line in
`onSurface`, the description stays in `onSurfaceVariant`, and the selected row
keeps `surfaceVariant` with SemiBold text. A whole plan rendered from a
plan-mode tool call uses the existing `MarkdownView` prose/code colours
(`assistantProse`, `surfaceVariant` code background, the syntax palette,
`primary` links and the code palette), with no surrounding card, border or
new chrome; the plan row is ordinary transcript content. The DSH plan-review
sheet's Markdown `detail` uses the same `MarkdownView` tokens in place of the
previous plain `onSurfaceVariant` small text, and the command-output notice
reuses the existing dismissible `notice-card` (`surfaceVariant`/`onSurface`)
styling. The approval-sheet Markdown container keeps the sheet's `surface`
background and existing 6dp top padding. Geometry only: the plan row has no
extra padding beyond the transcript entry spacing, and the command notice is
the existing card. Contrast: all pairs are the v1.1 palette's
`onSurface`/`onSurfaceVariant` on `surface`/`surfaceVariant` plus the existing
Markdown/code pairs recorded in sections 2 and 7-11, so no new contrast pair
is introduced and the documented Muted/outline exceptions are unchanged.
`ThemeTest` (16) and `ThemeContentColorTest` (2) continue to assert the
unchanged tokens. The v1.1-v1.5.2 palette applies to the Android app; host
pairing/desktop pages keep their existing colours.

## 13. v1.6 DSH 0.4 controls (no new tokens)

v1.6 adds no colour tokens and changes no existing role. The read-only DSH 0.4
Agent Teams surface reuses the existing palette: the top-bar `Team` chip and
the sheet header use `primary` for the enabled state and `onSurfaceVariant`
for the neutral/off state, with `error` for failures and `surface`/`surfaceVariant`
for the sheet and group surfaces; member statuses reuse the existing active,
completed and muted roles (`primary`, `extra.success` and `onSurfaceVariant`)
already used by agent-update rows. Task rows use `onSurface` for subject and
description, `onSurfaceVariant` for metadata, blockers and warnings, and the
existing `extra.success` for Ready. The chip has the same 48dp target and
label typography as the other top-bar actions, and the sheet follows the
existing modal sheet geometry and 6dp spacing.

The v1.6 generic tool cards reuse the existing collapsed tool-row colours,
monospace code palette and notice/error styling; the extra Arguments/Output
Show-all rows use the existing transcript action treatment. Attachment
references, truncation notices and copied terminal/tool text use the same
`onSurfaceVariant`/`onSurface` roles, with no new chrome beyond the existing
card and button shapes. Plan Markdown, plan-review Markdown, work-details rows,
approvals and the rest of the app keep the v1.1-v1.5.2 mappings in sections
2 and 7-12. `ThemeTest` and `ThemeContentColorTest` continue to assert the
existing tokens; the Team sheet and generic tool rendering reuse the roles
above without introducing a new token. The v1.1-v1.6 palette applies to the
Android app; host pairing/desktop pages keep their existing colours.

## 14. v1.6.1 controls (no new tokens)

v1.6.1 adds no colour tokens and changes no existing role. The composer
long-press menu is a Material 3 `DropdownMenu` using the existing
`surface`/tonal-elevation menu container, `onSurface` row text and the existing
`extra.disabledText` for disabled Queue/Steer/Stop rows; it introduces no menu
colours or contrast pair. The primary button keeps its 48dp target and glyph
sizing: the Send glyph uses `onSurface` when enabled, the Stop glyph uses
`primary`, both use `extra.disabledText` when disabled, and the existing
`primary` circular progress indicator covers sending/stopping. Chat-list
pull-to-refresh uses Material 3's pull-to-refresh indicator defaults from the
existing colour scheme, with the same `pull-refresh-indicator` placement at the
top of the list; the top-right refresh arrow keeps its existing top-bar icon
colour, and its 800 ms rotation is geometry only. Removing the Theme title and
System/Light/Dark rows from the server menu removes controls; the Settings >
Appearance theme rows keep their existing colours. Chronological Work details
groups reuse the existing group-header roles (Accent only while running,
neutral Subtle when settled), chevron, 1dp `outlineVariant` separator and
Body/Markdown assistant prose; hidden and revealed temporary replies are normal
assistant rows with no new chrome. The `Replies After Collapse` and `Send while
working` rows reuse the existing `SettingsPickerRow` and picker-sheet tokens.

All pairs are the v1.1 palette's existing `onSurface`/`onSurfaceVariant` on
`surface`/`surfaceVariant`, `primary` accents and the Work details/assistant
prose pairs recorded in sections 2 and 7-13, so no new contrast pair is
introduced and the documented Muted/outline exceptions are unchanged.
`ThemeTest` and `ThemeContentColorTest` continue to assert the existing tokens.
The v1.1-v1.6.1 palette applies to the Android app; host pairing/desktop pages
keep their existing colours.
