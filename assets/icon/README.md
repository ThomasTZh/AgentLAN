# AgentLAN icon assets

Original AgentLAN launcher artwork: a flat monochrome lazy-robot glyph. It was
generated locally for AgentLAN with the local Qwen Image 2.1 Turbo model (Sakura
Qwen Image 2.1 Turbo deployment) and selected by the user for the app icon. No
reference images, third-party images, text, logos, watermarks or UI copy were
used.

**v1.1, v1.2, v1.3 and v1.4:** the launcher icon and all assets in this
directory are unchanged from v1.0. The icon's `#57c896` / `#0b1a14` colours are
a documented exception to the app palette (which applies to the Android UI
screens, not the launcher artwork). The v1.1, v1.2, v1.3 and v1.4 builds keep
the same adaptive icon XML layers (`background`, `foreground`, `<monochrome>`)
and the same 15 density PNGs; the v1.3 release check measured 0 non-gray pixels
of 47,873 in the monochrome layers, the v1.4 release APK's 15/15 launcher
layers render identically to the monochrome/dark assets (0 archived previous
artwork matches), and the v1.0 device icon verification remains the record
(see [docs/verification/README.md](../../docs/verification/README.md)).

## Artwork

A single-colour line-art glyph of a robot agent reclining on a sofa: a head with
an antenna and one eye, one arm hanging over the front of the sofa, the other
hand holding a phone up in front of its chest, and legs stretched out along the
seat. The glyph is prepared in two surface variants:

- **Left / default (dark surface):** mint glyph `#57c896` on dark surface
  `#0b1a14`.
- **Right / alternative (light surface):** dark-green glyph `#082a1c` on light
  surface `#e8eee9`.

The character is unchanged from the selected source glyph: one head, two arms
(two elbows, two hands), two legs, exactly one knee per leg (one pair, two knees
total), and one visible foot silhouette where the two legs converge in the flat
side view. No limbs were added or redesigned when preparing these assets.

## Both light/dark variants: default and alternative

Both complete asset sets are prepared:

- **Default (dark surface):** `monochrome/dark/`, wired into the app as
  `@drawable/ic_launcher_agentlan`.
- **Alternative (light surface):** `monochrome/light/`, kept in this directory
  as the alternative asset set and not wired into the app.

The app has no night-qualified icon resources. Android launchers load an app
icon with their own configuration and cache it, so night-qualified icon
resources do not follow the in-app Light/Dark override and are not a supported
icon theming mechanism; the device check also showed that the launcher does
not switch app icons when the system colour scheme changes. The dark-surface
variant is therefore the single shipped launcher icon and the light-surface
set remains an alternative. Both sets include the white alpha `<monochrome>`
layer, which the app wires for Android 13+ themed icons; the launcher tints it
with the user's theme colour (verified on the ASUS launcher).

## Files

| File | Purpose |
| --- | --- |
| `monochrome/dark/lazy-robot-monochrome-dark-1024.png` | Default (left) full-resolution icon, 1024 x 1024: mint `#57c896` on `#0b1a14`. |
| `monochrome/dark/adaptive/ic_launcher_agentlan_foreground-432.png` | Default adaptive foreground: mint glyph on transparency, 432 x 432 RGBA (108dp at xxxhdpi). |
| `monochrome/dark/adaptive/ic_launcher_agentlan_background-432.png` | Default adaptive background: solid `#0b1a14`, 432 x 432 RGB. |
| `monochrome/dark/adaptive/ic_launcher_agentlan_monochrome-432.png` | Themed-icon layer: white alpha glyph, 432 x 432 RGBA (same for both variants). |
| `monochrome/dark/adaptive/drawable-mdpi/` ... `drawable-xxxhdpi/` | 108, 162, 216, 324 and 432 px density exports of all three layers. |
| `monochrome/light/lazy-robot-monochrome-light-1024.png` | Alternative (right) full-resolution icon, 1024 x 1024: dark-green `#082a1c` on `#e8eee9`. |
| `monochrome/light/adaptive/ic_launcher_agentlan_foreground-432.png` | Alternative adaptive foreground: dark-green glyph on transparency. |
| `monochrome/light/adaptive/ic_launcher_agentlan_background-432.png` | Alternative adaptive background: solid `#e8eee9`. |
| `monochrome/light/adaptive/ic_launcher_agentlan_monochrome-432.png` | Themed-icon layer for the alternative set. |
| `monochrome/light/adaptive/drawable-mdpi/` ... `drawable-xxxhdpi/` | Density exports of the alternative layers. |
| `monochrome/glyph/lazy-robot-monochrome-glyph-1024.png` | Full-resolution white alpha glyph on transparency (tintable master). |
| `previews/monochrome-variants.png` | Side-by-side dark/default and light/alternative preview matching the selected preview. |
| `previews/monochrome-adaptive-preview.png` | Circle and squircle mask previews at 144, 96 and 48 px on dark and light surfaces. |
| `previews/monochrome-sizes.png` | Readability check at 512, 192, 96 and 48 px for both variants. |
| `generation.json` | Machine-readable provenance: source glyph, settings, variants, anatomy check and SHA-256 of every asset. |
| `generation-record.md` | Human-readable provenance record with the model, derivation, anatomy audit and final hashes. |

## Android integration notes

- Adaptive canvas: 108dp x 108dp (432px at xxxhdpi). The glyph is centred and
  fits inside a 63dp-diameter circle, inside the 66dp adaptive-icon safe zone,
  so common launcher masks show the complete glyph.
