# AutoPalette

[English](README.md) · [中文](README.zh.md) · **Français** · [日本語](README.ja.md) · [한국어](README.ko.md)

[![Modrinth](https://img.shields.io/modrinth/v/autopalette?label=Modrinth&logo=modrinth)](https://modrinth.com/mod/autopalette)
[![CurseForge](https://img.shields.io/curseforge/v/1577747?label=CurseForge&logo=curseforge&color=F16436)](https://www.curseforge.com/minecraft/mc-mods/artmap-autopalette)
[![Minecraft](https://img.shields.io/modrinth/game-versions/autopalette?label=Minecraft)](https://modrinth.com/mod/autopalette/versions)
[![Downloads](https://img.shields.io/modrinth/dt/autopalette?label=Downloads&logo=modrinth)](https://modrinth.com/mod/autopalette)
[![CurseForge Downloads](https://img.shields.io/curseforge/dt/1577747?label=Downloads&logo=curseforge&color=F16436)](https://www.curseforge.com/minecraft/mc-mods/artmap-autopalette)
[![License](https://img.shields.io/badge/License-Apache_2.0-blue.svg)](LICENSE)
[![Ko-fi](https://img.shields.io/badge/Ko--fi-Support%20me-ff5e5b?logo=kofi&logoColor=white)](https://ko-fi.com/suoim)

Mod Fabric client pour Minecraft 26.3 qui automatise la peinture d'images sur les chevalets ArtMap et DFArt.

Appuyez sur `H` (modifiable dans les contrôles) pour charger une image, prévisualiser le rendu dans la palette de Minecraft, vérifier les matériaux nécessaires et lancer le dessin.

## Captures d'écran

### Panneau principal
![Panneau principal](https://raw.githubusercontent.com/aacanadaa/AutoPalette/main/docs/screenshots/main-panel.png)

### Matériaux
![Matériaux](https://raw.githubusercontent.com/aacanadaa/AutoPalette/main/docs/screenshots/materials-grid.png)

### Tramage
![Tramage](https://raw.githubusercontent.com/aacanadaa/AutoPalette/main/docs/screenshots/dithering-picker.png)

### Découpeur d'image
![Découpeur d'image](https://raw.githubusercontent.com/aacanadaa/AutoPalette/main/docs/screenshots/image-splitter.png)

### Webhook Discord
![Webhook Discord](https://raw.githubusercontent.com/aacanadaa/AutoPalette/main/docs/screenshots/discord-webhook.png)

## Fonctionnalités

- Chargement d'images PNG, JPG, BMP ou GIF depuis `.minecraft/config/autopalette/images/` (sous-dossiers inclus) ou import direct avec le bouton Upload.
- 19 modes de tramage et de correspondance des couleurs (couleur la plus proche, Floyd-Steinberg, Atkinson, Jarvis-Judice-Ninke, Stucki, Burkes, Sierra, Bayer, halftone et bruit) avec intensité réglable, métrique couleur (`RGB`, `Redmean`, `CIELAB`), limite de couleurs (`All`, `32`, `16`, `8`), mode teintures uniquement et toiles `32x32` / `64x64` / `128x128` (`Fit`, `Fill`, `Stretch`).
- Suivi des matériaux par rapport à votre inventaire, filtre des objets manquants, export en TXT ou CSV et surbrillance des objets requis dans les coffres et inventaires (cliquez sur un matériau pour cibler uniquement celui-ci). La teinture blanche et la poudre d'os sont interchangeables ; le charbon de bois (teinture brun foncé) et le charbon (outil d'assombrissement) sont suivis séparément.
- Découpage de grandes images en fresques multi-toiles (jusqu'à 10x10), enregistrées dans un sous-dossier avec un fichier `layout.txt`.
- Peinture avec pause/reprise, ordre de tracé configurable (`Snake`, `Row by Row`, `Column by Column`, `Color-Optimized`), saut des pixels déjà identiques, passes de vérification en option et sauvegarde auto `/artmap save`.
- L'image chargée, les réglages et l'état de surbrillance restent en cache après fermeture du menu ou redémarrage jusqu'au changement d'image ou au clic sur Clear ArtMap.
- Notifications Discord webhook facultatives lorsqu'une toile est terminée, manque de matériaux ou s'arrête.

## Utilisation

1. Asseyez-vous sur un chevalet ArtMap ou DFArt (ou préparez à proximité) et appuyez sur `H`.
2. Cliquez sur Upload pour importer une image, placez des fichiers dans `.minecraft/config/autopalette/images/` ou utilisez Image Splitter pour une fresque.
3. Choisissez la taille de toile, le mode d'ajustement, le tramage et les options de tracé en vérifiant l'aperçu.
4. Ouvrez l'onglet Mats pour voir ce qu'il faut réunir. Activez Highlight (ou cliquez sur un matériau) pour repérer les objets dans les coffres et inventaires.
5. Asseyez-vous sur le chevalet et cliquez sur Start Drawing.

## Prérequis

- Minecraft 26.3
- Fabric Loader `>=0.20.0`
- Fabric API
- Java 25+
- Un serveur exécutant ArtMap ou DFArt

## Configuration et fichiers

Stockés dans `.minecraft/config/autopalette/` :

- `config.json` : réglages, configuration webhook et état de surbrillance
- `images/` : bibliothèque d'images et dossiers de fresques découpées
- `cache/` : métadonnées de la toile active et grille de pixels (`active_artmap.json`, `active_grid.bin`)
- `exports/` : listes de matériaux exportées (`.txt`, `.csv`)

## Compilation

```bash
git clone https://github.com/aacanadaa/AutoPalette.git
cd AutoPalette
./gradlew build
```

Sous Windows, utilisez `gradlew.bat build`. Le jar compilé se trouve dans `build/libs/`.

## Licence

Distribué sous licence [Apache License 2.0](LICENSE) (voir [NOTICE](NOTICE) pour les mentions liées au portage tiers).

Vérifiez les règles de votre serveur concernant l'automatisation côté client avant d'utiliser ce mod en multijoueur. AutoPalette figure sur la liste officielle des mods de DemocracyCraft.
