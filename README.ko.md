# AutoPalette (클라이언트 사이드)

[English](README.md) · [中文](README.zh.md) · [Français](README.fr.md) · [日本語](README.ja.md) · **한국어**

[![Modrinth](https://img.shields.io/modrinth/v/autopalette?label=Modrinth&logo=modrinth)](https://modrinth.com/mod/autopalette)
[![CurseForge](https://img.shields.io/curseforge/v/1577747?label=CurseForge&logo=curseforge&color=F16436)](https://www.curseforge.com/minecraft/mc-mods/artmap-autopalette)
[![Minecraft](https://img.shields.io/modrinth/game-versions/autopalette?label=Minecraft)](https://modrinth.com/mod/autopalette/versions)
[![Downloads](https://img.shields.io/modrinth/dt/autopalette?label=Downloads&logo=modrinth)](https://modrinth.com/mod/autopalette)
[![CurseForge Downloads](https://img.shields.io/curseforge/dt/1577747?label=Downloads&logo=curseforge&color=F16436)](https://www.curseforge.com/minecraft/mc-mods/artmap-autopalette)
[![License](https://img.shields.io/badge/License-Apache_2.0-blue.svg)](LICENSE)
[![Ko-fi](https://img.shields.io/badge/Ko--fi-Support%20me-ff5e5b?logo=kofi&logoColor=white)](https://ko-fi.com/suoim)

Minecraft에서 이젤에 몇 시간씩 앉아 염료로 픽셀 하나씩 클릭하며 커스텀 이미지를 그리는 데 지치셨나요?

**AutoPalette v2.0.1**은 **Minecraft 26.3**용 클라이언트 사이드 Fabric 모드로, 서버 사이드 ArtMap(또는 DFArt) 이젤에 커스텀 이미지를 자동으로 그립니다. 블러 처리된 반투명 글래스 자동 스케일링 GUI, 19가지 디더링/색상 매칭 모드, 영구 캐시, 원본 해상도 이미지 분할기, 스마트 재료 하이라이트, Discord Webhook 알림을 지원합니다.

---

## 스크린샷

### 메인 패널 (설정, 폴더 브라우저, 실시간 미리보기)
![AutoPalette 메인 패널](https://raw.githubusercontent.com/aacanadaa/AutoPalette/main/docs/screenshots/main-panel.png)

### 재료 그리드 및 인벤토리 추적
![AutoPalette 재료 그리드](https://raw.githubusercontent.com/aacanadaa/AutoPalette/main/docs/screenshots/materials-grid.png)

### 디더링 선택기 (19개 모드)
![AutoPalette 디더링 선택기](https://raw.githubusercontent.com/aacanadaa/AutoPalette/main/docs/screenshots/dithering-picker.png)

### 멀티 ArtMap 이미지 분할기
![AutoPalette 이미지 분할기](https://raw.githubusercontent.com/aacanadaa/AutoPalette/main/docs/screenshots/image-splitter.png)

### Discord Webhook 설정
![AutoPalette Discord Webhook 설정](https://raw.githubusercontent.com/aacanadaa/AutoPalette/main/docs/screenshots/discord-webhook.png)

---

## 주요 기능

* **블러 글래스 자동 스케일링 UI**: `H` 키(조작 설정에서 변경 가능)를 눌러 중앙 패널을 엽니다. Minecraft 기본 메뉴 배경 블러를 사용하며, **기본 / 자동 GUI 크기** (720p, 1080p, 1440p, 4K 및 작은 창)에서도 잘리지 않고 깔끔하게 맞습니다.
* **영구 캐시 및 설정 저장**: 현재 불러온 ArtMap, 미리보기, 재료 목록, 디더링 설정, 현재 폴더 및 하이라이트 상태가 `config/autopalette/`(`config.json`, `cache/`)에 저장됩니다. GUI를 닫거나 게임을 재시작해도 다른 이미지를 고르거나 **Clear ArtMap**을 누르기 전까지 유지됩니다.
* **19가지 디더링 및 색상 매칭 모드**:
  * **디더링 없음 (4종):** `None: RGB Nearest`, `None: Perceptual`(Redmean), `None: CIELAB`, `None: Posterized`
  * **오차 확산 (8종):** `Floyd-Steinberg`, `Atkinson`, `Jarvis-Judice-Ninke`, `Stucki`, `Burkes`, `Sierra (3-Row)`, `Sierra Two-Row`, `Sierra Lite` (**Serpentine** 스캔 토글 지원)
  * **정렬 / 패턴 (5종):** `Bayer 2x2`, `Bayer 4x4`, `Bayer 8x8`, `Bayer 16x16`, `Halftone Dot 4x4`
  * **노이즈 (2종):** `Interleaved Noise`, `Random Noise`
  * **강도(25%–150%)**, **색상 거리(`RGB` / `Redmean` / `CIELAB`)**, **Dyes Only**, **최대 색상 수(`All`, `32`, `16`, `8`)**, 캔버스 해상도(`32×32`, `64×64`, `128×128`), 맞춤 모드(`Fit` / `Fill` / `Stretch`) 지원.
* **직접 업로드, 폴더 탐색 및 썸네일 토글**:
  * **Upload** 버튼으로 OS 기본 파일 선택 창에서 이미지를 선택하면 현재 `config/autopalette/images/` 하위 폴더로 자동 복사됩니다.
  * `.. (Up folder)`와 `[D]` 하위 폴더 탐색, 마우스 휠 스크롤, **Img: ON/OFF** 비동기 썸네일 미리보기 토글을 지원합니다.
  * 대소문자 구분 없이 `.png`, `.jpg`, `.jpeg`, `.bmp`, `.gif`를 지원하며 **Open** 버튼으로 폴더를 바로 열 수 있습니다.
* **2열 재료 그리드 및 하이라이트**:
  * 한 화면에 최대 **14개 재료**를 표시하며 `보유/필요` 개수를 초록/노랑/빨강으로 표시합니다. 마우스 오버 툴팁(정확한 개수, 세트 + 나머지), **All / Missing** 필터, **Export**(TXT/CSV 저장 및 클립보드 복사)를 지원합니다.
  * **Highlight**를 켜면 상자와 인벤토리에서 필요한 아이템이 초록 테두리로 표시되며, 재료 칸을 클릭하면 해당 아이템 하나만 **금색 테두리**로 집중 강조합니다.
  * **석탄/목탄** 및 **하얀색 염료/뼛가루**를 서로 호환되는 재료로 자동 인식합니다.
* **내장 원본 해상도 이미지 분할기**:
  * 하단의 **Image Splitter** 버튼으로 큰 이미지를 멀티 ArtMap 벽화(`1–10`열 × `1–10`행, `2x2`, `2x3`, `3x2`, `3x3`, `4x2` 프리셋)로 분할합니다.
  * 원본 이미지로 `config/autopalette/images/` 폴더를 어지럽히지 않고 바로 불러올 수 있습니다.
  * **Fill / Crop**, **Fit / Pad**, **Stretch** 모드와 선명한 고해상도 그리드 미리보기를 제공하며, 원본 해상도 타일과 `layout.txt`를 새 하위 폴더에 자동 저장합니다.
* **Discord Webhook 알림**:
  * 하단의 **Webhook** 버튼에서 Discord Webhook URL을 입력/붙여넣기, 테스트, 영구 저장할 수 있습니다.
  * **그리기 완료**, **재료 부족**, **중지/오류** 알림과 통계 정보 첨부, 사용자 지정 이름, 멘션(`@here`, `<@userID>`)을 지원합니다.
* **안정적인 자동 그리기**:
  * **Pause / Resume(일시정지/재개)** 및 **Stop**, 실제 클릭 수 기반 진행률 바(`0–100%`), 일치 픽셀 자동 건너뛰기, 그리기 순서(`Snake`, 행별, 열별, `Color-Optimized`), **Verify** 패스, **Auto-Save**(`/artmap save <name>`)를 지원합니다.

---

## 사용 방법

1. **AutoPalette 열기**: ArtMap 이젤에 앉아(또는 미리 준비할 때) **`H`** 키를 누릅니다.
2. **이미지 추가**: **Upload**로 `config/autopalette/images/`에 복사하거나 폴더에 직접 넣고, 큰 이미지는 **Image Splitter**로 분할하세요.
3. **설정 조정**: **Mapped / Original** 미리보기를 보며 디더링, 크기(`32×32`, `64×64`, `128×128`), 맞춤, 색상 제한, 딜레이, 그리기 순서를 조정합니다.
4. **재료 모으기**: **Mats** 탭에서 `보유/필요` 개수를 확인하고 **Highlight**(또는 개별 타일 클릭으로 금색 집중 표시)를 켜서 필요한 염료를 빠르게 찾습니다.
5. **Webhook 설정 (선택)**: **Webhook**을 열어 URL을 붙여넣고 **Test Webhook** 확인 후 **Save & Back**을 누릅니다.
6. **그리기 시작**: 이젤에 앉아 **START DRAWING**을 클릭하세요!

---

## 의존성 및 호환성

* **플랫폼**: Fabric
* **Minecraft 버전**: `26.3`
* **Java**: `25+`
* **필수**: Fabric Loader(`>=0.20.0`), Fabric API(`0.167.0+26.3`)
* **서버 호환**: ArtMap 또는 DFArt 플러그인을 사용하는 모든 서버에서 작동합니다.

---

## 소스에서 빌드하기

```bash
git clone https://github.com/aacanadaa/AutoPalette.git
cd AutoPalette
./gradlew build
```

*(Windows에서는 `gradlew.bat build`를 실행하세요.)*

빌드된 JAR 파일은 `build/libs/AutoPalette-2.0.1+26.3.jar`에 생성됩니다.

---

## 설정 및 저장 경로

모든 영구 데이터는 `.minecraft/config/autopalette/` 아래에 저장됩니다:
* `config.json` — 설정, Webhook 정보, UI 환경설정, 분할기 기본값, 하이라이트 상태.
* `images/` — 이미지 라이브러리 및 하위 폴더(분할기 출력 폴더 포함).
* `cache/` — 현재 캐시된 ArtMap 메타데이터 및 그리드(`active_artmap.json`, `active_grid.bin`).
* `exports/` — 내보낸 재료 목록(`.txt`, `.csv`).

---

## 라이선스

이 프로젝트는 [Apache License 2.0](LICENSE) 라이선스를 따릅니다.

*주의: 본 모드는 클라이언트 사이드 유틸리티입니다. 공개 멀티플레이어 서버에서 사용하기 전에 자동화 관련 서버 규칙을 반드시 확인하세요.*
