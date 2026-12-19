# AutoPalette

**English** · [中文](README.zh.md) · [Français](README.fr.md) · [日本語](README.ja.md) · [한국어](README.ko.md)

[![Modrinth](https://img.shields.io/modrinth/v/autopalette?label=Modrinth&logo=modrinth)](https://modrinth.com/mod/autopalette)
[![CurseForge](https://img.shields.io/curseforge/v/1577747?label=CurseForge&logo=curseforge&color=F16436)](https://www.curseforge.com/minecraft/mc-mods/artmap-autopalette)
[![Minecraft](https://img.shields.io/modrinth/game-versions/autopalette?label=Minecraft)](https://modrinth.com/mod/autopalette/versions)
[![Downloads](https://img.shields.io/modrinth/dt/autopalette?label=Downloads&logo=modrinth)](https://modrinth.com/mod/autopalette)
[![CurseForge Downloads](https://img.shields.io/curseforge/dt/1577747?label=Downloads&logo=curseforge&color=F16436)](https://www.curseforge.com/minecraft/mc-mods/artmap-autopalette)
[![License](https://img.shields.io/badge/License-Apache_2.0-blue.svg)](LICENSE)
[![Ko-fi](https://img.shields.io/badge/Ko--fi-Support%20me-ff5e5b?logo=kofi&logoColor=white)](https://ko-fi.com/suoim)

Client-side Fabric mod for Minecraft 26.3 that automates painting images onto ArtMap and DFArt easels.

Press `H` (rebindable in Controls) to load an image, preview how it maps to Minecraft's palette, check what materials you need, and start painting.

## Screenshots

### Main panel
![Main panel](https://raw.githubusercontent.com/aacanadaa/AutoPalette/main/docs/screenshots/main-panel.png)

### Materials
![Materials](https://raw.githubusercontent.com/aacanadaa/AutoPalette/main/docs/screenshots/materials-grid.png)

### Dithering
![Dithering](https://raw.githubusercontent.com/aacanadaa/AutoPalette/main/docs/screenshots/dithering-picker.png)

### Image splitter
![Image splitter](https://raw.githubusercontent.com/aacanadaa/AutoPalette/main/docs/screenshots/image-splitter.png)

### Discord webhook
![Discord webhook](https://raw.githubusercontent.com/aacanadaa/AutoPalette/main/docs/screenshots/discord-webhook.png)

## What it does

- Load PNG, JPG, BMP, or GIF images from `.minecraft/config/autopalette/images/` (including subfolders) or import files directly with the Upload button.
- Pick from 19 dithering and color-matching modes (nearest color, Floyd-Steinberg, Atkinson, Jarvis-Judice-Ninke, Stucki, Burkes, Sierra, Bayer, halftone, and noise) with adjustable strength, color metric (`RGB`, `Redmean`, `CIELAB`), color limits (`All`, `32`, `16`, `8`), dyes-only mode, and `32x32` / `64x64` / `128x128` canvases (`Fit`, `Fill`, `Stretch`).
- Track required materials against your inventory, filter to missing items, export lists to TXT or CSV, and highlight needed items in chests and inventories (click a material to focus just that item). White dye and bone meal are treated interchangeably; charcoal (dark brown dye) and coal (darkening tool) are tracked separately.
- Split large images into multi-canvas murals (up to 10x10) saved into a subfolder with a `layout.txt` reference.
- Paint with pause/resume, configurable paint order (`Snake`, `Row by Row`, `Column by Column`, `Color-Optimized`), skipping of pixels that already match, optional verify passes, and `/artmap save` auto-save.
- Keeps your loaded image, settings, and highlight state cached across GUI closes and restarts until you change images or click Clear ArtMap.
- Optional Discord webhook notifications when a painting finishes, runs out of materials, or stops.

## Usage

1. Sit on an ArtMap or DFArt easel (or stand nearby to prep) and press `H`.
2. Click Upload to import an image, drop files into `.minecraft/config/autopalette/images/`, or use Image Splitter for multi-map murals.
3. Pick your canvas size, fit mode, dithering, and paint settings while checking the preview.
4. Open the Mats tab to check what you need. Turn on Highlight (or click a single material) to spot needed items in chests and inventories.
5. Sit on the easel and click Start Drawing.

## Requirements

- Minecraft 26.3
- Fabric Loader `>=0.20.0`
- Fabric API
- Java 25+
- A server running ArtMap or DFArt

## Config & files

Stored under `.minecraft/config/autopalette/`:

- `config.json`: settings, webhook config, and highlight state
- `images/`: image library and split mural folders
- `cache/`: active canvas metadata and pixel grid (`active_artmap.json`, `active_grid.bin`)
- `exports/`: exported material lists (`.txt`, `.csv`)

## Building

```bash
git clone https://github.com/aacanadaa/AutoPalette.git
cd AutoPalette
./gradlew build
```

On Windows, use `gradlew.bat build`. The output jar is in `build/libs/`.

## License

Licensed under the [Apache License 2.0](LICENSE) (see [NOTICE](NOTICE) for third-party port notices).

Check your server's rules on client-side automation before using this mod in multiplayer. AutoPalette is on the official mod list for DemocracyCraft.
