# AutoPalette

[English](README.md) · **中文** · [Français](README.fr.md) · [日本語](README.ja.md) · [한국어](README.ko.md)

[![Modrinth](https://img.shields.io/modrinth/v/autopalette?label=Modrinth&logo=modrinth)](https://modrinth.com/mod/autopalette)
[![CurseForge](https://img.shields.io/curseforge/v/1577747?label=CurseForge&logo=curseforge&color=F16436)](https://www.curseforge.com/minecraft/mc-mods/artmap-autopalette)
[![Minecraft](https://img.shields.io/modrinth/game-versions/autopalette?label=Minecraft)](https://modrinth.com/mod/autopalette/versions)
[![Downloads](https://img.shields.io/modrinth/dt/autopalette?label=Downloads&logo=modrinth)](https://modrinth.com/mod/autopalette)
[![CurseForge Downloads](https://img.shields.io/curseforge/dt/1577747?label=Downloads&logo=curseforge&color=F16436)](https://www.curseforge.com/minecraft/mc-mods/artmap-autopalette)
[![License](https://img.shields.io/badge/License-Apache_2.0-blue.svg)](LICENSE)
[![Ko-fi](https://img.shields.io/badge/Ko--fi-Support%20me-ff5e5b?logo=kofi&logoColor=white)](https://ko-fi.com/suoim)

适用于 Minecraft 26.3 的客户端 Fabric 模组，用于在 ArtMap 和 DFArt 画架上自动绘制图片。

按 `H`（可在按键设置中修改）打开界面，加载图片、预览映射到 Minecraft 调色板后的效果、查看所需材料并开始绘制。

## 截图

### 主面板
![主面板](https://raw.githubusercontent.com/aacanadaa/AutoPalette/main/docs/screenshots/main-panel.png)

### 材料列表
![材料列表](https://raw.githubusercontent.com/aacanadaa/AutoPalette/main/docs/screenshots/materials-grid.png)

### 抖动模式
![抖动模式](https://raw.githubusercontent.com/aacanadaa/AutoPalette/main/docs/screenshots/dithering-picker.png)

### 图片分割器
![图片分割器](https://raw.githubusercontent.com/aacanadaa/AutoPalette/main/docs/screenshots/image-splitter.png)

### Discord Webhook
![Discord Webhook](https://raw.githubusercontent.com/aacanadaa/AutoPalette/main/docs/screenshots/discord-webhook.png)

## 功能

- 从 `.minecraft/config/autopalette/images/`（含子文件夹）加载 PNG、JPG、BMP、GIF 图片，或通过 Upload 按钮直接导入文件。
- 提供 19 种抖动与配色模式（最近色、Floyd-Steinberg、Atkinson、Jarvis-Judice-Ninke、Stucki、Burkes、Sierra、Bayer、半色调、噪点），可调强度、色彩度量（`RGB`、`Redmean`、`CIELAB`）、颜色上限（`All`、`32`、`16`、`8`）、仅限染料模式，以及 `32x32` / `64x64` / `128x128` 画布（`Fit`、`Fill`、`Stretch`）。
- 对比背包统计所需材料、筛选缺失项、导出为 TXT 或 CSV，并在箱子和背包中高亮所需物品（点击单个材料可单独高亮该项）。白色染料与骨粉互通；木炭（深棕色染料）与煤炭（加深工具）分开统计。
- 将大图分割为多画布拼图（最大 10x10），保存到子文件夹并附带 `layout.txt` 布局参考。
- 绘制支持暂停/继续、多种绘制顺序（`Snake`、`Row by Row`、`Column by Column`、`Color-Optimized`）、跳过已匹配的像素、可选校验遍数及 `/artmap save` 自动保存。
- 已加载的图片、设置和高亮状态会在关闭界面和重启游戏后保留，直到更换图片或点击 Clear ArtMap。
- 可选的 Discord Webhook 通知，在绘制完成、缺少材料或停止时发送消息。

## 使用方法

1. 坐在 ArtMap 或 DFArt 画架上（或站在旁边准备），按 `H`。
2. 点击 Upload 导入图片，或将文件放入 `.minecraft/config/autopalette/images/`，也可使用 Image Splitter 制作多画布拼图。
3. 结合预览选择画布尺寸、适配模式、抖动算法和绘制参数。
4. 切换到 Mats 标签页查看所需材料。开启 Highlight（或点击单个材料）即可在箱子和背包中标出所需物品。
5. 坐在画架上点击 Start Drawing。

## 环境要求

- Minecraft 26.3
- Fabric Loader `>=0.20.0`
- Fabric API
- Java 25+
- 安装了 ArtMap 或 DFArt 的服务器

## 配置与文件

保存在 `.minecraft/config/autopalette/` 下：

- `config.json`：设置、Webhook 配置及高亮状态
- `images/`：图片库与分割后的拼图文件夹
- `cache/`：当前画布元数据与像素网格（`active_artmap.json`、`active_grid.bin`）
- `exports/`：导出的材料清单（`.txt`、`.csv`）

## 构建

```bash
git clone https://github.com/aacanadaa/AutoPalette.git
cd AutoPalette
./gradlew build
```

Windows 下使用 `gradlew.bat build`。生成的 jar 位于 `build/libs/`。

## 许可证

采用 [Apache License 2.0](LICENSE) 许可（第三方移植声明见 [NOTICE](NOTICE)）。

在多人服务器使用前，请先确认服务器关于客户端自动化的规则。AutoPalette 已列入 DemocracyCraft 官方模组列表。
