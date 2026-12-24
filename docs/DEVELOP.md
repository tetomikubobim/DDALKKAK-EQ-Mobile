# 딸깍 EQ (안드로이드) — 개발 · 빌드

[← README](../README.md) · [상세 설명](GUIDE.md)

## 빌드
JDK 17 · Android SDK (platform 35, build-tools 35.0.1) 필요.
```
gradlew assembleDebug          # app/build/outputs/apk/debug/app-debug.apk
gradlew assembleRelease        # app/build/outputs/apk/release/app-release.apk (배포용, 약 4MB)
gradlew testDebugUnitTest      # PC 와 같은 계산인지 (app/src/test/resources/golden.json)
```
배포 서명 키는 `keystore/` (저장소에 안 올림). 없으면 release 도 디버그 키로 서명됨.

릴리스 (앱 안 업데이트가 찾는 것):
1. `app/build.gradle.kts` 의 `versionName` 올리고 `versionCode` 를 주*10000 + 부*100 + 수 로 (예: 1.0.1 → 10001)
2. `gradlew assembleRelease` → GitHub 릴리스 태그 `v1.0.1` 에 `DDALKKAK_EQ_Mobile_v1.0.1.apk` (이름은 .apk 로 끝나면 아무거나)를 붙여 올림 (초안·프리릴리스는 안 찾음)
3. **항상 같은 키로 서명**해야 업데이트가 됨. 디버그 빌드로 깔린 폰은 한 번 백업 → 삭제 → 설치 → 복원
**키 파일과 `keystore.properties`(비밀번호)를 잃으면 업데이트를 낼 수 없으니 따로 백업.**
`golden.json` 은 PC 저장소의 `docs/mobile/golden.json` 을 복사한 것 (PC 쪽 계산이 바뀌면 다시 복사).

> Windows 에서 사용자 폴더 경로에 한글이 있으면 빌드 도구가 오류를 낼 수 있어요.
> `JAVA_HOME` · Android SDK · `GRADLE_USER_HOME` 을 영문 경로(예: `C:\Android\...`)에 두세요.

## 구조
```
dsp/     Biquad(RBJ) · Eq(프리앰프·비교 음량) · Balance(좌우 피팅)   ← PC 와 같은 식
model/   Profile(PC 묶음 → 프로필) · Store(파일·설정) · Backup(zip 백업·복원)
link/    LinkClient (QR 파싱 · UDP 찾기 · HTTP 받기)
engine/  EqEngine(DynamicsProcessing) · EqService(포그라운드) · AppState · NoisePlayer(좌우 밸런스 노이즈) · Updater(GitHub 릴리스)
         ConvEngine(재생 캡처 → 컨볼루션) · CaptureWatch(캡처를 막는 앱 가려내기) · Refit(타겟 · AutoEQ 다시 맞추기)
         PrivAudio(직접 캡처: 셸 권한으로 소리 길을 돌림) · DirectStart(그 권한을 재부팅 뒤 스스로 다시 켜기) · SelfAdb(이 폰의 adbd 에 접속)
ui/      Compose 화면 (EQ · 프로필 · 설정(PC 연결 · 백업 · 업데이트) · 좌우 밸런스) · HomeStatus(홈의 적용 상태 문구)
```
연동 형식·계산 약속: PC 저장소 `docs/mobile/protocol.md`
