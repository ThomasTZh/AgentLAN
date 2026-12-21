# AgentLAN icon assets

Part of [AgentLAN](../../README.md) · [Documentation](../../docs/README.md) · [Generation record](generation-record.md) · [Machine-readable provenance](generation.json)

Original AgentLAN launcher artwork: a flat monochrome lazy-robot glyph, generated locally with Qwen Image 2.1 Turbo (local Sakura deployment) and selected by the user; no reference images, third-party art, text, logos, watermarks or UI copy. Assets are unchanged from v1.0 in v1.1-v1.5; `#57c896` / `#0b1a14` is a documented exception to the Android app palette. Adaptive XML layers (`background`, `foreground`, `<monochrome>`) and 15 density PNGs are unchanged; v1.0 device checks remain the icon verification ([docs/verification/README.md](../../docs/verification/README.md)).

## Artwork and variants

A single-colour line-art robot reclining on a sofa: head with antenna and one eye, one arm over the sofa front, the other holding a phone, legs stretched out. Anatomy matches the selected source: one head, two arms (two elbows, two hands), two legs with one knee each, one visible foot silhouette where the legs converge in side view.

| Variant | Surface / glyph | Status |
| --- | --- | --- |
| Default (dark surface) | `#0b1a14` / `#57c896` | `monochrome/dark/`, wired as `@drawable/ic_launcher_agentlan` |
| Alternative (light surface) | `#e8eee9` / `#082a1c` | `monochrome/light/`, kept here, not wired |

No night-qualified icon resources: Android launchers load and cache app icons with their own configuration, so they do not follow the in-app Light/Dark override; the device check showed no system-theme icon switch. Both sets include the white-alpha `<monochrome>` layer wired for Android 13+ themed icons, which the launcher tints with the user's theme colour.

## Files

| File | Purpose |
| --- | --- |
| `monochrome/dark/lazy-robot-monochrome-dark-1024.png` | Default 1024 x 1024 icon: mint `#57c896` on `#0b1a14` |
| `monochrome/light/lazy-robot-monochrome-light-1024.png` | Alternative 1024 x 1024 icon: dark-green `#082a1c` on `#e8eee9` |
| `monochrome/{dark,light}/adaptive/ic_launcher_agentlan_{foreground,background,monochrome}-432.png` | Adaptive masters per variant: glyph on transparency, solid surface, white-alpha themed layer (432 x 432) |
| `monochrome/{dark,light}/adaptive/drawable-{mdpi,xhdpi,xxhdpi,xxxhdpi}/` | Density exports of the three layers at 108, 162, 216, 324 and 432 px |
| `monochrome/glyph/lazy-robot-monochrome-glyph-1024.png` | White alpha glyph on transparency (tintable master) |
| `previews/monochrome-variants.png` | Side-by-side dark/default and light/alternative preview |
| `previews/monochrome-adaptive-preview.png` | Circle and squircle masks at 144, 96 and 48 px on both surfaces |
| `previews/monochrome-sizes.png` | Readability at 512, 192, 96 and 48 px for both variants |
| `generation.json` | Source glyph, settings, variants, anatomy check and SHA-256 of every asset |
| `generation-record.md` | Human-readable provenance: model, derivation, anatomy audit and hashes |

## Android integration

- Adaptive canvas 108 dp x 108 dp (432 px at xxxhdpi); glyph centred in a 63 dp-diameter circle inside the 66 dp safe zone, so common launcher masks show the complete glyph.
- Layers: `foreground` RGBA glyph on transparency; `background` opaque solid colour; `monochrome` white alpha glyph for Android 13+ themed icons.
- The `monochrome/dark/adaptive/drawable-<density>/` PNGs are copied byte-for-byte into the app's `res/drawable-<density>/`; `res/drawable-v26/ic_launcher_agentlan.xml` points `<background>`, `<foreground>` and `<monochrome>` at them. The manifest uses the adaptive icon for `icon` and `roundIcon`; `minSdk 29` resolves it on every supported device. The light alternative is not wired.

## Generation record

| Field | Value |
| --- | --- |
| Source glyph | Candidate **M2**, white line art on black, 1024 x 1024 text-to-image generation; seed **20261241** |
| Model | Qwen Image 2.1 Turbo (local Sakura deployment); weights not redistributed, Qwen Research License |
| Derivation | M2 luminance to anti-aliased alpha (smoothstep 0.30-0.80, 0.6 px blur), cropped and centred in the 63 dp circle, composited in both colour pairs, LANCZOS exports at 108-432 px; no redrawing or generative post-processing |
| Anatomy | One head, two arms (two elbows, two hands), two legs with one knee each, one visible foot |
| Provenance | Settings, components, run details and all hashes: [generation-record.md](generation-record.md), [generation.json](generation.json). 1024 composites: dark `b1c34632f5c194a085e17d5d9570960f9da46ba006a60a926c809c7d5c0e1689`, light `e489a90295de527b9e3e42d9190a86bbf55581a7925fbfc744759bcd6dff603f` |

The final assets were rebuilt from the original M2 glyph source at full resolution, not extracted from the preview raster. All shipped PNGs are deterministic Pillow derivatives of that mask; no external image tool and no image-generation service was used for this asset-only step.

### Prompt (source glyph M2)

> Flat minimalist icon glyph: a solid pure white silhouette of a robot reclining lazily on a sofa, seen from the side, its head tilted back against the sofa cushion, one arm hanging limply over the edge of the sofa, legs stretched out, holding a smartphone up in front of its chest; simple bold shapes, crisp clean edges, pure white on a solid pure black background, no shading, no gradient, no outline, no texture, no interior detail, no text, no logo, no watermark, centered with generous black margins on all four sides.

Original artwork and derivatives are MIT-licensed with AgentLAN (see [LICENSE](../../LICENSE)).
