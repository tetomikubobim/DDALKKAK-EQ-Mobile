[![Buy Me A Coffee](https://img.shields.io/badge/Buy%20Me%20a%20Coffee-ffdd00?style=for-the-badge&logo=buy-me-a-coffee&logoColor=black)](https://buymeacoffee.com/tetomikubobim)<br>

# 딸깍 EQ (안드로이드)

폰의 **모든 앱 소리**에 보정 EQ 를 거는 앱이에요 (루트 필요 없음).
**폰만으로** 측정 검색 → AutoEQ → 개인화 · 취향까지 맞출 수 있고, PC 프로그램 **딸깍 EQ** 와 프로필을 주고받아 이어서 고칠 수도 있어요.

> v1.2.0 · Android 10 이상

## 주요 기능
- **전역 EQ**: 앱 세션 / 전역 / 컨볼루션(PC 와 같은 소리) 중 골라서 모든 재생 앱에 적용
- **폰에서 보정**: Squiglink 측정 검색 · 측정 txt → 타겟 고르기 → AutoEQ
  - **개인화 (내 귀)**: 고역을 내 귀에 맞춤 · 피크 위치 찾기 톤
  - **취향**: 저음 · 고음 후보를 지금 음악에 걸어 듣고 고르기
- **HRTF 크로스피드 · 리버브**: 앱 내장, 켜고 양 조절 (컨볼루션 모드)
- **PC 와 주고받기**: QR 한 번으로 페어링 → 같은 와이파이에서 받기 · 보내기 (보낸 프리셋은 PC 프로필로 저장)
- **FIR 필터**: IR wav 를 가져와 PEQ 와 따로 또는 같이 사용
- **필터 편집 · 좌우 밸런스 · 원음 비교 · 클리핑 방지**
- **출력 기기별 프로필**: 블루투스 · USB · 유선 기기마다 프로필 연결, 그 기기에서만 적용
- **다크 테마 · 백업 · 복원 · GitHub 업데이트**

## 설치
[Releases](https://github.com/tetomikubobim/DDALKKAK-EQ-Mobile/releases) 에서 apk 를 받아 설치해요.
유튜브처럼 재생을 알리지 않는 앱에도 걸려면 DUMP 권한을 한 번 줘야 해요 (PC 또는 폰만으로 — [방법](docs/GUIDE.md#권한)).

## 문서
- [상세 설명](docs/GUIDE.md) — 기능 · 저음 정확도 · 권한
- [개발 · 빌드](docs/DEVELOP.md) — 빌드 · 릴리스 · 구조

## 연관 프로젝트
- [DDALKKAK-EQ (PC)](https://github.com/tetomikubobim/DDALKKAK-EQ_Customization_AutoEQ_Tool) — 측정 · AutoEQ · 개인화 · 좌우 밸런스 보정을 하는 Windows 프로그램. 폰과 프로필을 주고받아요

## 라이선스
[GPLv3](LICENSE) — 이 코드를 넣은 앱을 배포하려면 그 앱도 GPLv3 로 소스를 공개해야 해요. 예외 · 이름 사용: [NOTICE](NOTICE.md)
(v1.2.1 까지 공개한 버전은 MIT)
