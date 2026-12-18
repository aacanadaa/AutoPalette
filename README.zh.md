# AutoPalette（客户端）

[English](README.md) · **中文** · [Français](README.fr.md) · [日本語](README.ja.md) · [한국어](README.ko.md)

[![Modrinth](https://img.shields.io/modrinth/v/autopalette?label=Modrinth&logo=modrinth)](https://modrinth.com/mod/autopalette)
[![CurseForge](https://img.shields.io/curseforge/v/1577747?label=CurseForge&logo=curseforge&color=F16436)](https://www.curseforge.com/minecraft/mc-mods/artmap-autopalette)
[![Minecraft](https://img.shields.io/modrinth/game-versions/autopalette?label=Minecraft)](https://modrinth.com/mod/autopalette/versions)
[![Downloads](https://img.shields.io/modrinth/dt/autopalette?label=Downloads&logo=modrinth)](https://modrinth.com/mod/autopalette)
[![CurseForge Downloads](https://img.shields.io/curseforge/dt/1577747?label=Downloads&logo=curseforge&color=F16436)](https://www.curseforge.com/minecraft/mc-mods/artmap-autopalette)
[![License](https://img.shields.io/badge/License-Apache_2.0-blue.svg)](LICENSE)
[![Ko-fi](https://img.shields.io/badge/Ko--fi-Support%20me-ff5e5b?logo=kofi&logoColor=white)](https://ko-fi.com/suoim)

还在 Minecraft 里对着画架坐几个小时，用染料一个像素一个像素点来画自定义图片吗？

**AutoPalette v2.0.1** 是一款适用于 **Minecraft 26.3** 的客户端 Fabric 模组，可自动在服务端 ArtMap（或 DFArt）画架上绘制自定义图片——现已内置毛玻璃自适应缩放界面、19 种抖动与配色模式、持久化缓存、全分辨率图片分割器、智能材料高亮以及 Discord Webhook 通知。

---

## 界面截图

### 主面板（设置、文件夹浏览与实时预览）
![AutoPalette 主面板](https://raw.githubusercontent.com/aacanadaa/AutoPalette/main/docs/screenshots/main-panel.png)

### 材料网格与背包数量追踪
![AutoPalette 材料网格](https://raw.githubusercontent.com/aacanadaa/AutoPalette/main/docs/screenshots/materials-grid.png)

### 抖动模式选择器（19 种模式）
![AutoPalette 抖动模式选择器](https://raw.githubusercontent.com/aacanadaa/AutoPalette/main/docs/screenshots/dithering-picker.png)

### 多画幅图片分割器
![AutoPalette 图片分割器](https://raw.githubusercontent.com/aacanadaa/AutoPalette/main/docs/screenshots/image-splitter.png)

### Discord Webhook 设置
![AutoPalette Discord Webhook 设置](https://raw.githubusercontent.com/aacanadaa/AutoPalette/main/docs/screenshots/discord-webhook.png)

---

## 功能特性

* **毛玻璃自适应界面**：按 `H`（可在按键绑定中自定义）打开居中控制面板。采用 Minecraft 原生菜单背景模糊效果，并在 **默认 / 自动 GUI 缩放** 下完美适配 720p、1080p、1440p、4K 及小窗口。
* **持久化缓存与设置**：当前加载的 ArtMap、映射预览、材料清单、抖动设置、当前文件夹及高亮状态均会保存至 `config/autopalette/`（`config.json` 与 `cache/`）。关闭界面或重启游戏都不会丢失进度，直到你切换图片或点击 **Clear ArtMap**。
* **19 种抖动与配色模式**：
  * **无抖动（4 种）：** `None: RGB Nearest`、`None: Perceptual`（Redmean）、`None: CIELAB`、`None: Posterized`
  * **误差扩散（8 种）：** `Floyd-Steinberg`、`Atkinson`、`Jarvis-Judice-Ninke`、`Stucki`、`Burkes`、`Sierra (3-Row)`、`Sierra Two-Row`、`Sierra Lite`（支持 **Serpentine** 蛇形扫描开关）
  * **有序 / 网点（5 种）：** `Bayer 2x2`、`Bayer 4x4`、`Bayer 8x8`、`Bayer 16x16`、`Halftone Dot 4x4`
  * **噪点（2 种）：** `Interleaved Noise`、`Random Noise`
  * 支持 **强度（25%–150%）**、**色彩距离算法**（`RGB` / `Redmean` / `CIELAB`）、**仅染料模式（Dyes Only）**、**最大颜色数限制**（`All` / `32` / `16` / `8`）以及可选画布分辨率（`32×32`、`64×64`、`128×128`）和适配模式（`Fit` / `Fill` / `Stretch`）。
* **直接上传、文件夹浏览与可开关缩略图**：
  * 点击 **Upload** 通过系统原生文件选择框导入图片（自动复制到当前 `config/autopalette/images/` 子文件夹）。
  * 支持 `.. (Up folder)` 与 `[D]` 子文件夹浏览、鼠标滚轮滚动以及 **Img: ON/OFF** 异步缩略图预览开关。
  * 不区分大小写识别 `.png`、`.jpg`、`.jpeg`、`.bmp`、`.gif`，并提供 **Open** 一键打开文件夹按钮。
* **双列材料网格与智能高亮**：
  * 同屏显示多达 **14 种材料**，实时展示背包 `拥有/需要` 数量及绿/黄/红状态、悬停提示（精确数量、组数与余数）、**All / Missing** 筛选开关，并支持 **Export** 导出为 TXT/CSV 并复制到剪贴板。
  * 开启 **Highlight** 可在箱子和背包中用绿色边框高亮所有所需物品；点击任意单个材料格可在物品栏中用 **金色边框** 单独聚焦高亮该材料。
  * **煤炭/木炭** 与 **白色染料/骨粉** 自动互通识别（高亮与绘制均适用）。
* **内置全分辨率图片分割器**：
  * 点击底部 **Image Splitter** 将大图分割为多幅拼接画（`1–10` 列 × `1–10` 行，提供 `2x2`、`2x3`、`3x2`、`3x3`、`4x2` 快捷预设）。
  * 直接选取原图而**不会**污染 `config/autopalette/images/` 目录。
  * 支持 **Fill / Crop**、**Fit / Pad**、**Stretch** 模式与高清无锯齿预览，将全分辨率切片及 `layout.txt` 排版说明自动保存至新建子文件夹中。
* **Discord Webhook 通知**：
  * 点击底部 **Webhook** 配置、粘贴、测试并持久化保存 Discord Webhook 链接。
  * 支持 **绘制完成**、**缺少材料**、**停止/报错** 通知，可选附带统计信息（画布、抖动、像素数、轮次、耗时、玩家、服务器）、自定义发送者名称及提及（`@here` 或 `<@userID>`）。
* **稳定的自动绘制**：
  * 支持 **暂停 / 继续（Pause / Resume）** 与 **停止（Stop）**、基于实际点击数的精准进度条（`0–100%`）、智能跳过已匹配像素、多种绘制顺序（`Snake`、逐行、逐列、`Color-Optimized`）、可选 **Verify** 补画校验与 **Auto-Save**（`/artmap save <name>`）。

---

## 使用方法

1. **打开面板**：坐在 ArtMap 画架上（或提前在附近准备），按 **`H`** 打开界面。
2. **导入图片**：点击 **Upload** 复制图片到 `config/autopalette/images/`，直接将文件放入该目录，或使用 **Image Splitter** 分割大图生成子文件夹。
3. **调整参数**：选择抖动模式、画布大小（`32×32`、`64×64`、`128×128`）、适配方式、颜色上限、延迟与绘制顺序，并查看 **Mapped / Original** 实时预览。
4. **收集材料**：切换到 **Mats** 标签页查看实时 `拥有/需要` 数量。启用 **Highlight**（或点击单个材料金色聚焦）以便快速在箱子和背包中找到所需染料。
5. **配置 Webhook（可选）**：点击 **Webhook**，粘贴 Discord Webhook 链接，点击 **Test Webhook** 测试后点击 **Save & Back**。
6. **开始绘制**：坐上画架，点击 **START DRAWING**！

---

## 依赖与兼容性

* **平台**：Fabric
* **Minecraft 版本**：`26.3`
* **Java**：`25+`
* **依赖**：Fabric Loader（`>=0.20.0`）与 Fabric API（`0.167.0+26.3`）。
* **服务端兼容**：支持任何运行 ArtMap 或 DFArt 插件的服务器。

---

## 从源码构建

```bash
git clone https://github.com/aacanadaa/AutoPalette.git
cd AutoPalette
./gradlew build
```

*（Windows 上请运行 `gradlew.bat build`。）*

编译后的 JAR 位于 `build/libs/AutoPalette-2.0.1+26.3.jar`。

---

## 配置与存储目录

所有持久化文件均保存在 `.minecraft/config/autopalette/`：
* `config.json` — 模组设置、Webhook 配置、界面偏好、分割器默认项及高亮状态。
* `images/` — 图片库及子文件夹（包含分割器生成的拼接画目录）。
* `cache/` — 当前缓存的 ArtMap 元数据与紧凑网格缓存（`active_artmap.json`、`active_grid.bin`）。
* `exports/` — 导出的材料清单（`.txt` 与 `.csv`）。

---

## 许可证

本项目采用 [Apache License 2.0](LICENSE) 许可。

*免责声明：本模组为客户端辅助工具。在公共多人服务器上使用前，请先查阅服务器关于自动化操作的规定。*
