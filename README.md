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

Press `H` to open the GUI, `J` to pause/resume, and `K` to stop (all rebindable in Controls). Load an image, preview how it maps to Minecraft's palette, check materials, and paint single artworks or full folder batches.

## Screenshots

### Main panel
![Main panel](https://raw.githubusercontent.com/aacanadaa/AutoPalette/main/docs/screenshots/main-panel.png)

### Folder preview
![Folder preview](https://raw.githubusercontent.com/aacanadaa/AutoPalette/main/docs/screenshots/folder-preview.png)

### Auto & batch
![Auto & batch](https://raw.githubusercontent.com/aacanadaa/AutoPalette/main/docs/screenshots/auto-tab.png)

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
- Pick from 19 dithering and color-matching modes (nearest color, Floyd-Steinberg, Atkinson, Jarvis-Judice-Ninke, Stucki, Burkes, Sierra, Bayer, halftone, and noise) with strength, color metric (`RGB`, `Redmean`, `CIELAB`), color limits (`All`, `32`, `16`, `8`), dyes-only mode, `32x32` / `64x64` / `128x128` canvases (`Fit`, `Fill`, `Stretch`), and a Palette Filter (`All`, `Disable`, or `Allowed Only` modes, `From Inv` / `Basic 16` presets, and independent coal/feather shading toggles).
- Track required materials against your inventory (including Infinite Paint `1x` mode), filter to missing items, export lists to TXT or CSV, and highlight needed items in chests and inventories (left-click to focus one item, right-click to disable it and remap).
- Split large images into multi-canvas murals up to `100x100` with numeric inputs, Shift-click `±5`, async splitting, and a `layout.txt` reference.
- Open **Folder View** for a full-folder mosaic preview that auto-detects `r<row>_c<col>` tiles and `layout.txt` (with manual `Cols × Rows` override), supports zoom/pan and click-to-open tiles, includes a collapsible live dithering/palette settings sidebar, and lets you blink-compare changes with `Pin A`.
- Paint with Turbo mode (`TURBO_AUTO`, `TURBO_BURST`, and classic delay) featuring closed-loop cooldown detection, `flowBrush` line compression, optional bucket pre-fill, paint orders (`Turbo-Optimized`, `Color-Optimized`, `Snake`, `Row by Row`, `Column by Column`), pause/resume (`J`), stop (`K`), live ETA, auto-verify + surgical repair, and save-slot-safe `/artmap save`.
- Automate full runs from the Auto tab: bind Supply and Output containers (with optional `NoLook` opening), auto-place blank canvases from offhand, auto-format titles (`<file>_<word>`), and run folder batches from any start tile or custom-picked subset with auto-remount and non-blocking error summaries.
- Keeps your loaded image, settings, and highlight state cached across GUI closes and restarts until you change images or click Clear.
- Optional Discord webhook alerts for finishes, missing materials, stops/errors, server disconnects or Minecraft closing, configurable progress milestones (default `50%`), optional timed heartbeats, batch logs, and ETA timestamps.

## Usage

1. Sit on an ArtMap or DFArt easel (or stand nearby to prep) and press `H`.
2. Click Upload to import an image, drop files into `.minecraft/config/autopalette/images/`, or use Image Splitter for multi-map murals.
3. Pick your canvas size, fit mode, dithering, palette filters, and paint settings while checking the preview or Folder View.
4. Open the Mats tab to check what you need. Turn on Highlight (or left-click a material) to spot needed items in chests and inventories, or right-click to disable a material.
5. Sit on the easel and click Start Drawing, or use the Auto tab to bind Supply/Output containers and run a folder batch.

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
