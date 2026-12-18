# AutoPalette (Client-Side)

[English](README.md) · [中文](README.zh.md) · **Français** · [日本語](README.ja.md) · [한국어](README.ko.md)

[![Modrinth](https://img.shields.io/modrinth/v/autopalette?label=Modrinth&logo=modrinth)](https://modrinth.com/mod/autopalette)
[![CurseForge](https://img.shields.io/curseforge/v/1577747?label=CurseForge&logo=curseforge&color=F16436)](https://www.curseforge.com/minecraft/mc-mods/artmap-autopalette)
[![Minecraft](https://img.shields.io/modrinth/game-versions/autopalette?label=Minecraft)](https://modrinth.com/mod/autopalette/versions)
[![Downloads](https://img.shields.io/modrinth/dt/autopalette?label=Downloads&logo=modrinth)](https://modrinth.com/mod/autopalette)
[![CurseForge Downloads](https://img.shields.io/curseforge/dt/1577747?label=Downloads&logo=curseforge&color=F16436)](https://www.curseforge.com/minecraft/mc-mods/artmap-autopalette)
[![License](https://img.shields.io/badge/License-Apache_2.0-blue.svg)](LICENSE)
[![Ko-fi](https://img.shields.io/badge/Ko--fi-Support%20me-ff5e5b?logo=kofi&logoColor=white)](https://ko-fi.com/suoim)

Fatigué de rester des heures sur un chevalet, à cliquer pixel par pixel avec des teintures, juste pour peindre une image personnalisée dans Minecraft ?

**AutoPalette v2.0.1** est un mod Fabric client pour **Minecraft 26.3** qui automatise le dessin d'images personnalisées sur les chevalets ArtMap (ou DFArt) côté serveur — avec une interface verre dépoli à mise à l'échelle automatique, 19 modes de tramage et de correspondance des couleurs, un cache persistant, un découpeur d'images pleine résolution intégré, le surlignage intelligent des matériaux et les notifications Discord Webhook.

---

## Captures d'écran

### Panneau principal (Paramètres, explorateur de dossiers et aperçu)
![Panneau principal AutoPalette](https://raw.githubusercontent.com/aacanadaa/AutoPalette/main/docs/screenshots/main-panel.png)

### Grille de matériaux et suivi d'inventaire
![Grille de matériaux AutoPalette](https://raw.githubusercontent.com/aacanadaa/AutoPalette/main/docs/screenshots/materials-grid.png)

### Sélecteur de tramage (19 modes)
![Sélecteur de tramage AutoPalette](https://raw.githubusercontent.com/aacanadaa/AutoPalette/main/docs/screenshots/dithering-picker.png)

### Découpeur d'images multi-ArtMap
![Découpeur d'images AutoPalette](https://raw.githubusercontent.com/aacanadaa/AutoPalette/main/docs/screenshots/image-splitter.png)

### Paramètres Discord Webhook
![Paramètres Discord Webhook AutoPalette](https://raw.githubusercontent.com/aacanadaa/AutoPalette/main/docs/screenshots/discord-webhook.png)

---

## Fonctionnalités

* **Interface en verre dépoli adaptative** : Appuyez sur `H` (configurable dans les contrôles) pour ouvrir le panneau centré. Utilise le flou natif de l'arrière-plan de Minecraft et s'adapte proprement à l'**échelle GUI par défaut / Auto** (720p, 1080p, 1440p, 4K et petites fenêtres).
* **Cache et paramètres persistants** : Votre ArtMap chargé, l'aperçu mappé, la liste des matériaux, les réglages de tramage, le dossier actif et l'état du surlignage sont enregistrés dans `config/autopalette/` (`config.json` + `cache/`). Fermer l'interface ou redémarrer Minecraft ne réinitialise jamais votre travail tant que vous ne choisissez pas une autre image ou ne cliquez pas sur **Clear ArtMap**.
* **19 modes de tramage et de correspondance des couleurs** :
  * **Sans tramage (4) :** `None: RGB Nearest`, `None: Perceptual` (Redmean), `None: CIELAB`, `None: Posterized`
  * **Diffusion d'erreur (8) :** `Floyd-Steinberg`, `Atkinson`, `Jarvis-Judice-Ninke`, `Stucki`, `Burkes`, `Sierra (3-Row)`, `Sierra Two-Row`, `Sierra Lite` (avec option **Serpentine**)
  * **Ordonné / Motif (5) :** `Bayer 2x2`, `Bayer 4x4`, `Bayer 8x8`, `Bayer 16x16`, `Halftone Dot 4x4`
  * **Bruit (2) :** `Interleaved Noise`, `Random Noise`
  * Plus **Force** (`25%`–`150%`), **Métrique de couleur** (`RGB` / `Redmean` / `CIELAB`), **Dyes Only**, **Max Colors** (`All`, `32`, `16`, `8`), et résolutions sélectionnables (`32×32`, `64×64`, `128×128`) avec `Fit` / `Fill` / `Stretch`.
* **Import direct, dossiers et miniatures activables** :
  * Cliquez sur **Upload** pour sélectionner une image via l'explorateur natif de votre système (copiée automatiquement dans le sous-dossier actif de `config/autopalette/images/`).
  * Naviguez dans les sous-dossiers avec `.. (Up folder)` et `[D]`, faites défiler à la molette, et activez/désactivez les miniatures asynchrones avec **Img: ON/OFF**.
  * Prend en charge `.png`, `.jpg`, `.jpeg`, `.bmp` et `.gif` (insensible à la casse) ainsi qu'un bouton **Open** pour ouvrir le dossier.
* **Grille de matériaux 2 colonnes et surlignage** :
  * Affiche jusqu'à **14 matériaux à la fois** avec compteurs `possédé/requis` colorés (vert/jaune/rouge), infobulles détaillées (quantité, stacks + reste), filtre **All / Missing**, et **Export** TXT/CSV + presse-papiers.
  * Activez **Highlight** pour encadrer en vert tous les objets requis dans les coffres et inventaires — ou cliquez sur une seule case pour la cibler uniquement en **or**.
  * Traite **charbon / charbon de bois** et **teinture blanche / poudre d'os** de manière interchangeable.
* **Découpeur d'images pleine résolution intégré** :
  * Cliquez sur **Image Splitter** en bas du panneau pour découper de grandes images en fresques multi-ArtMap (`1–10` cols × `1–10` lignes, préréglages `2x2`, `2x3`, `3x2`, `3x3`, `4x2`).
  * Choisissez l'image source *sans* encombrer `config/autopalette/images/` avec l'original non découpé.
  * Sélectionnez **Fill / Crop**, **Fit / Pad** ou **Stretch**, vérifiez la grille de découpe en haute résolution et enregistrez les tuiles pleine résolution (avec `layout.txt`) dans un nouveau sous-dossier.
* **Notifications Discord Webhook** :
  * Cliquez sur **Webhook** en bas du panneau pour configurer, coller, tester et sauvegarder votre URL de webhook Discord.
  * Alertes pour **Fin de peinture**, **Matériau manquant** et **Arrêt / Erreur**, avec statistiques optionnelles, nom personnalisé et mention (`@here` ou `<@userID>`).
* **Dessin automatique fiable** :
  * Boutons **Pause / Resume** et **Stop**, barre de progression exacte (`0–100%`), saut intelligent des pixels déjà identiques, plusieurs ordres de dessin (`Snake`, ligne par ligne, colonne par colonne, `Color-Optimized`), passes **Verify** et **Auto-Save** (`/artmap save <name>`).

---

## Utilisation

1. **Ouvrir AutoPalette** : Asseyez-vous sur un chevalet ArtMap (ou préparez-vous à proximité) et appuyez sur **`H`**.
2. **Importer une image** : Cliquez sur **Upload**, placez vos fichiers dans `config/autopalette/images/`, ou utilisez **Image Splitter** pour découper une grande image en sous-dossier.
3. **Régler les paramètres** : Choisissez le mode de tramage, la taille (`32×32`, `64×64`, `128×128`), l'ajustement, la limite de couleurs, le délai et l'ordre tout en vérifiant l'aperçu **Mapped / Original**.
4. **Rassembler les matériaux** : Ouvrez l'onglet **Mats** pour voir vos quantités `possédé/requis`. Activez **Highlight** (ou cliquez sur un objet pour le cibler en or) afin de repérer rapidement vos teintures.
5. **Configurer le Webhook (optionnel)** : Cliquez sur **Webhook**, collez votre URL Discord, cliquez sur **Test Webhook**, puis **Save & Back**.
6. **Peindre** : Asseyez-vous sur le chevalet et cliquez sur **START DRAWING** !

---

## Dépendances et compatibilité

* **Plateforme** : Fabric
* **Version Minecraft** : `26.3`
* **Java** : `25+`
* **Dépendances** : Fabric Loader (`>=0.20.0`) et Fabric API (`0.167.0+26.3`).
* **Compatibilité serveur** : Fonctionne sur tout serveur utilisant ArtMap ou DFArt.

---

## Compiler depuis les sources

```bash
git clone https://github.com/aacanadaa/AutoPalette.git
cd AutoPalette
./gradlew build
```

*(Sous Windows, lancez `gradlew.bat build`.)*

Le fichier compilé sera disponible dans `build/libs/AutoPalette-2.0.1+26.3.jar`.

---

## Configuration et stockage

Tous les fichiers persistants sont stockés dans `.minecraft/config/autopalette/` :
* `config.json` — paramètres, webhook, préférences d'interface, découpeur et surlignage.
* `images/` — bibliothèque d'images et sous-dossiers (dont ceux créés par le découpeur).
* `cache/` — métadonnées et grille binaire de l'ArtMap actif (`active_artmap.json`, `active_grid.bin`).
* `exports/` — listes de matériaux exportées (`.txt` et `.csv`).

---

## Licence

Ce projet est sous licence [Apache License 2.0](LICENSE).

*Avertissement : Ce mod est un utilitaire côté client. Veuillez vérifier les règles de votre serveur concernant l'automatisation avant de l'utiliser en multijoueur.*
