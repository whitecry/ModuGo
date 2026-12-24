# 모두고 (ModuGo) 아키텍처 및 개발 가이드

이 문서는 **모두고(ModuGo)** 프로젝트에 참여하는 개발자를 위한 시스템 제약, 서비스 분기 규칙, 파일 구조, 권한, 동작 흐름, Rule-Base 자동화 진화 계획 및 기여 가이드입니다.

---

## ⚠️ 모두의 시한부

<p align="center">
  <img src="modugo_arch.jpg" width="100%" alt="모두고(ModuGo) 시스템 핵심 구조 및 아키텍처 제약" />
</p>

- **한시적·과도기적 보완 기술:** 정부·공공 주도의 통합 AI Agent(공공 AI 비서 등) 및 공식 음성 API가 정식 출시되기 전까지만 한시적으로 유효한 민간·오픈소스 보완 아키텍처입니다.
- **`AccessibilityService` 구조적 한계:**
    - **디바이스 파편화:** 제조사, OS 버전, 화면 비율(폴더블 등)별 UI 노드 구조 차이에 대응해야 합니다.
    - **타사 AI 앱 버전 종속:** 에이닷올, 카카오톡 등 외부 앱 업데이트 및 UI 개편 시 상시 유지보수가 필요합니다.
    - **기능 추가 한계:** 신규 연동 및 UI 구조 변경 시마다 앱별·케이스별 전용 노드 탐색 로직을 수동으로 대응해야 합니다.

## 2. 서비스 자동 분기 및 우선 연결 규칙

> ℹ️ **분기 규칙은 의무 사항이 아닙니다.**  
> 아래의 서비스 자동 분기 및 우선 연결 규칙은 '모두의 AI' 3개사(SKT 에이닷올, KT 이음큐브, 카카오 톡톡박사)의 현재 기능 분류를 참고해 잡은 초기 기준일 뿐, **의무 사항이 아닙니다.**  
> 앞으로 실제 테스트를 통해 **가장 사용하기 쉽고 사용자의 목적을 가장 잘 달성할 수 있는 서비스**가 최종 선정될 예정이며, 개발에 참여하는 누구든 원하는 서비스로 자유롭게 개발하여 <strong>PR(Pull Request)</strong>을 주시면 적극 검토해 반영하겠습니다.

| 요청 유형 | 연결 서비스 | 비고 | 
| ----- | ----- | ----- | 
| 전화 대신 걸기, 병원 예약, 공공 증명서 발급 | **SKT 에이닷올** | `출력/인쇄` 발화는 `발급`으로 자동 치환, 앱 미설치 시 카카오 톡톡박사로 폴백 | 
| KTX 예매·결제, 식당 예약 화면, 공공시설 예약, HWP 문서 | **카카오 톡톡박사** | 카카오톡 앱 연동 | 
| 부동산(직방), 금융(딥서치), 의류(무신사), 수학(콴다) 및 일반 문의 | **KT 이음큐브** | 웹(`https://ax.kt.com/eeumcube`) 즉시 연결 | 

### 전화 & 문자 바로 연결 (우선 연결)

* **전화 바로 연결:** `"전화"`, `"대신 걸"`, `"통화"`, `"상담"`, `"고객센터"`, `"병원"`, `"전화 예약"` 발화 시 앱·웹보다 대표번호(`SKT 에이닷올`: `15321000`, `KT 이음큐브`: `100`)로 즉시 연결합니다.
* **문자 바로 연결:** `"문자"`, `"메시지"`, `"sms"` 발화 시 정리된 문장을 채운 채로 기본 문자 앱을 엽니다.
* **화면으로 보기 우선 (예외 규칙):** `"앱"`, `"웹"`, `"화면"`, `"글"`, `"채팅"` 등 화면 보기를 명시하거나 증명서 발급·KTX 예매·식당 예약처럼 화면 조작이 필요한 경우에는 알맞은 AI 앱이나 웹으로 연결합니다.

## 3. 파일 구조 및 주요 아키텍처

### 1) Kotlin 소스 코드 (`app/src/main/java/kr/ai/ngg/modugo/`)

