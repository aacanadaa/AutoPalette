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

`H` キーで画面を開き、`J` で一時停止/再開、`K` で停止できます（すべて操作設定で変更可能）。画像の読み込み、パレット変換プレビュー、必要素材の確認、単体およびフォルダ一括の自動描画に対応しています。

## スクリーンショット

### メインパネル
![メインパネル](https://raw.githubusercontent.com/aacanadaa/AutoPalette/main/docs/screenshots/main-panel.png)

### フォルダプレビュー
![フォルダプレビュー](https://raw.githubusercontent.com/aacanadaa/AutoPalette/main/docs/screenshots/folder-preview.png)

### 自動化・一括描画
![自動化・一括描画](https://raw.githubusercontent.com/aacanadaa/AutoPalette/main/docs/screenshots/auto-tab.png)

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
- 19 種類のディザリング・色マッチングモード（最近傍色、Floyd-Steinberg、Atkinson、Jarvis-Judice-Ninke、Stucki、Burkes、Sierra、Bayer、ハーフトーン、ノイズ）。強度、色距離計算（`RGB`、`Redmean`、`CIELAB`）、色数上限（`All`、`32`、`16`、`8`）、染料のみモード、`32x32` / `64x64` / `128x128` キャンバス（`Fit`、`Fill`、`Stretch`）、およびパレットフィルタ（`All` / `Disable` / `Allowed Only`、`From Inv` / `Basic 16`、石炭・羽根の陰影切替）に対応。
- 所持数に対する必要素材の集計（無限染料 `1x` モード対応）、不足分の絞り込み、TXT / CSV 出力、チェストやインベントリ内でのハイライト（左クリックで単体強調、右クリックで無効化＋再変換）。
- 最大 `100x100` の複数キャンバス壁画に分割できる Image Splitter（数値直接入力、Shift クリック `±5`、非同期分割、`layout.txt` 付き）。
- **Folder View**：`r<row>_c<col>` ファイル名と `layout.txt` を自動検出するフォルダ全体のモザイクプレビュー（手動 `Cols × Rows` 変更可）。拡大・移動、クリックで個別選択、折りたたみ式のリアルタイム設定バー、`Pin A` での即時比較に対応。
- Turbo 描画（`TURBO_AUTO`、`TURBO_BURST`、通常ディレイ）。クローズドループのクールダウン検出、`flowBrush` 圧縮、任意のバケツ事前塗り、描画順（`Turbo-Optimized`、`Color-Optimized`、`Snake`、`Row by Row`、`Column by Column`）、一時停止/再開（`J`）、停止（`K`）、リアルタイム ETA、自動検証＋修復、空きスロット保護付き `/artmap save`。
- Auto タブによる完全自動化：Supply / Output コンテナ登録（`NoLook` 対応）、オフハンドからの白紙キャンバス自動配置、自動タイトル（`<file>_<word>`）、開始番号や個別選択によるフォルダ一括描画（自動再騎乗・非ブロッキングのエラー記録）。
- 読み込んだ画像、設定、ハイライト状態は画面を閉じたり再起動したりしても保持され、別の画像を選ぶか Clear を押すまでキャッシュされます。
- オプションの Discord Webhook 通知（完了、素材不足、停止/エラー、サーバー切断・Minecraft 終了、進捗マイルストーン既定 `50%`、定期通知、バッチログ、ETA タイムスタンプ）。

## 使い方

1. ArtMap または DFArt のイーゼルに座る（または近くで準備する）状態で `H` を押します。
2. Upload から画像をインポートするか、`.minecraft/config/autopalette/images/` にファイルを置きます。複数マップの壁画を作る場合は Image Splitter を使います。
3. プレビューや Folder View を見ながら、キャンバスサイズ、フィット方法、ディザリング、パレットフィルタ、描画設定を選びます。
4. Mats タブで必要素材を確認します。Highlight をオンにする（または左クリック）と該当アイテムが強調表示され、右クリックで素材を無効化できます。
5. イーゼルに座り Start Drawing をクリックするか、Auto タブで Supply / Output コンテナを設定してフォルダ一括描画を実行します。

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
