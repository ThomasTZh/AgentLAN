# AgentLAN icon generation record

This is the public provenance record for the AgentLAN launcher artwork in this
directory: the monochrome lazy-robot icon. The machine-readable version,
including the SHA-256 of every asset, is [`generation.json`](generation.json);
the artwork description and variant notes are in [`README.md`](README.md).

The source glyph was generated locally on the project machine with a local image
model. No external image-generation service, reference image, stock artwork,
third-party character art, logo, watermark or UI copy was used. The final
assets were rebuilt from the existing local M2 source; the image service was
not started for that step.

## Selected artwork

- Source glyph: candidate **M2**, a flat monochrome robot-on-sofa glyph
  (white line art on black), native 1024 x 1024 text-to-image generation.
- Seed: **20261241**.
- Prompt: see `sourceArtwork.prompt` in [`generation.json`](generation.json)
  and the prompt quoted in [`README.md`](README.md#prompt-source-glyph-m2).
- Selection: the user selected the monochrome lazy-robot glyph as the app
  icon. The original M2 source artwork was located in local working files and
  the final assets were rebuilt from it at full resolution; they were not
  extracted from the preview raster.
- Surface variants: left **dark-surface default** (`#0b1a14` surface, `#57c896`
  mint glyph) and right **light-surface alternative** (`#e8eee9` surface,
  `#082a1c` dark-green glyph).

## Both light/dark variants

Both complete asset sets are prepared: `monochrome/dark/` (default) and
`monochrome/light/` (alternative), each with a 1024 px composed icon, adaptive
foreground/background/monochrome masters, density exports (mdpi through
xxxhdpi) and the white alpha themed-icon layer.

The app wires only the dark-surface set. It exposes one adaptive icon resource
and has no night-qualified icon resources; Android launchers load and cache an
app icon with their own configuration, so night-qualified icon resources do
not follow the in-app Light/Dark override, and the device check confirmed the
launcher does not switch app icons when the system colour scheme changes. The
dark-surface variant is the shipped icon; the light-surface set stays an
alternative asset in this directory. The white alpha `<monochrome>` layer from
the shipped set is wired for Android 13+ themed icons and was verified on the
ASUS launcher.

## Anatomy audit (monochrome glyph)

Visual inspection of the full-resolution glyph and zoomed leg, knee and foot
crops found:

- 1 head (antenna, one eye, one ear circle);
- 2 arms, with one elbow and one hand each; the left arm hangs over the sofa
  front and the right hand holds the phone;
- 2 legs, each with exactly one knee joint: one raised/bent leg with the knee
  cap and one lower leg with the knee bend, so exactly one pair of knees (two
  knees total);
- 1 visible foot silhouette at the right where the two legs converge in the flat
  side view (the far foot is hidden behind the near one);
- no extra limbs, no extra joints and no third leg.

The character is unchanged from the selected source glyph; no limbs were added
or redesigned in preparing the assets. The audit crops are part of the local
working evidence and are not redistributed.

## Model, workflow and settings

- Model: local Qwen Image 2.1 Turbo image model (Qwen Image Turbo architecture
  `qwen_image21`; local Sakura Qwen Image 2.1 Turbo deployment, repository
  `webmp3/Sakura-Qwen-Image-2.1-Turbo-Uncensored-GGUF`, revision
  `583e2bf97f2df7b6e194df07a2f4d8185d7989c1`, upstream
  `Qwen/Qwen-Image-2.1-Turbo`). The model weights are not
  redistributed in this repository and remain under the
  Qwen Research License.
- Components:
- `Sakura-Image-2.1-Turbo-Q4_K_M-3.77GiB.gguf` (diffusion), SHA-256 `69cba542d67cfac5527cf466400bc0e8615f928c2074624c99120c36366f2961`
- `Sakura-TextEncoder-Qwen3VL-8B-Uncensored-bf16.safetensors` (text_encoder), SHA-256 `998df88aa21b4cfae5053c9d37ec6040ba29566859b8e7d1619f8c9fd27e820d`
- `qwen_image_2.1_vae_bf16.safetensors` (vae), SHA-256 `bb21f7473051e1ac368515dd3f2e15cd44d7a11748ee8823e1ddca3e4876b7c9`
- Runtime: ComfyUI 0.37.0 (revision
  `73c9bad4d21e7addbe1d13bc92eee0f1431b017d`) with pinned ComfyUI-GGUF
  (revision `373048b8403a7820620065210a691263d4da0a61`), PyTorch
  2.13.0+cu130, Python 3.13.14.
- Workflow: text-to-image API graph, version `sakura-qwen-image-2.1-turbo-api-v1`
  (GGUF UNet, Qwen3-VL text encoder, VAE, `TextEncodeQwenImage21`,
  `QwenImage21Cache`, `EmptyLatentImage`, `RandomNoise`, `CFGGuider`,
  `KSamplerSelect`, `ManualSigmas`, `SamplerCustomAdvanced`, `VAEDecode`,
  `SaveImage`).
- Settings for M2: 1024 x 1024, 8 Euler steps, CFG 1.0, manual sigmas
  `1.0, 0.978453, 0.95418, 0.926626, 0.89508, 0.845148, 0.704534, 0.414568, 0.0`, seed 20261241, empty negative prompt (unused at
  CFG 1.0).
- Observed source run: 19.972 s, peak GPU memory
  14575 MiB.

## Asset preparation

All delivered files are deterministic Pillow derivatives of the M2 glyph mask;
no generative post-processing was applied.

- The original M2 glyph source (white line art on black) was converted to an
  alpha mask: luminance smoothstep 0.30-0.80, 0.6 px Gaussian blur, crop to the
  visible bounds (alpha > 32), then centre-scale so every visible pixel lies
  inside a 63dp-diameter circle on the 108dp canvas (maximum radius 298.59 px at
  1024 and 126.09 px at 432; targets 298.67 and 126.0).
- `monochrome/glyph/lazy-robot-monochrome-glyph-1024.png`: the white alpha glyph
  on transparency, full-resolution tintable master.
- `monochrome/dark/lazy-robot-monochrome-dark-1024.png`: mint `#57c896` glyph on
  solid `#0b1a14`, 1024 x 1024 RGB.
- `monochrome/light/lazy-robot-monochrome-light-1024.png`: dark-green `#082a1c`
  glyph on solid `#e8eee9`, 1024 x 1024 RGB.
- Adaptive masters at 432 x 432 (108dp at xxxhdpi), for each variant:
  - foreground: tinted glyph on transparency (RGBA);
  - background: solid surface colour (RGB);
  - monochrome: white alpha glyph (RGBA), identical across variants.
- Density exports for `mdpi`, `hdpi`, `xhdpi`, `xxhdpi` and `xxxhdpi`
  (108, 162, 216, 324 and 432 px) of all three layers under
  `monochrome/<variant>/adaptive/drawable-<density>/`.
- Preview sheets: `previews/monochrome-variants.png` (side-by-side dark and
  light variants), `previews/monochrome-adaptive-preview.png` (circle and
  squircle masks at 144, 96 and 48 px) and `previews/monochrome-sizes.png`
  (512, 192, 96 and 48 px checks).

## Final deliverables

| File | Dimensions | Mode | Bytes | SHA-256 |
| --- | --- | --- | --- | --- |
| `monochrome/dark/adaptive/drawable-hdpi/ic_launcher_agentlan_background.png` | 162 x 162 | RGB | 324 | `02b1e734f0cad762043680622a8b04d66ab76ff8a8f9786e6d6026a8d487c83a` |
| `monochrome/dark/adaptive/drawable-hdpi/ic_launcher_agentlan_foreground.png` | 162 x 162 | RGBA | 7333 | `0a3f6c76177ecefcf022d328870181927161f2d5b8316088423bae733234acdc` |
| `monochrome/dark/adaptive/drawable-hdpi/ic_launcher_agentlan_monochrome.png` | 162 x 162 | RGBA | 4020 | `5f3770afeaba90cf6192412e9662d792e4120d1ad69b5c302a303e2599afadf9` |
| `monochrome/dark/adaptive/drawable-mdpi/ic_launcher_agentlan_background.png` | 108 x 108 | RGB | 217 | `86cbd14c1f57125ddb741daee2b75e7131467a8dd7ef4f6ea8a29740ed88f7a8` |
| `monochrome/dark/adaptive/drawable-mdpi/ic_launcher_agentlan_foreground.png` | 108 x 108 | RGBA | 4160 | `5bda6595c9980a24ccf4d5dbb484384f49fec4a9a06c697d5e6405a10430063a` |
| `monochrome/dark/adaptive/drawable-mdpi/ic_launcher_agentlan_monochrome.png` | 108 x 108 | RGBA | 2323 | `dc4c922d0e5cd2a1517e1aac73335977b544bff4853da04ccb3ba652dcd9e8a6` |
| `monochrome/dark/adaptive/drawable-xhdpi/ic_launcher_agentlan_background.png` | 216 x 216 | RGB | 468 | `f935aad8ede5654498c3bf123ae6bf2ffcd5c4a9604496cbeb281a0bb861a82b` |
| `monochrome/dark/adaptive/drawable-xhdpi/ic_launcher_agentlan_foreground.png` | 216 x 216 | RGBA | 11049 | `14c988fb6a92ef7a0aa107dcb99dc7c2acd51f6a529564d6cde1215d0c2d6dac` |
| `monochrome/dark/adaptive/drawable-xhdpi/ic_launcher_agentlan_monochrome.png` | 216 x 216 | RGBA | 5942 | `5c5f6ead86c1df2cf65856d47ae611fd6bde5d395f24517d81c4f2d17e7dff7c` |
| `monochrome/dark/adaptive/drawable-xxhdpi/ic_launcher_agentlan_background.png` | 324 x 324 | RGB | 761 | `41c547d6b601e84f1cf4fa8501c6979b783ad8923ae835f215c8c30eb288a91d` |
| `monochrome/dark/adaptive/drawable-xxhdpi/ic_launcher_agentlan_foreground.png` | 324 x 324 | RGBA | 19753 | `70ca409c9c8240b1cfe7221add01ceb668d3ae095ee4d342f9028451a2d19206` |
| `monochrome/dark/adaptive/drawable-xxhdpi/ic_launcher_agentlan_monochrome.png` | 324 x 324 | RGBA | 10508 | `dfa1f6dbded6e8f9540beae9c54d66ad9c67407c718de4e216529335bfc7fe32` |
| `monochrome/dark/adaptive/drawable-xxxhdpi/ic_launcher_agentlan_background.png` | 432 x 432 | RGB | 1173 | `f3128dc4c942727617d90fd1dd5e5ab8ca87ad3c40eb384953368976cea50e47` |
| `monochrome/dark/adaptive/drawable-xxxhdpi/ic_launcher_agentlan_foreground.png` | 432 x 432 | RGBA | 15373 | `2c40ac25bc09a97213395005a936f46df4477067fb0ece1edc4e01d30345baf2` |
| `monochrome/dark/adaptive/drawable-xxxhdpi/ic_launcher_agentlan_monochrome.png` | 432 x 432 | RGBA | 15223 | `0cbc3bb9ad21857e050b636d145cb403bfec17036061b15407f1a296fb3e3e2e` |
| `monochrome/dark/adaptive/ic_launcher_agentlan_background-432.png` | 432 x 432 | RGB | 1173 | `f3128dc4c942727617d90fd1dd5e5ab8ca87ad3c40eb384953368976cea50e47` |
| `monochrome/dark/adaptive/ic_launcher_agentlan_foreground-432.png` | 432 x 432 | RGBA | 15373 | `2c40ac25bc09a97213395005a936f46df4477067fb0ece1edc4e01d30345baf2` |
| `monochrome/dark/adaptive/ic_launcher_agentlan_monochrome-432.png` | 432 x 432 | RGBA | 15223 | `0cbc3bb9ad21857e050b636d145cb403bfec17036061b15407f1a296fb3e3e2e` |
| `monochrome/dark/lazy-robot-monochrome-dark-1024.png` | 1024 x 1024 | RGB | 60607 | `b1c34632f5c194a085e17d5d9570960f9da46ba006a60a926c809c7d5c0e1689` |
| `monochrome/glyph/lazy-robot-monochrome-glyph-1024.png` | 1024 x 1024 | RGBA | 46449 | `67e01ba94afedf598ada5df35b7f68b3afaaca371ecb0b3c2cae8a475dd63cb9` |
| `monochrome/light/adaptive/drawable-hdpi/ic_launcher_agentlan_background.png` | 162 x 162 | RGB | 324 | `0283aea9040d817f6f53fab6705f98986f432a61ff71a1c0da78e4a992658ee2` |
| `monochrome/light/adaptive/drawable-hdpi/ic_launcher_agentlan_foreground.png` | 162 x 162 | RGBA | 5861 | `9090a9f5d59bfbc1f2b36ae174e4092903f12a47582bef912ce3602b55837bad` |
| `monochrome/light/adaptive/drawable-hdpi/ic_launcher_agentlan_monochrome.png` | 162 x 162 | RGBA | 4020 | `5f3770afeaba90cf6192412e9662d792e4120d1ad69b5c302a303e2599afadf9` |
| `monochrome/light/adaptive/drawable-mdpi/ic_launcher_agentlan_background.png` | 108 x 108 | RGB | 217 | `d50041023f001cf2170c67ccb6415f73461fa632556636e76b367c08eb17e54e` |
| `monochrome/light/adaptive/drawable-mdpi/ic_launcher_agentlan_foreground.png` | 108 x 108 | RGBA | 3330 | `0fc7cc2d62285d53d074cd4c0221b91baf7414b8f9cb613bf98d2169e0e505be` |
| `monochrome/light/adaptive/drawable-mdpi/ic_launcher_agentlan_monochrome.png` | 108 x 108 | RGBA | 2323 | `dc4c922d0e5cd2a1517e1aac73335977b544bff4853da04ccb3ba652dcd9e8a6` |
| `monochrome/light/adaptive/drawable-xhdpi/ic_launcher_agentlan_background.png` | 216 x 216 | RGB | 468 | `1f7e81e8a53b29c9541bf20c9dbd82c5f6209dc9272b23a9da81afa18002f6c7` |
| `monochrome/light/adaptive/drawable-xhdpi/ic_launcher_agentlan_foreground.png` | 216 x 216 | RGBA | 8993 | `6f5ccb81d0d59e5f51e75ac32e9c8ca3ef3b3c574af0444766253ae09e7c0fab` |
| `monochrome/light/adaptive/drawable-xhdpi/ic_launcher_agentlan_monochrome.png` | 216 x 216 | RGBA | 5942 | `5c5f6ead86c1df2cf65856d47ae611fd6bde5d395f24517d81c4f2d17e7dff7c` |
| `monochrome/light/adaptive/drawable-xxhdpi/ic_launcher_agentlan_background.png` | 324 x 324 | RGB | 761 | `90f374804b392571063b4b0c4c626d53eea960f68627b8c33e4ce44a1c069268` |
| `monochrome/light/adaptive/drawable-xxhdpi/ic_launcher_agentlan_foreground.png` | 324 x 324 | RGBA | 16080 | `44f70b0e4412fce2704ef0335a67ea3309006134fefee4297a9862ac0746dd62` |
| `monochrome/light/adaptive/drawable-xxhdpi/ic_launcher_agentlan_monochrome.png` | 324 x 324 | RGBA | 10508 | `dfa1f6dbded6e8f9540beae9c54d66ad9c67407c718de4e216529335bfc7fe32` |
| `monochrome/light/adaptive/drawable-xxxhdpi/ic_launcher_agentlan_background.png` | 432 x 432 | RGB | 1173 | `2a1697b7859e8d91b7431c46dd137d625c6e4630b046add19b25277c0e73e2c3` |
| `monochrome/light/adaptive/drawable-xxxhdpi/ic_launcher_agentlan_foreground.png` | 432 x 432 | RGBA | 15279 | `e3110681ecc4357d0b5685eac5bf08ba8dbf781009b320df49d80b684d8248be` |
| `monochrome/light/adaptive/drawable-xxxhdpi/ic_launcher_agentlan_monochrome.png` | 432 x 432 | RGBA | 15223 | `0cbc3bb9ad21857e050b636d145cb403bfec17036061b15407f1a296fb3e3e2e` |
| `monochrome/light/adaptive/ic_launcher_agentlan_background-432.png` | 432 x 432 | RGB | 1173 | `2a1697b7859e8d91b7431c46dd137d625c6e4630b046add19b25277c0e73e2c3` |
| `monochrome/light/adaptive/ic_launcher_agentlan_foreground-432.png` | 432 x 432 | RGBA | 15279 | `e3110681ecc4357d0b5685eac5bf08ba8dbf781009b320df49d80b684d8248be` |
| `monochrome/light/adaptive/ic_launcher_agentlan_monochrome-432.png` | 432 x 432 | RGBA | 15223 | `0cbc3bb9ad21857e050b636d145cb403bfec17036061b15407f1a296fb3e3e2e` |
| `monochrome/light/lazy-robot-monochrome-light-1024.png` | 1024 x 1024 | RGB | 63021 | `e489a90295de527b9e3e42d9190a86bbf55581a7925fbfc744759bcd6dff603f` |
| `previews/monochrome-adaptive-preview.png` | 758 x 420 | RGB | 67624 | `71037abec24b0c6908bce671fdec524a2b714f1ee49b9c23412a659f382a4f55` |
| `previews/monochrome-sizes.png` | 1036 x 1180 | RGB | 103344 | `4ebce6b7ac34d45ca3dda5e5002be63dff433d3b7fdab85f1a76604dbd121f16` |
| `previews/monochrome-variants.png` | 904 x 472 | RGB | 55104 | `79ff9d89d1250a5d46c24d2fbb484fe9f8ddc14916bb6e9eeb3afabf7298418e` |

## Android integration

The app ships the default dark-surface set: the
`monochrome/dark/adaptive/drawable-<density>/` PNGs are copied byte-for-byte
into `app/src/main/res/drawable-<density>/`, and
`app/src/main/res/drawable-v26/ic_launcher_agentlan.xml` references the
foreground, background and monochrome drawables for both `icon` and
`roundIcon`. The light-surface alternative mirrors the same layout under
`monochrome/light/adaptive/` and is not wired. Both sets include the white
alpha `<monochrome>` layer for Android 13+ themed icons; the launcher tints it
with the user's theme colour. The background layers are solid colours
(`#0b1a14` and `#e8eee9`). The v1.0 APK was verified layer by layer against
`generation.json`.

## Limitations

- The model weights and their licence stay with the local image tooling and are
  not part of AgentLAN.
- The monochrome glyph is a flat line-art abstraction of the robot-on-sofa
  scene; the legs converge on one visible foot silhouette in the side view, as
  in the selected source and preview.
- Both variants are static assets. Android does not switch app icons by system
  theme, so only the dark-surface variant is wired and the light-surface set is
  an alternative asset.
- Only the selected M2 source glyph and its derivatives are part of the release;
  other locally generated candidates are not redistributed.
