# 다음 세션 인수인계 (2026-12-03 작성)

PC 앱이 v1.3.0 으로 올라감(크로스피드·리버브 등). 안드로이드 앱은 일부만 따라와 있고 **커밋 안 된 작업이 있음**.
새 세션에서 이 문서부터 읽고 시작.

---

## 1. PC 앱 v1.3.0 업데이트 내역 (DDALKKAK_EQ, 태그 v1.3.0)

### 새 기능
- **HRTF 크로스피드** (내보내기 탭 '미리 듣기' 줄 체크박스)
  - B&K 5128 HRIR 에서 앞 ±30° 스피커 경로만 뽑은 고정 모델 (`assets/spatial/virtual_speakers.json`, 생성기 `tools/make_spatial.py`)
  - 경로: center(양 채널 공통 전처리) → 왼쪽 귀 = ipsi(c_L) + contra(c_R, 295.6µs 지연), 오른쪽은 거꾸로. 전부 바이쿼드(IIR)
  - 전 방향 평균(DF)으로 정규화 + 가운데 소리 음색 보정 → **켜도 가운데 음색은 그대로**(1/3 옥타브 ±1dB). 타겟·틸트·개인화와 무관하게 얹으면 됨
  - 20kHz 위 초고역 피크 잡음 (예전엔 APO 프리앰프 -15dB 필요했던 원인)
  - 헤드폰 측정값·개인화 값과 **무관한 고정 필터**. 프리앰프만 EQ와 주파수별로 합쳐서 계산(`eq_preamp_db`)
- **리버브 추가** (크로스피드를 켜야 켤 수 있음)
  - 합성 작은 방 FIR (0.4초, predelay 9ms, RT60 0.30/0.27/0.21s, HP 150Hz, LP 12kHz)
  - 음색 보정: 리버브가 더하는 파워만큼 주파수별로 내리는 최소위상 FIR → 켜도 음색 ±1dB
  - **양 슬라이더 0~100% (기본 50%)**: 100% = 직접음 대비 -9dB, 50% = -15dB, 0% = -21dB. 프로필에 `spatial.amount` 로 저장
  - txt(바이쿼드)로는 못 넣음 → txt 저장·복사 시 "리버브는 txt 에 안 들어가요" 확인 창
- **취향: '내 타겟 + 하만 그룹 차이'** 모드 — 하만 MoA 가 아닌 타겟이면 타겟·틸트·점은 그대로 두고 그룹 차이만 더함
- **EQ 끔 음량 맞춤** (내보내기 미리 듣기) — EQ 끄기 할 때 켠 것과 음량 비슷하게
- 시작 화면(스플래시), 조용한 안내 창(`quiet_dialogs.py`)

### 내보내기 변경
- EqualizerAPO txt: 크로스피드를 켜면 `Copy`(가상 채널) 로 크로스피드가 들어감, 프리앰프 = EQ+크로스피드 합친 값
- 컨볼루션 WAV
  - 레이트 44.1k / 48k / 96k 만 (192k·384k 제거)
  - 크로스피드 끔: 저장 창에서 **파일 이름** 지정 (레이트 여러 개면 `이름_레이트.wav`)
  - 크로스피드 켬: **폴더** 고름 → 레이트마다 `이름_fromL.wav` · `이름_fromR.wav`(스테레오) + `이름 EqualizerAPO.txt`
    - 이유: EqualizerAPO 의 Convolution 은 IR 채널 1→L, 2→R 로만 걸어서 4채널 true stereo 를 못 씀(예전엔 R 에 반대쪽 경로가 걸려 좌우 임밸)
    - txt: `Copy: XLL=L XLR=L XRL=R XRR=R` → 채널별 Convolution → `Copy: L=XLL+XRL R=XLR+XRR`
    - 파일 이름은 ASCII 만 (APO 가 한글 경로를 깨뜨릴 수 있어서). 좌우 대칭 테스트 있음
  - 저장 후 큰 확인 창 대신 창 위에 작게 "저장했어요" 토스트 (`common.toast`)
- 크로스피드 필터만 따로 내보내기는 **일부러 안 넣음** (앱 존재가치 — 사용자 결정)
- **폰으로 보내기 묶음** (`docs/mobile/protocol.md` §spatial): `spatial` 에 모델 + `preamp`, `room`, `convolution`(4ch `spatial/{fs}`), `reverb`{rate 48000, taps, headroom_db, preamp, from_L, from_R}
  - 현재 리버브 FIR 은 **PC 에서 정한 양 하나로 구워서** 보냄 (`room_amount` 반영)

