# AutoPalette

[English](README.md) · [中文](README.zh.md) · [Français](README.fr.md) · [日本語](README.ja.md) · **한국어**

[![Modrinth](https://img.shields.io/modrinth/v/autopalette?label=Modrinth&logo=modrinth)](https://modrinth.com/mod/autopalette)
[![CurseForge](https://img.shields.io/curseforge/v/1577747?label=CurseForge&logo=curseforge&color=F16436)](https://www.curseforge.com/minecraft/mc-mods/artmap-autopalette)
[![Minecraft](https://img.shields.io/modrinth/game-versions/autopalette?label=Minecraft)](https://modrinth.com/mod/autopalette/versions)
[![Downloads](https://img.shields.io/modrinth/dt/autopalette?label=Downloads&logo=modrinth)](https://modrinth.com/mod/autopalette)
[![CurseForge Downloads](https://img.shields.io/curseforge/dt/1577747?label=Downloads&logo=curseforge&color=F16436)](https://www.curseforge.com/minecraft/mc-mods/artmap-autopalette)
[![License](https://img.shields.io/badge/License-Apache_2.0-blue.svg)](LICENSE)
[![Ko-fi](https://img.shields.io/badge/Ko--fi-Support%20me-ff5e5b?logo=kofi&logoColor=white)](https://ko-fi.com/suoim)

ArtMap 및 DFArt 이젤에 이미지를 자동으로 그려주는 Minecraft 26.3용 클라이언트 사이드 Fabric 모드입니다.

`H` 키(조작 설정에서 변경 가능)를 눌러 이미지를 불러오고, Minecraft 팔레트 변환 미리보기와 필요한 재료를 확인한 뒤 그리기를 시작할 수 있습니다.

## 스크린샷

### 메인 패널
![메인 패널](https://raw.githubusercontent.com/aacanadaa/AutoPalette/main/docs/screenshots/main-panel.png)

### 재료 목록
![재료 목록](https://raw.githubusercontent.com/aacanadaa/AutoPalette/main/docs/screenshots/materials-grid.png)

### 디더링
![디더링](https://raw.githubusercontent.com/aacanadaa/AutoPalette/main/docs/screenshots/dithering-picker.png)

### 이미지 분할기
![이미지 분할기](https://raw.githubusercontent.com/aacanadaa/AutoPalette/main/docs/screenshots/image-splitter.png)

### Discord Webhook
![Discord Webhook](https://raw.githubusercontent.com/aacanadaa/AutoPalette/main/docs/screenshots/discord-webhook.png)

## 기능

- `.minecraft/config/autopalette/images/`(하위 폴더 포함)에서 PNG, JPG, BMP, GIF 이미지를 불러오거나 Upload 버튼으로 파일을 직접 가져올 수 있습니다.
- 19가지 디더링 및 색상 매칭 모드(최근접 색상, Floyd-Steinberg, Atkinson, Jarvis-Judice-Ninke, Stucki, Burkes, Sierra, Bayer, 하프톤, 노이즈)와 강도 조절, 색상 거리 기준(`RGB`, `Redmean`, `CIELAB`), 색상 수 제한(`All`, `32`, `16`, `8`), 염료 전용 모드, `32x32` / `64x64` / `128x128` 캔버스(`Fit`, `Fill`, `Stretch`)를 지원합니다.
- 인벤토리 대비 필요한 재료를 계산하고 부족한 항목만 필터링하거나 TXT/CSV로 내보낼 수 있으며, 상자와 인벤토리에서 필요한 아이템을 강조 표시합니다(재료 항목을 클릭하면 해당 아이템만 단독 표시). 흰색 염료와 뼛가루는 호환되며, 숯(짙은 갈색 염료)과 석탄(어둡게 하는 도구)은 별도로 구분됩니다.
- 큰 이미지를 여러 캔버스용 벽화(최대 10x10)로 분할해 `layout.txt`와 함께 하위 폴더에 저장합니다.
- 일시 정지/재개, 그리기 순서(`Snake`, `Row by Row`, `Column by Column`, `Color-Optimized`), 이미 일치하는 픽셀 건너뛰기, 선택적 확인 패스, `/artmap save` 자동 저장을 지원합니다.
- 불러온 이미지, 설정, 강조 표시 상태는 화면을 닫거나 게임을 재시작해도 유지되며, 이미지를 바꾸거나 Clear ArtMap을 누를 때까지 캐시됩니다.
- 작업 완료, 재료 부족, 중지 시 선택적으로 Discord Webhook 알림을 보냅니다.

## 사용법

1. ArtMap 또는 DFArt 이젤에 앉거나 근처에서 준비한 상태로 `H` 키를 누릅니다.
2. Upload로 이미지를 가져오거나 `.minecraft/config/autopalette/images/`에 파일을 넣고, 멀티 맵 벽화는 Image Splitter를 사용합니다.
3. 미리보기를 보며 캔버스 크기, 맞춤 방식, 디더링, 그리기 설정을 고릅니다.
4. Mats 탭에서 필요한 재료를 확인합니다. Highlight를 켜거나 개별 재료를 클릭하면 상자와 인벤토리에서 필요한 아이템을 찾기 쉽습니다.
5. 이젤에 앉아 Start Drawing을 클릭합니다.

## 요구 사항

- Minecraft 26.3
- Fabric Loader `>=0.20.0`
- Fabric API
- Java 25+
- ArtMap 또는 DFArt가 설치된 서버

## 설정 및 파일

`.minecraft/config/autopalette/` 아래에 저장됩니다.

- `config.json`: 설정, Webhook 구성, 강조 표시 상태
- `images/`: 이미지 라이브러리 및 분할된 벽화 폴더
- `cache/`: 현재 캔버스 메타데이터와 픽셀 그리드(`active_artmap.json`, `active_grid.bin`)
- `exports/`: 내보낸 재료 목록(`.txt`, `.csv`)

## 빌드

```bash
git clone https://github.com/aacanadaa/AutoPalette.git
cd AutoPalette
./gradlew build
```

Windows에서는 `gradlew.bat build`를 사용합니다. 빌드된 jar는 `build/libs/`에 생성됩니다.

## 라이선스

[Apache License 2.0](LICENSE)으로 배포됩니다(서드파티 포팅 고지는 [NOTICE](NOTICE) 참고).

멀티플레이에서 사용하기 전에 해당 서버의 클라이언트 자동화 관련 규칙을 확인하세요. AutoPalette는 DemocracyCraft 공식 모드 목록에 포함되어 있습니다.
