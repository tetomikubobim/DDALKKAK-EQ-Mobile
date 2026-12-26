# 다음 세션 인수인계 (2026-12-03 작성)

PC 앱이 v1.3.0 으로 올라감(크로스피드·리버브 등). v1.4.0 까지 커밋됨 (2026-12-24).
새 세션에서 이 문서부터 읽고 시작.
**가장 최근 작업은 [G. 전체 점검 · 수정](#g-전체-점검--수정-2026-12-22)** (2026-12-22). 1·2 장은 2026-12-03 기준의 옛 내용.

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
- 크로스피드는 좌우를 섞어서 **DynamicsProcessing(EqEngine) 으로 못 함 → 컨볼루션(ConvEngine) 경로에서만** 동작. 소리는 재생 캡처(MediaProjection)로 받음 (Shizuku 방식은 2026-12-09 롤백)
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
- [x] PC ↔ 폰 recipe 주고받기 실기 확인 (2026-12-09, n5005 · AKG N5005)
- [x] 스윕 실기 확인 (사용자, 2026-12-09)
- (정리용, 소리 차이 없음) Fr.GRID(480점) 와 RoomReverb.GRID(479점, 20Hz 첫 점 없음) 하나로 합칠지

### F. Shizuku · 머리 크기 맞춤 — 롤백 (2026-12-09, v1.2.1)
- 2026-12-06 에 컨볼루션을 Shizuku(AudioPolicy)로 바꾸고 크로스피드 머리 크기 맞춤(24개 모델)을 넣었으나,
  **실사용 후 사용자 결정으로 되돌림**: Shizuku 는 화면이 꺼지면 바로 초기화돼서 재생 캡처보다 불편, 머리 크기는 체감 차이 없음.
  → 컨볼루션은 다시 재생 캡처(MediaProjection) 방식. `shell/`, `ShizukuLink`, `HeadTest`, `HeadFit`, `spatial_builtin.json` 의 `heads` 삭제
- 남긴 것: **리미터** (`dsp/Limiter.kt`, ConvEngine 끝)는 안전장치로만. 크로스피드 headroom 만큼 프리앰프를 내리는 v1.2.0 방식으로 되돌림
  (넘칠 때만 줄이는 방식은 큰 곡에서 음량이 들썩일 수 있어서 사용자가 거부, 2026-12-09).
- 그대로: **크로스피드 극저역 수정** (PC 모델 · golden 반영)
- PC 도 머리 크기 맞춤 되돌림 (PC v1.4.1, 극저역 수정은 유지)
- [x] 블루투스 출력 확인 (사용자, 2026-12-09). 실제 지연은 잴 방법이 없어 측정 안 함 (예상 약 0.1초)

### G. 전체 점검 · 수정 (2026-12-22)
v1.3.0 위에서 작업. 버전은 1.4.0(10400)으로 올림 (사용자 결정, PC 는 2.2.0). 기능 설명은 GUIDE.md 에 반영함.

**고친 버그**

| 문제 | 원인 | 고친 방식 |
|---|---|---|
| 백업 복원 때 한글 이름 PC 프로필이 빠짐 | `Backup.read` 가 영문 파일 이름만 받음 | 모든 글자 · 숫자 허용 (경로 문자는 계속 거부). 예전 백업도 복원됨. 못 읽은 수를 복원 창에 표시 |
| 숫자 칸을 치는 중에 음량이 튐 (-12 → -1) | 글자마다 바로 적용 | `NumberField`: 완료 · 포커스 잃음 · 화면 나감 때 한 번만 |
| PC 에서 다시 받으면 폰에서 더한 값이 말없이 사라짐 | 프로필을 새로 만들어 덮어씀 | `Profile.phoneExtras` 가 있으면 물어보고 `keepExtrasIn` 으로 옮김 |
| `HD 600` / `HD-600`, 앞 40자가 같은 이름끼리 덮어씀 | id 가 같아짐 | `pcName` 저장 + `Profile.idForReceived`. 원래 있던 id 는 그대로, 겹칠 때만 해시를 붙임 |
| 컨볼루션 리미터가 설정을 무시하고 -1 dBFS 부터 누름 | 설정이 안 이어져 있었음 | 설정대로 켜고 끔, 0 dBFS 를 넘을 때만. 꺼도 지연은 같아서 소리가 안 끊김 |
| 화면을 돌리면 홈으로 가고 개인화 진행이 사라짐 | 화면을 새로 만듦 | MainActivity `configChanges` |
| 컨볼루션을 켜 두기만 해도 3초마다 dumpsys | 재생 여부를 안 봄 | `CaptureWatch` 가 점점 드물게 확인. `SessionWatcher` 의 15초 확인도 우리 소리는 빼고 셈 |
| 3초 조용하면 '캡처 안 됨'으로 영구 저장 | 한 번만 보고 판정 | 두 번 연속(약 6초)이어야 판정. 캡처된 적 있는 앱은 20초 넘게 기다리고 이번만 |
| 캡처가 끊기면 원래 소리까지 꺼진 채 남음 | 캡처 스레드가 조용히 끝남 | `ConvEngine.onLost` → 한 번 다시 열고, 안 되면 일반 EQ |
| 빠르게 켜고 끄기 · 서비스 재시작 때 강제 종료 (추정, 재현 못 함) | 포그라운드 전에 `stopService`, 시작 거부 예외 | `AppState.starting` 동안은 안 멈추고 서비스가 스스로 끝냄. 거부되면 앱을 열 때 `ensureService` |
| 타겟 · AutoEQ 계산 중에 바꾼 값이 사라짐 | 옛 레시피 위에 각각 계산 | `Refit`: 바꾼 것들을 최신 레시피에 차례로 얹어 다시 맞춤. 화면을 나가도 끝까지 |
| 밸런스 '빠르게'가 다른 대역 값을 말없이 지움 | 확인 없음 | 확인 창 |
| txt 의 `Gain +3.0` 을 건너뜀 / FIR 가져오기 실패 때 빈 프로필이 남음 / 자동 시작이 꺼져 있으면 업데이트 뒤 EQ 가 꺼짐 | | 각각 고침 |

**추가 · 변경**
- 홈: 실제 적용 상태 한 줄(`ui/HomeStatus.kt`), 원음 비교 되살림(FIR · 크로스피드 프리앰프까지 넣어 음량 맞춤, 홈을 떠나면 꺼짐),
  프로필 바로 바꾸기, 첫 사용 3단계 안내
- 개인화 전부 지우기 · 밸런스 전부 0 에 확인 창
- 앱을 나가면 테스트 소리를 멈춤. 개인화 테스트 중이었으면 돌아왔을 때 이어서
- PC 받기에서 안 쓰는 컨볼루션 IR 을 안 받음. 폰에 쌓인 `files/ir/` 는 새 버전을 처음 열 때 지움
- 쓰는 프로필이 없을 때 만든 프로필은 바로 사용. 측정 '목록 새로 받기'에 진행 표시

**확인한 것**
- 단위 시험 67개 통과 (새로 16개: `BackupTest` `ReceiveTest` `CaptureWatchTest` `HomeStatusTest` + 기존 시험에 추가), 린트 오류 없음
- 릴리스 빌드를 폰(안드로이드 16)의 배포판에 업데이트해서 확인: 업데이트 뒤 자동으로 다시 켜짐, 홈 상태, 비교 버튼, 프로필 바꾸기,
  회전, 숫자 칸, 10번 연속 켜고 끄기, 테스트 소리 멈춤 · 이어짐, AutoEQ 연속 변경, 확인 창
- 컨볼루션: 15초 무음에도 오판 없음, 캡처를 막는 앱은 약 6초 만에 일반 EQ, 멈춘 채 40초 동안 dumpsys 0번

**남은 일**
- [ ] 귀로 확인: 원음 비교 음량, 컨볼루션 리미터
- [ ] PC 에서 다시 받기(남기고 받기 · 전부 PC 값으로)와 백업 복원 실기 확인 (단위 시험만 함)
- [ ] 캡처가 저절로 끊겼을 때 복구 (일부러 만들지 못함), 첫 사용 안내 화면 (새로 깐 폰에서만 뜸)
- [x] 버전 올리기 (1.4.0 / 10400)
- [x] 커밋 (12-24). 릴리스 글은 `release/RELEASE_NOTES_v1.4.0.md`

**릴리스 노트 초안 (v1.3.0 대비)**
- 홈에서 원음 비교 · 프로필 바로 바꾸기 · 실제 적용 상태 표시, 처음 쓰는 사람을 위한 안내
- 백업 복원 때 한글 이름 프로필이 빠지던 문제 수정 (예전 백업 파일도 복원돼요)
- PC 에서 다시 받을 때 폰에서 더한 필터 · 게인 · FIR 을 남길 수 있음, 이름이 비슷한 프로필끼리 덮어쓰지 않음
- 컨볼루션: 배터리 사용 줄임, 조용한 구간을 '캡처 안 됨'으로 잘못 보던 문제 수정, 리미터가 설정대로 동작
- 숫자를 입력하는 동안 음량이 튀지 않음, 화면을 돌려도 개인화가 이어짐, 지우기 전에 확인
- 켜고 끌 때 앱이 강제 종료될 수 있던 문제 등 여러 버그 수정

### H. 모든 앱 컨볼루션 (직접 캡처, 2026-12-24)
- `engine/PrivAudio.kt`(소리 길 돌리기 · PrivInstr) · `engine/DirectStart.kt`(언제 다시 켤지 · 설정/해제) · `engine/SelfAdb.kt`(이 폰의 adbd 접속) · `ui/DirectCard.kt`. PC 쪽은 `app/core/adb.py` 의 `setup`, `app/ui/phone_dialog.py`
- 태블릿(안드로이드 14)에서 배포용(축소) 빌드로 확인: PC 설정 → 허용 창 → 켜짐, 앱 업데이트 뒤 8초, 재부팅 뒤 명령 없이 켜짐(컨볼루션 · 크로스피드도 이어짐), 끄기(폰 설정 되돌림)
- 다른 instrumentation(uiautomator · Appium 등)이 끝나면 시스템이 우리 권한도 같이 거둠 → 소리가 멈추면 스스로 다시 켬
- `am instrument` 가 남아 있으면 자동화 자리를 차지함 → 30초 뒤 정리. 실패는 부팅마다 세 번까지만 다시 시도 (시도마다 앱이 다시 시작돼서)
- 무선 디버깅 접속은 디버깅 허용의 '마지막 사용' 시각을 갱신하지 않음 → `adb_allowed_connection_time` 을 0 으로 (끄면 되돌림)
- 폰(S23, 안드로이드 16)은 사용자가 시험할 차례

### D. 기타
- [x] v1.2.1 (롤백 + 리미터 + 극저역), 릴리스 apk
- [ ] README/GUIDE 에 크로스피드·리버브 설명 (PC Short_Guide 9번 문구 참고: "HRTF 크로스피드를 통한 스피커 모사(기존 DSP들과 달리 음색 변경은 최소화)")
- 크로스피드 필터 **단독 내보내기는 하지 않음** (PC·폰 모두)

## I. DSP 탭 (2026-12-24)

사용자 결정: 크로스피드 · 리버브를 홈에서 빼서 'DSP' 탭으로. 하나씩 넣고 들어 본 뒤 다음으로.
- [x] ① 탭 + 옮기기: `ui/DspScreen.kt` (`rememberDspStarter` = 컨볼루션이 아니면 안내하고 바꿔서 켬, `DspStatus` = 홈의 한 줄). 태블릿에서 확인, 폰에 설치
- [x] ② Vital DSP: `dsp/Vital.kt`(식 · 처리 · `VitalStage` = 부드럽게 바꾸기), `ui/VitalCard.kt`, `model/VitalJson.kt`. 기준값은 PC `tools/make_dsp_golden.py`(엔진 코드를 빌드해 돌림) → `golden_vital.json`, 오차 1e-6 안
  - 차례: 캡처 → Vital → 크로스피드 → IR. PC 는 프리앰프 뒤에서 처리하므로 폰은 `levelDb` 로 배음 · 저음 컴프레서를 같은 크기에 맞춤
  - 넘침은 고정 프리앰프로: `AppState.dspHeadroomDb` = 크로스피드 + `Vital.headroomDb`(EQ 곡선까지 합쳐 PC 자동 프리앰프와 같은 규칙)
  - 태블릿(SM6225) 계산 시간: 처음 값 0.04ms, 다 켜면 1.3ms (한 블록 10.7ms)
  - **새 식 (12-26, v1.5.0)**: PC 가 원본 기기를 잰 값에 다시 맞춘 것을 그대로 옮김 (원본과 설정마다 제일 큰 오차 중앙 0.02 dB, 최악 0.14 — 자세한 것은 PC `HANDOFF.md` 7 의 'Vital DSP'). 처음 값 Process 40 · Bass Soft 12.
    `Vital.kt` = PC `vital.py`(응답 · 음량 맞춤) + `Vital.cpp`(처리): `VitalShape` 노브 값 → 식, `Fitter` 식 → 디지털 필터, `Lane` 필터 돌리기, `VitalProcessor.press` 저음 컴프레서(회로에 물린 저항, 좌우를 더한 저음을 들음).
    **표는 `VitalTables.kt` — 손으로 고치지 말 것.** PC `app/core/vital_tables.py` 를 고친 뒤 PC 의 `tools/make_vital_tables.py` 가 만듦 (두 저장소가 옆에 있어야 함).
    저장된 예전 값(`rev` 2)은 읽을 때 `Vital.fromRev2` 가 지금 눈금으로 (PC `vital.REV2` 와 같은 표, golden 의 `old` 로 비교). rev 3 이하의 Drive 는 0 으로. 넘침 계산은 PC 격자처럼 20 kHz 까지 (`PEAK_GRID`).
    Drive −100~100 = 필터로 들어가는 크기 −20.7~+5.6 dB, Split = 앞에 Soft 단 하나 더(세기 고정, Drive 는 여기에만). 배음은 노브가 아니라 나가는 소리의 제곱 · 세제곱으로 늘 작게(2배 샘플레이트에서). 그래프는 `VitalProcessor(linear = true)` 로 배음 · 컴프만 빼고 잼(Drive 는 보임).
    단위 시험만 통과(108개). PC 에서 잰 계산 시간: 512 프레임(10.7 ms)에 처음 값 0.05 ms · 다 켜면 0.12 ms, 값을 바꿀 때 필터 만들기 0.3~1 ms. **폰 소리 · 화면 · 폰에서의 계산 시간은 확인 안 함**. PC 와 같이 내야 함 (한쪽만 내면 같은 값인데 소리가 다름)
- 재생 앱 목록: `ui/AppKinds.kt` `splitApps`, 1분 넘게 소리 낸 앱은 `SessionWatcher.noteLong` 이 기억
- [x] ④ 딥 베이스 · 딸깍 진공관 · 골라 넣기 (12-26, v1.5.0). 가상 저음은 스피커용이라 폰에 안 넣음 (사용자 결정)
  - `dsp/DeepBass.kt`, `dsp/Tube.kt`(PC `Tube.cpp`, 48 kHz 만, 64샘플 늦음), `dsp/DspHeadroom.kt`(넘침을 합쳐서). 표 `TubeTables.kt` 는 PC `tools/make_tube_tables.py` 가 만듦 — 손으로 고치지 말 것. 기준값 `golden_tube.json`
  - 차례: 캡처 → Vital → 딥 베이스 → 진공관 → 디에서 → 크로스피드 → IR. 진공관도 `levelDb` 로 PC 와 같은 크기에서 곡선을 지남 (EQ 는 폰에서 뒤에 걸리므로 EQ 를 크게 쓰면 배음이 PC 와 조금 다름)
  - 넘침은 폰이 10 Hz 까지 봐서(PC 는 20 Hz) 딥 베이스를 켜면 PC 보다 0.6 dB 쯤 더 내림 — 일부러 그대로
  - 카드 목록 `engine/DspKind.kt` · `AppState.dspCards`(저장 `dspCards`), 틀 `ui/DspCard.kt`, 새 카드 `ui/ToneCards.kt`. 예전 버전에서 켜 뒀거나 값을 바꾼 DSP 는 카드가 남음 (`loadCards`)
  - 프로필이 없을 때 크로스피드만 걸리고 Vital 등과 프리앰프가 빠지던 것 고침 (`EqService.NO_PROFILE`)
  - 태블릿(TB331FC)에서 확인: 넣기 · 빼기 · 접기 · 노브 빨리 돌리기 · 전부 켜기, 끊김 0, 진공관 CPU 한 코어의 약 12 %. **귀로 듣는 확인은 안 함**
  - 기기 시험 때: `cmd media_session volume` 이 이 태블릿에서 안 먹음. 소리를 내기 전에 사용자에게 묻고, 볼륨이 정말 바뀌었는지 확인할 것
- [x] ③ 디에서: `dsp/DeEsser.kt`(PC `engine/core/DeEsser.h` 와 같음), `ui/DeEsserCard.kt`, 부드럽게 바꾸기는 Vital 과 같이 `dsp/FadeStage.kt`. 늘 소리 전체에, 처음엔 꺼짐. PC 의 '보컬에만'도 없앰
- [x] 실제 재생 소리로 계산 확인 (12-24, S23, 유튜브 앱 소리, 설정 7가지 × 약 7초): 캡처한 입력을 PC 엔진에 같은 값으로 넣은 결과와 차이 -140 dB 아래, Vital 을 세게(배음 · 저음 컴프레서) 켰을 때만 -95 dB (프리앰프를 0.1 dB 로 반올림해서). 재생 끊김 0
- [x] 폰 리모컨 (사용자 결정: 재생 · 이전/다음 · 위치 · 셔플 · 반복 · 곡 정보 · PC 볼륨 · 모드만, 탭 오른쪽 위 스위치로 끔. EQ 켜기 · 원음 비교 · 노래방 · 가사는 뺌): `link/PcRemote.kt` · `ui/RemoteScreen.kt`, PC 는 `app/core/remote.py` · `app/ui/phone_remote.py`, 형식은 PC `docs/mobile/protocol.md` 2.4
- [x] 1.4.1 (12-24): 쉬는 중에 컨볼루션을 직접 켜면 `Profile.withoutEq` 로 DSP 만 (전에는 이어폰용 EQ 가 스피커에 걸림) · 시작을 여러 번 눌러도 한 번만 · DSP 탭에 쉬는 이유 · 그래프에 가운데 소리
- [x] 1.4.2 (12-25, 태블릿에서 확인. 폰 S23(안드로이드 16)에서는 `--no-restart` 로 켜지는 것과 다른 접근성 서비스가 살아 있는 것 확인. 소리는 사용자가 폰에서 시험: 크로스피드 끊김 없음 · 갑자기 커지지 않음):
  - 다른 앱의 접근성 서비스를 막던 것: `PrivInstr.FLAGS` = 3 (`DONT_USE_ACCESSIBILITY` 만 주면 막힘. `DONT_SUPPRESS_…` 도 같이). **2 로 되돌리지 말 것**
  - 직접 캡처를 켠 앱이 죽으면 안 살아나던 것: `am instrument --no-restart` (다시 시작하면 시스템이 그 앱을 '시험용'으로 봐서 죽을 때 서비스까지 지움). 숨은 API 를 못 찾는 폰만 옛 방식 (`PrivAudio.reachable`)
  - 큰 소리가 새는 틈: 떼기를 30초 미룸(`SessionBook`) · 출력이 바뀌면 프리앰프 먼저(`EqEngine.guard`, `ConvEngine.hold`) · 효과를 만들 때 값까지 같이 · 풀린 효과를 5초마다 확인(`dropBroken`)
    태블릿에서 잰 값: 이어폰을 꽂은 뒤 큰 소리 130~215ms → 29~67ms, 멈췄다 재생 약 170ms → 0, 앱이 '닫힘'을 잘못 알린 뒤 20초 넘게 EQ 없음 → 계속 걸려 있음, 새 재생에 EQ 가 붙기까지 147~210ms → 92~162ms
  - 새 재생의 큰 소리: `engine/StartGuard.kt` = 재생이 없을 때 세션 0 을 프리앰프만큼 낮춰 두고, EQ 가 붙고 80ms 뒤 풂. 실제 출력(`dumpsys media.audio_flinger` 의 Signal power history, 50ms 간격)으로 8dB 큰 소리 0.15초 → 1dB 안쪽
    늘 낮춰 두고 EQ 의 프리앰프를 빼는 방식은 쓰지 말 것: 저지연 재생에는 안 먹어서 계속 크게 나고 알람은 작아짐 (잼)
  - 죽었다 살아난 뒤 첫 붙이기가 거부되던 것(시스템에 남은 옛 효과): 0.5초마다 다섯 번까지 다시 (`SessionWatcher.retry`)
  - 남은 것: '모든 앱 컨볼루션'으로 재생하는 중에 앱이 죽으면 다시 붙을 때까지 약 2.7초 원음 (태블릿 디버그 빌드). 앱 세션 모드는 옛 효과가 남아서 안 커짐.
    단 죽자마자 (0.1초 안) 시스템이 BECOMING_NOISY(이어폰 빠짐 신호)를 보내서, 그 신호에 멈추는 앱은 스스로 멈춤 (신호가 오는 것까지만 잼)
  - 저지연(FAST) 재생에는 세션 효과가 거부됨 (status -38 등) → `AppState.refusedApps` 로 홈에 안내. 직접 캡처에서는 걸리고 원음도 안 샘 (잼)
  - 겹쳐 시작한 재생은 약 0.15초 5dB 안팎 커짐. 재생이 없을 때의 SoundPool 은 48kHz 그대로 · 44.1kHz 는 프리앰프만큼 작아짐 (잼)
  - 로그 보내기: `engine/Feedback.kt` · `ui/SendLogDialog.kt`. 접수 주소와 규칙은 PC `app/core/feedback.py` · `tools/feedback/Code.gs` 와 같음 (받는 쪽은 안 고쳐도 됨, app 칸이 '폰 1.4.2')
  - 문구: 쉬는 중(다른 기기의 프로필)이라도 DSP 가 걸려 있으면 홈·알림에 'DSP 작동 중' (`AppState.dspActive`). 태블릿에서 확인, 폰 S23 에도 설치 (12-25 10:44, 폰에서 문구는 아직 안 봄)
  - 시험용 FIR: `release/test_ir/` (git 제외) — `test_phone.wav`(400Hz~3kHz 만), `test_left_muffled.wav`(왼쪽만 먹먹)
  - 직접 캡처 권한을 손으로 줄 때 `am instrument` 에 `-w` 를 꼭 붙일 것. `--no-restart` 만 주고 `-w` 를 빼면 시스템에 빈 기록이 남아 그 뒤로 계속 거부됨 (강제 종료해도 안 풀림, 태블릿에서 겪음)
- [x] 새 버전 알림 (12-24): 앱을 열 때 하루 한 번 확인 → 홈 카드 (`Updater.daily` · `UpdateBanner`). 1.3.0 이하는 이 기능이 없어서 알림이 안 감
- [x] DSP 탭 곡선 (12-24): `dsp/DspCurve.kt`(실제 처리 코드에 임펄스를 통과시켜 잼, PC DSP 탭과 같은 뜻) · `ui/DspGraph.kt`. 소리에 따라 달라지는 것(Bass Comp · 배음 · 디에서)은 안 보임
- 안 넣음: 스템EQ, BRIR 파일 가져오기. 곡 음량 맞춤은 비추천으로 둠. 라우드니스 보정도 안 넣기로 함 (사용자 결정, 12-24)
