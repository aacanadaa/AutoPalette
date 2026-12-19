# AutoPalette

[English](README.md) · [中文](README.zh.md) · [Français](README.fr.md) · **日本語** · [한국어](README.ko.md)

[![Modrinth](https://img.shields.io/modrinth/v/autopalette?label=Modrinth&logo=modrinth)](https://modrinth.com/mod/autopalette)
[![CurseForge](https://img.shields.io/curseforge/v/1577747?label=CurseForge&logo=curseforge&color=F16436)](https://www.curseforge.com/minecraft/mc-mods/artmap-autopalette)
[![Minecraft](https://img.shields.io/modrinth/game-versions/autopalette?label=Minecraft)](https://modrinth.com/mod/autopalette/versions)
[![Downloads](https://img.shields.io/modrinth/dt/autopalette?label=Downloads&logo=modrinth)](https://modrinth.com/mod/autopalette)
[![CurseForge Downloads](https://img.shields.io/curseforge/dt/1577747?label=Downloads&logo=curseforge&color=F16436)](https://www.curseforge.com/minecraft/mc-mods/artmap-autopalette)
[![License](https://img.shields.io/badge/License-Apache_2.0-blue.svg)](LICENSE)
[![Ko-fi](https://img.shields.io/badge/Ko--fi-Support%20me-ff5e5b?logo=kofi&logoColor=white)](https://ko-fi.com/suoim)

ArtMap や DFArt のイーゼル上に画像を自動描画する、Minecraft 26.3 向けのクライアントサイド Fabric mod です。

`H` キー（操作設定で変更可能）を押すと画像を読み込み、Minecraft のパレットに変換したプレビューや必要素材の確認、描画の開始ができます。

## スクリーンショット

### メインパネル
![メインパネル](https://raw.githubusercontent.com/aacanadaa/AutoPalette/main/docs/screenshots/main-panel.png)

### 素材一覧
![素材一覧](https://raw.githubusercontent.com/aacanadaa/AutoPalette/main/docs/screenshots/materials-grid.png)

### ディザリング
![ディザリング](https://raw.githubusercontent.com/aacanadaa/AutoPalette/main/docs/screenshots/dithering-picker.png)

### 画像分割
![画像分割](https://raw.githubusercontent.com/aacanadaa/AutoPalette/main/docs/screenshots/image-splitter.png)

### Discord Webhook
![Discord Webhook](https://raw.githubusercontent.com/aacanadaa/AutoPalette/main/docs/screenshots/discord-webhook.png)

## 機能

- `.minecraft/config/autopalette/images/`（サブフォルダを含む）にある PNG、JPG、BMP、GIF 画像の読み込み、および Upload ボタンからの直接インポート。
- 19 種類のディザリング・色マッチングモード（最近傍色、Floyd-Steinberg、Atkinson、Jarvis-Judice-Ninke、Stucki、Burkes、Sierra、Bayer、ハーフトーン、ノイズ）。強度、色距離計算（`RGB`、`Redmean`、`CIELAB`）、色数上限（`All`、`32`、`16`、`8`）、染料のみモード、`32x32` / `64x64` / `128x128` キャンバス（`Fit`、`Fill`、`Stretch`）に対応。
- 所持数に対する必要素材の集計、不足分の絞り込み、TXT / CSV 出力、チェストやインベントリ内での必要アイテムのハイライト（素材をクリックするとそのアイテムのみ強調表示）。白色の染料と骨粉は互換として扱い、木炭（こげ茶色の染料）と石炭（暗くするツール）は別々に扱います。
- 大きな画像を複数キャンバス用の壁画（最大 10x10）に分割し、`layout.txt` とともにサブフォルダへ保存。
- 一時停止/再開、描画順（`Snake`、`Row by Row`、`Column by Column`、`Color-Optimized`）、一致済みピクセルのスキップ、オプションの確認パス、`/artmap save` による自動保存。
- 読み込んだ画像、設定、ハイライト状態は画面を閉じたり再起動したりしても保持され、別の画像を選ぶか Clear ArtMap を押すまでキャッシュされます。
- 描画完了、素材不足、停止時に送るオプションの Discord Webhook 通知。

## 使い方

1. ArtMap または DFArt のイーゼルに座る（または近くで準備する）状態で `H` を押します。
2. Upload から画像をインポートするか、`.minecraft/config/autopalette/images/` にファイルを置きます。複数マップの壁画を作る場合は Image Splitter を使います。
3. プレビューを見ながら、キャンバスサイズ、フィット方法、ディザリング、描画設定を選びます。
4. Mats タブで必要素材を確認します。Highlight をオンにする（または素材を個別にクリックする）と、チェストやインベントリ内で該当アイテムを判別しやすくなります。
5. イーゼルに座り、Start Drawing をクリックします。

## 動作環境

- Minecraft 26.3
- Fabric Loader `>=0.20.0`
- Fabric API
- Java 25+
- ArtMap または DFArt が導入されたサーバー

## 設定とファイル

`.minecraft/config/autopalette/` に保存されます。

- `config.json`: 設定、Webhook 設定、ハイライト状態
- `images/`: 画像ライブラリおよび分割済み壁画フォルダ
- `cache/`: 現在のキャンバスのメタデータとピクセルデータ（`active_artmap.json`、`active_grid.bin`）
- `exports/`: 出力した素材リスト（`.txt`、`.csv`）

## ビルド方法

```bash
git clone https://github.com/aacanadaa/AutoPalette.git
cd AutoPalette
./gradlew build
```

Windows では `gradlew.bat build` を使います。生成された jar は `build/libs/` に出力されます。

## ライセンス

[Apache License 2.0](LICENSE) の下で提供されています（サードパーティによる移植に関する表記は [NOTICE](NOTICE) を参照）。

マルチプレイで使用する前に、サーバーのクライアント側自動化に関するルールを確認してください。AutoPalette は DemocracyCraft の公式 mod リストに掲載されています。
