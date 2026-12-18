# AutoPalette（クライアントサイド）

[English](README.md) · [中文](README.zh.md) · [Français](README.fr.md) · **日本語** · [한국어](README.ko.md)

[![Modrinth](https://img.shields.io/modrinth/v/autopalette?label=Modrinth&logo=modrinth)](https://modrinth.com/mod/autopalette)
[![CurseForge](https://img.shields.io/curseforge/v/1577747?label=CurseForge&logo=curseforge&color=F16436)](https://www.curseforge.com/minecraft/mc-mods/artmap-autopalette)
[![Minecraft](https://img.shields.io/modrinth/game-versions/autopalette?label=Minecraft)](https://modrinth.com/mod/autopalette/versions)
[![Downloads](https://img.shields.io/modrinth/dt/autopalette?label=Downloads&logo=modrinth)](https://modrinth.com/mod/autopalette)
[![CurseForge Downloads](https://img.shields.io/curseforge/dt/1577747?label=Downloads&logo=curseforge&color=F16436)](https://www.curseforge.com/minecraft/mc-mods/artmap-autopalette)
[![License](https://img.shields.io/badge/License-Apache_2.0-blue.svg)](LICENSE)
[![Ko-fi](https://img.shields.io/badge/Ko--fi-Support%20me-ff5e5b?logo=kofi&logoColor=white)](https://ko-fi.com/suoim)

Minecraft でイーゼルに何時間も座って、染料で 1 ピクセルずつクリックしてカスタム画像を描くのに疲れていませんか？

**AutoPalette v2.0.1** は **Minecraft 26.3** 向けのクライアントサイド Fabric モッドです。サーバーサイドの ArtMap（または DFArt）イーゼル上で画像を自動描画でき、すりガラス風の自動スケーリング GUI、19 種類のディザリング／色マッチング、永続キャッシュ、フル解像度画像分割ツール、スマート素材ハイライト、Discord Webhook 通知を備えています。

---

## スクリーンショット

### メインパネル（設定・フォルダブラウザ・ライブプレビュー）
![AutoPalette メインパネル](https://raw.githubusercontent.com/aacanadaa/AutoPalette/main/docs/screenshots/main-panel.png)

### 素材グリッド・インベントリ集計
![AutoPalette 素材グリッド](https://raw.githubusercontent.com/aacanadaa/AutoPalette/main/docs/screenshots/materials-grid.png)

### ディザリング選択（19 モード）
![AutoPalette ディザリング選択](https://raw.githubusercontent.com/aacanadaa/AutoPalette/main/docs/screenshots/dithering-picker.png)

### マルチ ArtMap 画像分割ツール
![AutoPalette 画像分割ツール](https://raw.githubusercontent.com/aacanadaa/AutoPalette/main/docs/screenshots/image-splitter.png)

### Discord Webhook 設定
![AutoPalette Discord Webhook 設定](https://raw.githubusercontent.com/aacanadaa/AutoPalette/main/docs/screenshots/discord-webhook.png)

---

## 主な機能

* **すりガラス風の自動スケーリング UI**：`H` キー（操作設定で変更可）で中央パネルを開きます。Minecraft 標準の背景ぼかしを使用し、**デフォルト / 自動 GUI スケール**（720p / 1080p / 1440p / 4K・小型ウィンドウ）でも見切れず自動調整されます。
* **永続キャッシュ＆設定保存**：読み込んだ ArtMap、マッピングプレビュー、素材リスト、ディザリング設定、現在のフォルダ、ハイライト状態は `config/autopalette/`（`config.json`・`cache/`）に保存されます。GUI を閉じたり再起動したりしても、新しい画像を選ぶか **Clear ArtMap** を押すまで保持されます。
* **19 種類のディザリング＆色マッチングモード**：
  * **ディザなし（4 種）：** `None: RGB Nearest`、`None: Perceptual`（Redmean）、`None: CIELAB`、`None: Posterized`
  * **誤差拡散（8 種）：** `Floyd-Steinberg`、`Atkinson`、`Jarvis-Judice-Ninke`、`Stucki`、`Burkes`、`Sierra (3-Row)`、`Sierra Two-Row`、`Sierra Lite`（**Serpentine** 切り替え対応）
  * **組織的 / 網点（5 種）：** `Bayer 2x2`、`Bayer 4x4`、`Bayer 8x8`、`Bayer 16x16`、`Halftone Dot 4x4`
  * **ノイズ（2 種）：** `Interleaved Noise`、`Random Noise`
  * さらに **強度（25%–150%）**、**色距離（`RGB` / `Redmean` / `CIELAB`）**、**Dyes Only**、**最大色数（`All` / `32` / `16` / `8`）**、キャンバス解像度（`32×32`、`64×64`、`128×128`）、フィット（`Fit` / `Fill` / `Stretch`）に対応。
* **直接アップロード・フォルダ対応・サムネイル切り替え**：
  * **Upload** で OS 標準のファイルダイアログから画像を選択し、現在の `config/autopalette/images/` サブフォルダに自動コピーします。
  * `.. (Up folder)` や `[D]` フォルダ移動、マウスホイールスクロール、**Img: ON/OFF** による非同期サムネイルプレビューに対応。
  * `.png` / `.jpg` / `.jpeg` / `.bmp` / `.gif`（大文字・小文字を区別せず認識）と **Open** フォルダボタンを搭載。
* **2 列素材グリッド＆ハイライト機能**：
  * 一画面に最大 **14 種類の素材** を表示し、`所持数/必要数` を緑・黄・赤で色分け。ホバーツールチップ（合計・スタック＋端数）、**All / Missing** フィルタ、**Export**（TXT/CSV 出力＋クリップボードコピー）に対応。
  * **Highlight** でチェストやインベントリ内の必要素材を緑枠で強調表示。個別の素材タイルをクリックすると、その 1 種類だけを **金枠** でフォーカス強調できます。
  * **石炭 / 木炭** と **白色の染料 / 骨粉** を自動で相互互換として扱います。
* **内蔵フル解像度画像分割ツール**：
  * 下部の **Image Splitter** から大きな画像を複数枚の ArtMap 用に分割できます（`1–10` 列 × `1–10` 行、`2x2` / `2x3` / `3x2` / `3x3` / `4x2` プリセットあり）。
  * 分割前の元画像で `config/autopalette/images/` を散らかさずに読み込み可能。
  * **Fill / Crop**・**Fit / Pad**・**Stretch** を選び、高精細グリッドプレビューで確認した上で、フル解像度のタイルと `layout.txt` を新規サブフォルダに自動保存します。
* **Discord Webhook 通知**：
  * 下部の **Webhook** から Discord Webhook URL の設定・貼り付け・テスト送信・永続保存が可能です。
  * **描画完了**・**素材不足**・**停止 / エラー** 通知、統計情報の添付、送信者名、メンション（`@here` / `<@userID>`）に対応。
* **安定した自動描画**：
  * **Pause / Resume（一時停止／再開）**・**Stop**、実クリック数ベースの正確な進捗バー（`0–100%`）、一致ピクセルの自動スキップ、複数の描画順（`Snake`・行ごと・列ごと・`Color-Optimized`）、**Verify** パス、**Auto-Save**（`/artmap save <name>`）をサポート。

---

## 使い方

1. **GUI を開く**：ArtMap イーゼルに座り（または事前に準備して）、**`H`** キーを押します。
2. **画像を追加**：**Upload** で `config/autopalette/images/` にコピーするか、直接フォルダに配置、または **Image Splitter** で大画像を分割します。
3. **設定を調整**：ディザリング、サイズ（`32×32`、`64×64`、`128×128`）、フィット、色数上限、遅延、描画順を **Mapped / Original** プレビューを見ながら調整します。
4. **素材を集める**：**Mats** タブで `所持数/必要数` を確認し、**Highlight**（または単体クリックで金色フォーカス）を使って必要な染料を素早く見つけます。
5. **Webhook 設定（任意）**：**Webhook** を開いて URL を貼り付け、**Test Webhook** で確認後に **Save & Back** を押します。
6. **描画開始**：イーゼルに座って **START DRAWING** をクリック！

---

## 動作環境・依存関係

* **プラットフォーム**：Fabric
* **Minecraft バージョン**：`26.3`
* **Java**：`25+`
* **必須**：Fabric Loader（`>=0.20.0`）、Fabric API（`0.167.0+26.3`）
* **サーバー互換**：ArtMap / DFArt プラグインを導入したサーバーで動作します。

---

## ソースからのビルド

```bash
git clone https://github.com/aacanadaa/AutoPalette.git
cd AutoPalette
./gradlew build
```

*（Windows の場合は `gradlew.bat build` を実行してください。）*

ビルドされた JAR は `build/libs/AutoPalette-2.0.1+26.3.jar` に出力されます。

---

## 設定と保存場所

すべての永続データは `.minecraft/config/autopalette/` に保存されます：
* `config.json` — 各種設定、Webhook 設定、UI 状態、分割設定、ハイライト状態。
* `images/` — 画像ライブラリとサブフォルダ（分割出力フォルダを含む）。
* `cache/` — 現在の ArtMap キャッシュ（`active_artmap.json`、`active_grid.bin`）。
* `exports/` — エクスポートした素材リスト（`.txt` / `.csv`）。

---

## ライセンス

本プロジェクトは [Apache License 2.0](LICENSE) の下で提供されています。

*免責事項：本モッドはクライアントサイドのユーティリティです。公開マルチサーバーで使用する前に、必ず各サーバーの自動化に関するルールをご確認ください。*