- Layers: `foreground` is RGBA (glyph on transparency); `background` is an
  opaque solid colour; `monochrome` is a white alpha glyph for Android 13+
  themed icons.
- App wiring: the `monochrome/dark/adaptive/drawable-<density>/` PNGs are
  copied byte-for-byte into the app's `res/drawable-<density>/`, and
  `res/drawable-v26/ic_launcher_agentlan.xml` points its `<background>`,
  `<foreground>` and `<monochrome>` elements at those drawables. The manifest
  uses the adaptive icon for both `icon` and `roundIcon`.
- Light alternative: the matching `monochrome/light/adaptive/` set mirrors the
  dark set with `#e8eee9` background and `#082a1c` glyph; it is not wired.
- The 15 launcher PNGs in the app resources were verified against this
  directory and `generation.json`, and the installed v1.0 APK was checked layer
  by layer.
- `minSdk 29` resolves the adaptive icon on every supported device.

## Generation record

- Source glyph: flat monochrome robot-on-sofa glyph candidate **M2**, seed
  **20261241**, generated locally with Qwen Image 2.1 Turbo (`qwen_image21`
  architecture; local Sakura Qwen Image 2.1 Turbo deployment, repository
  `webmp3/Sakura-Qwen-Image-2.1-Turbo-Uncensored-GGUF`, revision
  `583e2bf97f2df7b6e194df07a2f4d8185d7989c1`). The model weights are not redistributed in
  this repository and remain under their own Qwen Research License.
- Components:
- `Sakura-Image-2.1-Turbo-Q4_K_M-3.77GiB.gguf` (diffusion), SHA-256 `69cba542d67cfac5527cf466400bc0e8615f928c2074624c99120c36366f2961`
- `Sakura-TextEncoder-Qwen3VL-8B-Uncensored-bf16.safetensors` (text_encoder), SHA-256 `998df88aa21b4cfae5053c9d37ec6040ba29566859b8e7d1619f8c9fd27e820d`
- `qwen_image_2.1_vae_bf16.safetensors` (vae), SHA-256 `bb21f7473051e1ac368515dd3f2e15cd44d7a11748ee8823e1ddca3e4876b7c9`
- Runtime: ComfyUI 0.37.0 (`73c9bad4d21e7addbe1d13bc92eee0f1431b017d`) with
  pinned ComfyUI-GGUF (`373048b8403a7820620065210a691263d4da0a61`),
  PyTorch 2.13.0+cu130, Python 3.13.14.
- Workflow: text-to-image API graph, version `sakura-qwen-image-2.1-turbo-api-v1`
  (GGUF UNet, Qwen3-VL text encoder, VAE, `TextEncodeQwenImage21`,
  `QwenImage21Cache`, `EmptyLatentImage`, `RandomNoise`, `CFGGuider`,
  `KSamplerSelect`, `ManualSigmas`, `SamplerCustomAdvanced`, `VAEDecode`,
  `SaveImage`).
- Settings: 1024 x 1024, 8 Euler steps, CFG 1.0, manual sigmas `1.0, 0.978453, 0.95418, 0.926626, 0.89508, 0.845148, 0.704534, 0.414568, 0.0`,
  seed **20261241**, empty negative prompt (unused at CFG 1.0).
- Observed source run: 19.972 s, peak target-GPU VRAM
  14575 MiB.
- Derivation: the original M2 glyph source (white line art on black) was located
  in local working files. Its luminance was converted to a smooth anti-aliased
  alpha mask (smoothstep 0.30-0.80, 0.6 px blur), cropped to the visible bounds
  and centred inside a 63dp-diameter circle on the 108dp canvas. The same mask is
  rendered with the two colour pairs, and the 432px masters are exported at
  108-432 px. No redrawing, no added limbs and no generative post-processing
  were used; the preview raster was not used as a source.
- Selection: the user selected the monochrome lazy-robot glyph as the app
  icon. The final assets were rebuilt from the original M2 glyph source at full
  resolution; they were not extracted from the preview raster.
- Anatomy check: visual inspection of the full-resolution glyph and zoomed leg,
  knee and foot crops confirms one head, two arms with two elbows and two hands,
  two legs with one knee per leg (two knees total), and no extra limbs or joints.
- The image-generation service was not started for this asset-only step; the
  local image service and text LLM server remained stopped.

### Prompt (source glyph M2)

> Flat minimalist icon glyph: a solid pure white silhouette of a robot reclining lazily on a sofa, seen from the side, its head tilted back against the sofa cushion, one arm hanging limply over the edge of the sofa, legs stretched out, holding a smartphone up in front of its chest; simple bold shapes, crisp clean edges, pure white on a solid pure black background, no shading, no gradient, no outline, no texture, no interior detail, no text, no logo, no watermark, centered with generous black margins on all four sides.

## Provenance

- All shipped PNGs are deterministic Pillow derivatives of the original M2 glyph
  mask: luminance-to-alpha conversion, crop/centre scaling to the 63dp circle,
  colour compositing for the two variants, and LANCZOS density exports. No
  generative post-processing and no external image tool were used.
- The full-resolution variants are 1024 x 1024 colour composites:
  `monochrome/dark/lazy-robot-monochrome-dark-1024.png` (SHA-256
  `b1c34632f5c194a085e17d5d9570960f9da46ba006a60a926c809c7d5c0e1689`) and
  `monochrome/light/lazy-robot-monochrome-light-1024.png` (SHA-256
  `e489a90295de527b9e3e42d9190a86bbf55581a7925fbfc744759bcd6dff603f`).
- SHA-256 hashes, dimensions and byte counts for every file are in
  `generation.json`.
