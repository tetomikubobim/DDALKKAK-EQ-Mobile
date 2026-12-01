# 딸깍 EQ (안드로이드)

PC 프로그램 **딸깍 EQ** 에서 만든 보정값을 폰의 **모든 앱 소리**에 거는 앱이에요 (루트 필요 없음).
메인 보정(측정 · AutoEQ · 개인화)은 PC 에서 하고, 폰은 받아서 적용하고 가볍게 다듬는 곳이에요.

> 개발 중 (0.1.0) · Android 10 이상

## 주요 기능
- **전역 PEQ**: 앱 세션 / 전역 / 컨볼루션(PC 와 같은 소리) 중 골라서 모든 재생 앱에 적용
- **PC 연동**: QR 한 번으로 페어링 → 같은 와이파이에서 '다시 받기' · 폰에서 고친 프리셋을 PC 로 보내기
- **FIR 필터**: IR wav 를 가져와 PC 필터와 따로 또는 같이 사용
- **프리셋 · 좌우 밸런스 · 출력 기기별 자동 전환 · 원음 비교**
- **백업 · 복원 · GitHub 업데이트**

## 설치
[Releases](https://github.com/tetomikubobim/DDALKKAK-EQ-Mobile/releases) 에서 apk 를 받아 설치해요.
유튜브처럼 재생을 알리지 않는 앱에도 걸려면 DUMP 권한을 한 번 줘야 해요 (PC 또는 폰만으로 — [방법](docs/GUIDE.md#권한)).

## 문서
- [상세 설명](docs/GUIDE.md) — 기능 · 저음 정확도 · 권한
- [개발 · 빌드](docs/DEVELOP.md) — 빌드 · 릴리스 · 구조

## 연관 프로젝트
- [DDALKKAK-EQ (PC)](https://github.com/tetomikubobim/DDALKKAK-EQ_Customization_AutoEQ_Tool) — 측정 · AutoEQ · 개인화 · 좌우 밸런스 보정을 하는 Windows 프로그램. 이 앱이 받는 보정값을 만들어요

## 라이선스
MIT