### PC 쪽 주요 파일
- `app/core/spatial.py` — SpatialModel / SpatialProcessor / room_ir / reverb_paths / RoomProcessor / eq_preamp_db / room_amount·room_drr_db
- `app/core/export.py` — true_stereo_ir, conv_files, apo_true_stereo_text, write_convolution_wavs
- `app/core/mobile.py` — 묶음 spatial/reverb, `tools/make_mobile_golden.py` → `docs/mobile/golden.json` (spatial_golden 포함)
- 테스트: `tests/test_spatial.py` 외 기존 전부 통과

---

## 2. 안드로이드 이전 상태 (커밋됨)

이전 세션에서 해 둔 것 (빌드·SpatialTest 통과했었음, `git status` 에 M/?? 로 남아 있음):
- `dsp/Spatial.kt` — PC 와 같은 IIR 크로스피드 (SpatialModel 파싱)
- `dsp/Reverb.kt` — PC 가 준 리버브 4경로 FIR 을 IIR 출력에 더함 (Convolver)
- `model/Profile.kt` — `spatial`, `spatialOn`, `reverbOn`, `spatialActive`, `reverbActive`
- `engine/ConvEngine.kt` `setSpatial(...)`, `engine/EqService.kt` `applySpatial(...)` (+ 프리앰프)
- `ui/ProfileScreens.kt` `SpatialCard` — 크로스피드 / 리버브 스위치 (이미 있음)
- `link/LinkClient.kt` 리버브 WAV 받기, `model/Store.kt` reverbFile, `golden.json` 갱신, `SpatialTest`

주의
- 크로스피드는 좌우를 섞어서 **DynamicsProcessing(EqEngine) 으로 못 함 → 컨볼루션(ConvEngine) 경로에서만** 동작. 소리는 Shizuku 도우미(`shell/`)가 AudioPolicy 로 받아 옴 (재생 캡처 방식은 2026-12-06 에 걷어냄)
- 빌드: `JAVA_HOME=C:/Android/jdk17`, `GRADLE_USER_HOME=C:/Android/gradle-home` (한글 사용자 경로 때문에 테스트 워커 깨짐)

---

## 3. TODO (다음 세션)

### A·B. 크로스피드 · 리버브 — 완료 (2026-12-04)
**사용자 결정: 크로스피드·리버브는 측정과 무관 → 프로필과 떼어 놓고 앱에서 따로 켜고 조절.**
- 모델·100% 방 IR 은 앱에 내장 (`assets/spatial/` = PC `docs/mobile/spatial_builtin.json` + `golden_room_L/R.wav`,
  PC `tools/make_mobile_golden.py` 가 만듦). PC 모델을 바꾸면 다시 복사 (`SpatialTest.builtinMatchesPc` 가 잡아냄)
- 앱 설정: `AppState.spatialOn / reverbOn / reverbAmount` (Store prefs, 백업에 포함). 묶음의 `spatial` 은 폰이 무시
- `engine/SpatialFx.kt` 내장 로드 · headroom · 리버브 계산 (`dsp/RoomReverb.kt`, PC 와 1e-7 일치 `RoomReverbTest`)
- 홈 카드(`ui/SpatialCard.kt`): 크로스피드 · 리버브 · 양(0~100%, 5%) · '끄고 비교'(IR·프리앰프 그대로, 80ms 크로스페이드)
- 컨볼루션이 아니면 켤 때 안내 창 → '바꾸고 시작'. 알림에 '크로스피드 켜기/끄기' (컨볼루션 중)
- 양 바꿀 때 리버브 크로스페이드, 같은 IR 이면 컨볼루션 IR 다시 안 만듦
- [ ] **실기 확인 남음**: 홈에서 크로스피드 켜기 → 컨볼루션 시작 → 리버브 양 · 끄고 비교 소리 확인

### C·E. 폰 단독 보정 · Squiglink — 완료 (2026-12-04)
**사용자 결정: 폰 단독이 기본. PC 묶음엔 최종 필터 + 만드는 법(recipe) 을 같이 보내서 PC 프로필도 폰에서 다시 보정.**
- `dsp/Fr.kt`(GRID 480점) · `dsp/Fitting.kt`(PC fitting.py 포팅, scipy 대신 범위 LM — 오차 PC 대비 ≈0.05dB, `FittingTest`)
- `tune/Targets.kt`(내장 타겟 `assets/targets/`, 점 편집·틸트·프리셋) · `tune/Calib.kt`(ISO 226 예측, 계단, 합치기, 스윕)
  · `tune/Recipe.kt`(state.py 파이프라인: 기기 보정 → 취향 차이 → 개인화) · `tune/Squig.kt` · `tune/TuneHub.kt`
