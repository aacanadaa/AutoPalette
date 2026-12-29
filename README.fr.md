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

Appuyez sur `H` pour ouvrir l'interface, `J` pour pause/reprise et `K` pour arrêter (modifiables dans les contrôles). Chargez une image, prévisualisez la palette, vérifiez les matériaux et peignez une toile ou un dossier complet.

## Captures d'écran

### Panneau principal
![Panneau principal](https://raw.githubusercontent.com/aacanadaa/AutoPalette/main/docs/screenshots/main-panel.png)

### Aperçu de dossier
![Aperçu de dossier](https://raw.githubusercontent.com/aacanadaa/AutoPalette/main/docs/screenshots/folder-preview.png)

### Automatisation et lots
![Automatisation et lots](https://raw.githubusercontent.com/aacanadaa/AutoPalette/main/docs/screenshots/auto-tab.png)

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
- 19 modes de tramage et de correspondance des couleurs (couleur la plus proche, Floyd-Steinberg, Atkinson, Jarvis-Judice-Ninke, Stucki, Burkes, Sierra, Bayer, halftone et bruit) avec intensité, métrique couleur (`RGB`, `Redmean`, `CIELAB`), limite de couleurs (`All`, `32`, `16`, `8`), mode teintures uniquement, toiles `32x32` / `64x64` / `128x128` (`Fit`, `Fill`, `Stretch`) et filtre de palette (`All`, `Disable`, `Allowed Only`, préréglages `From Inv` / `Basic 16` et options charbon/plume).
- Suivi des matériaux par rapport à votre inventaire (avec mode peinture infinie `1x`), filtre des objets manquants, export TXT/CSV et surbrillance dans les coffres et inventaires (clic gauche pour cibler, clic droit pour désactiver et remapper).
- Découpage de grandes images en fresques multi-toiles jusqu'à `100x100` avec saisie numérique, Maj+clic `±5`, découpage asynchrone et fichier `layout.txt`.
- **Folder View** : aperçu mosaïque complet du dossier détectant automatiquement les tuiles `r<row>_c<col>` et `layout.txt` (remplacement manuel `Cols × Rows`), zoom/déplacement, ouverture au clic, panneau latéral rétractable pour ajuster tramage/palette en direct et comparaison instantanée `Pin A`.
- Peinture Turbo (`TURBO_AUTO`, `TURBO_BURST` et délai classique) avec détection en boucle fermée du délai serveur, compression `flowBrush`, pré-remplissage au seau en option, ordres (`Turbo-Optimized`, `Color-Optimized`, `Snake`, `Row by Row`, `Column by Column`), pause/reprise (`J`), arrêt (`K`), ETA en direct, vérification + retouche chirurgicale et `/artmap save` sécurisé (emplacement libre garanti).
- Automatisation complète (onglet Auto) : coffres Supply et Output (avec option `NoLook`), pose auto des toiles vierges depuis la main secondaire, titres automatiques (`<file>_<word>`) et lots de dossiers depuis n'importe quel index ou sélection personnalisée avec remontée auto sur le chevalet et résumé d'erreurs non bloquant.
- L'image chargée, les réglages et l'état de surbrillance restent en cache après fermeture du menu ou redémarrage jusqu'au changement d'image ou au clic sur Clear.
- Notifications Discord webhook facultatives : fin, matériau manquant, arrêt/erreur, déconnexion ou fermeture de Minecraft, paliers de progression configurables (`50%` par défaut), rappels périodiques, journaux de lot et horodatages ETA.

## Utilisation

1. Asseyez-vous sur un chevalet ArtMap ou DFArt (ou préparez à proximité) et appuyez sur `H`.
2. Cliquez sur Upload pour importer une image, placez des fichiers dans `.minecraft/config/autopalette/images/` ou utilisez Image Splitter pour une fresque.
3. Choisissez la taille de toile, le mode d'ajustement, le tramage, le filtre de palette et les options de tracé en vérifiant l'aperçu ou Folder View.
4. Ouvrez l'onglet Mats pour voir ce qu'il faut réunir. Activez Highlight (ou clic gauche sur un matériau) pour repérer les objets, ou clic droit pour le désactiver.
5. Asseyez-vous sur le chevalet et cliquez sur Start Drawing, ou utilisez l'onglet Auto pour lier des coffres Supply/Output et lancer un dossier en lot.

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