```text
app/src/main/java/kr/ai/ngg/modugo/
├── MainActivity.kt                   # 초기 설정(5개 필수설정 + [선택] 5단계 접근성 접기/펼치기), 큰 버튼 AI 퀵 메뉴(병원 예약 등), Gemini Nano 다운로드/고지문, 피드백 일괄 전송, 완전 종료 핸드셰이크
├── VoiceWakeOverlayService.kt        # 상시 음성 대기("모두야 가자!"), 플로팅 배지(👍/👎), 음성 안내, 실시간 파형 표시, 4x2 퀵 버튼
├── NanoRefineActivity.kt             # Gemini Nano 온디바이스 LLM 문장 정제용 투명 포그라운드 액티비티
├── GeminiNanoRefiner.kt              # ML Kit GenAI Prompt API 연동(On-Device 문장 정제) 및 규칙 기반 폴백
├── IntentRouter.kt                   # 발화 키워드 분류, 증명서 용어 정규화("출력"→"발급"), 3사 앱/웹/전화/문자 라우팅
├── ModuGoImeService.kt               # 말로 입력하는 쉬운 가상 키보드(InputMethodService), 자동 주입 및 전송 제어
├── ModuGoSendAccessibilityService.kt # [선택] 채팅 앱 입력란 자동 주입(ACTION_SET_TEXT) 및 전송 버튼 클릭(dispatchGesture)
├── ModuGoStateManager.kt             # 서비스·IME·액티비티 간 공통 상태 및 콜백 관리
└── FeedbackStore.kt                  # 칭찬(👍 카운트) 및 불만(👎 상세 내역) 로컬 저장, 일괄 전송 유틸
```

### 2) 리소스 및 설정 파일 (`AndroidManifest.xml` & `res/`)

```text
app/src/main/
├── AndroidManifest.xml                  # 앱 권한, 타사 앱 조회(<queries>), 액티비티·서비스 선언
└── res/
    ├── layout/
    │   └── notification_modugo.xml      # 상단 알림(RemoteViews) 커스텀 레이아웃 (큰 글씨 제목 22sp / 안내 18sp)
    ├── xml/
    │   ├── method.xml                   # '모두고 쉬운 키보드' 입력 방식 설정 (다른 키보드로 바로 전환 지원)
    │   ├── accessibility_service_config.xml # [선택] 자동 전송 도우미 설정 (접근성 도구 명시, 입력란 탐색 및 전송 클릭)
    │   ├── backup_rules.xml             # Android 11 이하 백업 규칙
    │   └── data_extraction_rules.xml    # Android 12+ 데이터 추출 및 백업 규칙
    ├── mipmap-*/                        # 앱 아이콘 (ic_launcher, ic_launcher_round)
    └── values/
        └── strings.xml                  # 앱 이름('모두고') 및 접근성 서비스 용도·개인정보·설정 안내 문구
```

### 3) 문서 및 이미지 (`docs/`)

```text
docs/
├── ARCHITECTURE.md                      # 본 개발자 가이드 문서
├── modugo_icon.png                      # 앱 아이콘
├── modugo_vision.jpg                    # 모두의 비전 이미지
├── modugo_arch.jpg                      # 시스템 핵심 구조 및 제약 이미지
└── usecase1.jpg                         # KTX 예매 실행 과정 이미지
```

## 4. 주요 권한 및 동작 요약