- 기준값: PC `tools/make_phone_golden.py` → `golden_phone.json`, `golden_bundle_recipe.json` (test/resources 로 복사) — `TuneTest`, `SquigTest`
- 화면: `ui/TuneScreens.kt`(Squiglink 검색 · 새 프로필 · 타겟·AutoEQ), `ui/CalibScreen.kt`(개인화 · 스윕), `ui/PrefScreen.kt`
  (후보를 `AppState.preview` 로 지금 음악에 바로 걸기, 체감 음량 맞춤). 테스트 소리는 `engine/TestPlayer.kt`(그동안 EQ 잠깐 끔)
- `Profile.recipe` (저장·묶음 `recipe` 키, PC protocol.md §3.1). 필터를 손으로 고치면 '덮어써져요' 경고
- 실기 확인함: 검색(151곳 · 46856개) → 받기 → 새 프로필 AutoEQ → 개인화 라운드 → 취향 저음·고음
- [ ] 남음: 스윕 실기 확인, PC 에서 recipe 묶음 실제로 받아보기, Fr.GRID 와 RoomReverb.GRID(479점) 통일 검토

### F. 컨볼루션을 Shizuku 로 — 완료 (2026-12-06)
**사용자 결정: 재생 캡처(MediaProjection) 방식은 버리고 Shizuku 만.** 참고: EqualizerAPO-XT `docs/adr/0002-android-port.md`
- `shell/ShellAudio.kt`: 셸 UID 에서 동적 AudioPolicy (MIX_TYPE_PLAYERS · MEDIA/GAME/UNKNOWN · LOOP_BACK 만 · 우리 UID 제외) → `createAudioRecordSink`
- `shell/ShellCaptureService.kt`: Shizuku UserService. 바인더 호출은 `clearCallingIdentity` 로 (안 하면 권한 확인이 앱 UID 로 돼서 녹음기 생성 실패)
- `engine/ShizukuLink.kt` 연결·권한·상태, `ui/ShizukuStatus.kt` 상태 줄 (홈 컨볼루션 · 설정 → 진단)
- 실기 확인함 (S23, 안드로이드 16): 스포티파이(캡처 막는 앱) 소리 받음, 세션 EQ 떼어짐, 크로스피드 걸림, 몇 분 끊김 없음
- [x] **이어서 켜기**: 컨볼루션 모드에서 켜 두었다가 끊기면(재부팅 · Shizuku 꺼짐 · 자동으로 쉼) Shizuku 가 다시 준비되는 순간
  컨볼루션(+크로스피드였으면 크로스피드도) 다시 시작 (`Store.convWanted` · `convSpatial`, EqService 가 ShizukuLink.status 를 봄).
  다른 모드로 바꾸면 지움. **실기 남음: 실제 재부팅** (adb 로 Shizuku 를 끄는 건 막혀서 못 해 봄)
- [x] **리미터** (`dsp/Limiter.kt`): 컨볼루션 끝, 2ms 미리 보기 · -1 dBFS · 80ms 복귀 · 좌우 함께, 줄일 일 없으면 샘플 그대로.
  크로스피드 headroom 만큼 프리앰프를 내리던 것을 없앰 (켜도 음량이 안 줄어듦). PC 는 EqualizerAPO 에 리미터가 없어서 그대로 내림
- [x] **머리 크기 맞춤** (PC 먼저): 너비(반대쪽 귀 지연 ±2 샘플@48k) × 좌우(반대쪽 귀 크기 ±3dB, 1.5dB 씩) 24개를 PC 가 미리 만듦
  (`tools/make_spatial_heads.py`, center 는 기본 것 + 보정 PK ≤4개로 가운데 소리 그대로). 폰은 `spatial_builtin.json` 의 `heads`,
  홈 크로스피드 카드 '머리 크기' → 듣고 맞추기(`engine/HeadTest.kt`: 가운데 소리로 좌우 → 왼쪽 소리로 너비, 1번/2번/차이 없음) · 직접 고르기.
  모델을 바꾸면 ConvEngine 이 80ms 크로스페이드. 테스트 소리는 TestPlayer 가 크로스피드를 직접 걸어서 냄 (우리 UID 는 Shizuku 가 안 가져감)
- 뺀 것 (사용자 결정): 라우드니스(등청감) 보정, 귀 공진 다이나믹 EQ
- [ ] 블루투스 출력에서 확인, 실제 지연 측정 (예상 약 0.1초)
- [ ] (아이디어) Shizuku 가 켜져 있으면 DUMP 권한도 앱이 알아서 줌 (`pm grant` 를 도우미에서)

### D. 기타
- [ ] 앱 버전 올리기 (`versionName`/`versionCode`), 릴리스 apk
- [ ] README/GUIDE 에 크로스피드·리버브 설명 (PC Short_Guide 9번 문구 참고: "HRTF 크로스피드를 통한 스피커 모사(기존 DSP들과 달리 음색 변경은 최소화)")
- 크로스피드 필터 **단독 내보내기는 하지 않음** (PC·폰 모두)
