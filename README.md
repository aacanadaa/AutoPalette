# AutoPalette (Client-Side)

**English** · [中文](README.zh.md) · [Français](README.fr.md) · [日本語](README.ja.md) · [한국어](README.ko.md)

[![Modrinth](https://img.shields.io/modrinth/v/autopalette?label=Modrinth&logo=modrinth)](https://modrinth.com/mod/autopalette)
[![CurseForge](https://img.shields.io/curseforge/v/1577747?label=CurseForge&logo=curseforge&color=F16436)](https://www.curseforge.com/minecraft/mc-mods/artmap-autopalette)
[![Minecraft](https://img.shields.io/modrinth/game-versions/autopalette?label=Minecraft)](https://modrinth.com/mod/autopalette/versions)
[![Downloads](https://img.shields.io/modrinth/dt/autopalette?label=Downloads&logo=modrinth)](https://modrinth.com/mod/autopalette)
[![CurseForge Downloads](https://img.shields.io/curseforge/dt/1577747?label=Downloads&logo=curseforge&color=F16436)](https://www.curseforge.com/minecraft/mc-mods/artmap-autopalette)
[![License](https://img.shields.io/badge/License-Apache_2.0-blue.svg)](LICENSE)
[![Ko-fi](https://img.shields.io/badge/Ko--fi-Support%20me-ff5e5b?logo=kofi&logoColor=white)](https://ko-fi.com/suoim)

Tired of sitting at an easel for hours, clicking pixel-by-pixel with dyes, just to paint a custom image in Minecraft?

**AutoPalette v2.0.1** is a client-side Fabric mod for **Minecraft 26.3** that automates painting custom images on server-side ArtMap (or DFArt) easels — featuring a frosted-glass auto-scaling GUI, 19 dithering and color-matching modes, persistent caching, a built-in full-resolution image splitter, smart material highlighting, and Discord webhook notifications.

---

## Screenshots

### Main Panel (Settings, Folder Browser & Live Preview)
![AutoPalette Main Panel](https://raw.githubusercontent.com/aacanadaa/AutoPalette/main/docs/screenshots/main-panel.png)

### Materials Grid & Inventory Tracking
![AutoPalette Materials Grid](https://raw.githubusercontent.com/aacanadaa/AutoPalette/main/docs/screenshots/materials-grid.png)

### Dithering Picker (19 Modes)
![AutoPalette Dithering Picker](https://raw.githubusercontent.com/aacanadaa/AutoPalette/main/docs/screenshots/dithering-picker.png)

### Multi-ArtMap Image Splitter
![AutoPalette Image Splitter](https://raw.githubusercontent.com/aacanadaa/AutoPalette/main/docs/screenshots/image-splitter.png)

### Discord Webhook Settings
![AutoPalette Discord Webhook Settings](https://raw.githubusercontent.com/aacanadaa/AutoPalette/main/docs/screenshots/discord-webhook.png)

---

## Features

* **Frosted-Glass Responsive UI**: Press `H` (customizable in Controls) to open the centered dashboard. Uses Minecraft's native menu background blur and automatically scales cleanly on **Default / Auto GUI Scale** across 720p, 1080p, 1440p, 4K, and small windows.
* **Persistent Cache & Settings**: Your loaded ArtMap, mapped preview, materials list, dithering settings, active folder, and highlight state are saved to `config/autopalette/` (`config.json` + `cache/`). Closing the GUI or restarting Minecraft never wipes your active painting until you pick a new image or click **Clear ArtMap**.
* **19 Dithering & Color-Matching Modes**:
  * **No Dithering (4):** `None: RGB Nearest`, `None: Perceptual` (Redmean), `None: CIELAB`, `None: Posterized`
  * **Error Diffusion (8):** `Floyd-Steinberg`, `Atkinson`, `Jarvis-Judice-Ninke`, `Stucki`, `Burkes`, `Sierra (3-Row)`, `Sierra Two-Row`, `Sierra Lite` (with **Serpentine** scanning toggle)
  * **Ordered / Pattern (5):** `Bayer 2x2`, `Bayer 4x4`, `Bayer 8x8`, `Bayer 16x16`, `Halftone Dot 4x4`
  * **Noise (2):** `Interleaved Noise`, `Random Noise`
  * Plus **Strength** (`25%`–`150%`), **Color Metric** (`RGB` / `Redmean` / `CIELAB`), **Dyes Only**, **Max Colors** (`All`, `32`, `16`, `8`), and selectable canvas sizes (`32×32`, `64×64`, `128×128`) with `Fit` / `Fill` / `Stretch`.
* **Direct Upload, Folder Browser & Toggleable Thumbnails**:
  * Click **Upload** to pick an image from anywhere on your computer using the native file dialog (copies directly into the active subfolder inside `config/autopalette/images/`).
  * Navigate subfolders with `.. (Up folder)` and `[D]` entries, browse with mouse-wheel scrolling, and toggle off-thread thumbnail previews with **Img: ON/OFF**.
  * Supports `.png`, `.jpg`, `.jpeg`, `.bmp`, and `.gif` (case-insensitive) plus an **Open** folder button.
* **Compact 2-Column Materials Grid & Highlighting**:
  * Shows up to **14 materials at once** with live `have/need` color-coded counts (green/yellow/red), hover tooltips (exact counts + stacks + remainder), **All / Missing** filter toggle, and **Export** to TXT/CSV + clipboard.
  * Toggle **Highlight** to outline all needed items in green inside chests and inventories — or click any material tile to focus-highlight just that single item in **gold**.
  * Treats **coal/charcoal** and **white dye/bone meal** interchangeably for both highlighting and painting.
* **Built-In Full-Resolution Image Splitter**:
  * Click **Image Splitter** at the bottom of the panel to slice large images into multi-ArtMap murals (`1–10` cols × `1–10` rows, plus presets `2x2`, `2x3`, `3x2`, `3x3`, `4x2`).
  * Choose a source image *without* cluttering `config/autopalette/images/` with the unsplit original.
  * Pick **Fill / Crop**, **Fit / Pad**, or **Stretch**, preview the exact cut grid in crisp high-DPI, and save full-resolution tiles (with `layout.txt`) directly into a new subfolder inside `config/autopalette/images/`.
* **Discord Webhook Notifications**:
  * Click **Webhook** at the bottom of the panel to configure, paste, test, and persist a Discord webhook URL.
  * Supports notifications for **Painting Finished**, **Missing Material**, and **Stop / Error**, with optional stats (canvas, dithering, pixels, passes, elapsed time, player, server), custom sender name, and optional mention/ping (`@here` or `<@userID>`).
* **Reliable Auto-Painting**:
  * **Pause / Resume** and **Stop** controls, accurate click-based progress bar (`0–100%`), smart pixel skipping, multiple paint orders (`Snake`, `Row by Row`, `Column by Column`, `Color-Optimized`), optional **Verify** passes, and **Auto-Save** (`/artmap save <name>`).

---

## How to Use

1. **Open AutoPalette**: Sit on an ArtMap easel (or stand nearby to prep) and press **`H`**.
2. **Import an Image**: Click **Upload** to copy an image into `config/autopalette/images/`, drop files directly into that folder, or use **Image Splitter** to split a large photo into a subfolder of tiles.
3. **Adjust Settings**: Pick a dithering mode, canvas size (`32×32`, `64×64`, `128×128`), fit mode, color limit, delay, and paint order while checking the live **Mapped / Original** preview.
4. **Gather Materials**: Switch to the **Mats** tab to view live `have/need` counts. Enable **Highlight** (or click a single tile to focus it in gold) so needed items stand out inside chests and inventories.
5. **Configure Webhook (Optional)**: Click **Webhook**, paste your Discord webhook URL, click **Test Webhook**, and **Save & Back**.
6. **Draw**: Sit on the easel and click **START DRAWING**!

---

## Dependencies & Compatibility

* **Platform**: Fabric
* **Minecraft Version**: `26.3`
* **Java**: `25+`
* **Dependencies**: Fabric Loader (`>=0.20.0`) and Fabric API (`0.167.0+26.3`).
* **Server Compatibility**: Works on servers running ArtMap or DFArt plugins.

---

## Building from Source

```bash
git clone https://github.com/aacanadaa/AutoPalette.git
cd AutoPalette
./gradlew build
```

*(On Windows, run `gradlew.bat build`.)*

The compiled JAR will be output to `build/libs/AutoPalette-2.0.1+26.3.jar`.

---

## Configuration & Storage

All persistent files live under `.minecraft/config/autopalette/`:
* `config.json` — settings, webhook configuration, UI preferences, splitter defaults, and highlight state.
* `images/` — image library and subfolders (including generated splitter mural folders).
* `cache/` — cached active ArtMap metadata and compact grid data (`active_artmap.json`, `active_grid.bin`).
* `exports/` — exported material lists (`.txt` and `.csv`).

---

## License

This project is licensed under the [Apache License 2.0](LICENSE).

*Disclaimer: This is a client-side utility mod. Please check your server's rules regarding automation before using it on public multiplayer networks. This is though, on the official mod list of DemocracyCraft. *
