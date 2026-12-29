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

`H` 키로 GUI를 열고, `J`로 일시 정지/재개, `K`로 중지할 수 있습니다(모두 조작 설정에서 변경 가능). 이미지 불러오기, 팔레트 변환 미리보기, 재료 확인 및 단일/폴더 일괄 자동 그리기를 지원합니다.

## 스크린샷

### 메인 패널
![메인 패널](https://raw.githubusercontent.com/aacanadaa/AutoPalette/main/docs/screenshots/main-panel.png)

### 폴더 미리보기
![폴더 미리보기](https://raw.githubusercontent.com/aacanadaa/AutoPalette/main/docs/screenshots/folder-preview.png)

### 자동화 및 일괄 그리기
![자동화 및 일괄 그리기](https://raw.githubusercontent.com/aacanadaa/AutoPalette/main/docs/screenshots/auto-tab.png)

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
- 19가지 디더링 및 색상 매칭 모드(최근접 색상, Floyd-Steinberg, Atkinson, Jarvis-Judice-Ninke, Stucki, Burkes, Sierra, Bayer, 하프톤, 노이즈)와 강도 조절, 색상 거리 기준(`RGB`, `Redmean`, `CIELAB`), 색상 수 제한(`All`, `32`, `16`, `8`), 염료 전용 모드, `32x32` / `64x64` / `128x128` 캔버스(`Fit`, `Fill`, `Stretch`), 팔레트 필터(`All` / `Disable` / `Allowed Only` 모드, `From Inv` / `Basic 16` 프리셋, 석탄/깃털 명암 토글)를 지원합니다.
- 인벤토리 대비 필요한 재료를 계산하고(무한 염료 `1x` 모드 포함) 부족한 항목 필터링, TXT/CSV 내보내기, 상자와 인벤토리 강조 표시(좌클릭 단독 강조, 우클릭 비활성화 및 재매핑)를 지원합니다.
- 큰 이미지를 최대 `100x100` 벽화로 분할(숫자 직접 입력, Shift 클릭 `±5`, 비동기 분할 및 `layout.txt` 생성)할 수 있습니다.
- **Folder View**로 `r<row>_c<col>` 파일명과 `layout.txt`를 자동 인식해 폴더 전체를 모자이크로 미리 볼 수 있습니다(수동 `Cols × Rows` 변경, 확대/이동, 클릭으로 타일 열기, 접이식 실시간 디더링/팔레트 설정창, `Pin A` 즉시 비교 지원).
- Turbo 그리기(`TURBO_AUTO`, `TURBO_BURST`, 일반 지연): 폐루프 쿨다운 감지, `flowBrush` 압축, 선택적 양동이 사전 채우기, 그리기 순서(`Turbo-Optimized`, `Color-Optimized`, `Snake`, `Row by Row`, `Column by Column`), 일시 정지/재개(`J`), 중지(`K`), 실시간 ETA, 자동 검증/복구 및 빈 슬롯 보호 `/artmap save`를 지원합니다.
- Auto 탭 전체 자동화: Supply/Output 상자 지정(`NoLook` 지원), 보조 손 빈 캔버스 자동 배치, 자동 제목(`<file>_<word>`), 시작 번호 지정 또는 원하는 파일 선택 기반 폴더 일괄 그리기(자동 재탑승 및 오류 요약 로그)를 지원합니다.
- 불러온 이미지, 설정, 강조 표시 상태는 화면을 닫거나 게임을 재시작해도 유지되며, 이미지를 바꾸거나 Clear를 누를 때까지 캐시됩니다.
- 선택적 Discord Webhook 알림: 완료, 재료 부족, 중지/오류, 서버 연결 끊김/Minecraft 종료, 진행률 마일스톤(기본 `50%`), 주기적 상태 알림, 배치 로그 및 ETA 타임스탬프를 전송합니다.

## 사용법

1. ArtMap 또는 DFArt 이젤에 앉거나 근처에서 준비한 상태로 `H` 키를 누릅니다.
2. Upload로 이미지를 가져오거나 `.minecraft/config/autopalette/images/`에 파일을 넣고, 멀티 맵 벽화는 Image Splitter를 사용합니다.
3. 미리보기나 Folder View를 보며 캔버스 크기, 맞춤 방식, 디더링, 팔레트 필터, 그리기 설정을 고릅니다.
4. Mats 탭에서 필요한 재료를 확인합니다. Highlight를 켜거나 좌클릭으로 아이템을 강조하고, 우클릭으로 재료를 비활성화할 수 있습니다.
5. 이젤에 앉아 Start Drawing을 클릭하거나, Auto 탭에서 Supply/Output 상자를 지정하고 폴더 일괄 그리기를 실행합니다.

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