* **음성 및 상시 대기:** `RECORD_AUDIO`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MICROPHONE`, `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`
* **오버레이 및 편의 기능:** `SYSTEM_ALERT_WINDOW`(플로팅 배지·안내창), `CALL_PHONE`(전화 바로 걸기), `INTERNET`(피드백 일괄 전송 및 웹 연동)
* **타사 AI 앱 조회 (`<queries>`):** Android 11+ 환경에서 카카오톡(`com.kakao.talk`), SKT 에이닷올(`com.skt.nugu.apollo`) 설치 여부를 확인해 자동 분기·폴백
* **키보드 전환 지원 (`method.xml`):** `supportsSwitchingToNextInputMethod="true"` 옵션으로 기존에 쓰던 다른 키보드로 쉽게 전환 가능
* **접근성 보조 및 안내 (`accessibility_service_config.xml`, `strings.xml`):** `isAccessibilityTool="true"`로 고령층·시각장애인 접근성 보조 목적을 명시하고, 입력란 탐색(`canRetrieveWindowContent`) 및 전송 버튼 클릭(`canPerformGestures`)을 수행

## 5. 동작 흐름

1. **음성 호출:** `VoiceWakeOverlayService`가 `"모두야 가자!"`를 감지하면 음성 안내 후 사용자의 말을 인식합니다.
2. **문장 정제:** `NanoRefineActivity` → `GeminiNanoRefiner`가 기기 내부(On-Device)에서 추임새를 제거하고 증명서 요청의 `출력`을 `발급`으로 정리합니다. (미지원 기기는 기본 규칙 정제 사용)
3. **서비스 분기:** `IntentRouter`가 알맞은 운영사를 선택하고 클립보드 백업과 함께 대상 앱/웹/전화/문자를 실행합니다.
4. **텍스트 입력·전송:** 접근성이 켜져 있으면 `ModuGoSendAccessibilityService`가 자동 입력·전송하며, 꺼져 있으면 `ModuGoImeService`가 입력란을 눌렀을 때 바로 넣어줍니다.
5. **피드백 수집:** 플로팅 배지의 👍(칭찬 카운트) / 👎(음성 의견)으로 기기 내부에 모아둔 뒤, 사용자가 승인하면 GitHub Issues로 일괄 등록됩니다.

## 6. 접근성 서비스(자동화) 이해 및 Rule-Base 진화 계획

### 1) 접근성 서비스(`AccessibilityService`)란?

쉽게 말해 사용자를 대신해 화면의 버튼 위치나 입력창을 찾고, 자동으로 글자를 넣어주거나 눌러주는 **'안드로이드 내장 손가락 역할'** 입니다. 어르신이나 시각장애인분들이 여러 AI 앱을 일일이 터치하지 않고 말 한마디로 바로 전송까지 마칠 수 있게 하는 핵심 자동화 기능입니다.

### 2) 기기·OS·앱 파편화 대응을 위한 Rule-Base 설계

타사 AI 앱은 업데이트될 때마다 화면 구성이 바뀌고, 스마트폰마다 화면 크기(해상도)나 안드로이드 버전이 달라 단일 코드로 모든 기기를 대응하기 어렵습니다. 이를 해결하기 위해 기기·환경별 자동화 규칙(Rule-Base)으로 분리해 동작시키는 구조를 지향합니다.

* **조건 기준:** 기기 모델(해상도/비율), 안드로이드 버전, 연동할 AI 앱 버전
* **동작 방식:** 해당 환경에 맞는 입력창 탐색 규칙과 버튼 클릭 좌표/노드 탐색 규칙을 매칭해 자동화 수행

### 3) 향후 진화 계획 (최신 Rule 배포·적용)

* 현재는 앱 내부에 기본 규칙이 포함되어 있으나, 앞으로는 **기여자분들의 테스트와 참여로 모아진 기기별·버전별 동작 정보를 바탕으로 최신 Rule을 구성**할 계획입니다.
* 앱을 다시 설치·업데이트하지 않아도, 사용자가 **최신 Rule 데이터를 내려받아 자신의 기기·OS·AI 앱 버전에 맞는 Rule을 자동으로 적용**하는 방식으로 진화시키는 것이 우선 계획입니다.
* *이 구조보다 더 효율적이거나 안정적인 아이디어가 있다면 GitHub Issues 등으로 언제든 편하게 의견 남겨주세요!*

## 7. 피클(Pickle) 연동 설계 지점

외부 AI 에이전트 앱인 Pickle(`com.pickle.client`)을 기존 3사와 동일한 흐름("첫 요구 정제 → 앱 실행 → 자동 주입·전송")으로 연동하기 위한 4곳의 수정 지점입니다. (실기기 테스트 미완료)

1. `AndroidManifest.xml`: `<queries>`에 `com.pickle.client` 패키지 추가
2. `ModuGoStateManager.kt`: `isTargetPackage`에 `"PICKLE"` 추가
3. `IntentRouter.kt`: `PICKLE_PKG`, `getTargetPackage()`, `refineAndClassify()`의 `"피클"` 키워드 분기 및 `executeRoute()` 연결
4. `MainActivity.kt`: AI 서비스 바로가기 버튼 추가 (선택)

## 8. 피드백 중계 (Cloudflare Worker & GitHub Issues)

GitHub 계정이 없는 사용자도 앱 내 👎 음성 의견을 전송할 수 있도록 중계 Worker 구성을 지원합니다.

* **기본 방식 (서버 없음):** `FeedbackStore.openBatchGitHubIssue()`를 통해 GitHub Issue 작성 화면을 프리필로 오픈.
* **Worker 중계 구성 시:**
    * GitHub Fine-grained personal access token (`Issues: Read and write` 권한)
    * Cloudflare Worker 환경변수: `OWNER`, `REPO`, `GITHUB_TOKEN`
    * 처리 흐름: 앱 `POST` 요청 → 전화번호/주민등록번호 마스킹 → `user-feedback` 라벨로 GitHub Issues 자동 생성 → 로컬 `FeedbackStore.clearAll()`

## 9. 기여 안내 및 버전 규칙

* **Branch Protection:** `main` 브랜치는 직접 push가 제한되어 있습니다. **Fork → Pull Request**로 기여 가능합니다.
* **편한 기여 환경:** 코드 스타일이나 규칙에 너무 부담 갖지 마세요! 어차피 리뷰 과정을 거쳐 `main`에 머지되므로, 공동 관리자들이 규격에 맞춰 함께 다듬어 반영하겠습니다.
* **주석 유지 권장:** 기존 KDoc과 인라인 주석 원문은 가급적 유지하고, 새로 변경된 동작에 대해서만 주석을 추가·수정하길 권장합니다.
* **버전 규칙:** 유의적 버전(SemVer)을 따릅니다. (현재 개발 버전 `v0.2.1-alpha` → 첫 APK Release 예정 `v0.3.0-alpha` [마일스톤](https://github.com/whitecry/ModuGo/milestone/1) → 정식 스토어 출시 시 `v1.0.0`)