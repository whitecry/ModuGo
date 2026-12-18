<p align="center">
  <img src="docs/modugo_icon.png" width="120" alt="모두고(ModuGo) 아이콘" />
</p>

# 모두고 (ModuGo) — Android 전용 오픈소스 앱

<p align="center">
  <img src="https://img.shields.io/badge/version-v0.2.1--alpha-blue" alt="버전 v0.2.1-alpha" />
  <img src="https://img.shields.io/badge/platform-Android-green" alt="Android 전용" />
  <img src="https://img.shields.io/badge/license-GPL--3.0-orange" alt="GPL-3.0 라이선스" />
  <img src="https://img.shields.io/badge/Privacy-On--Device_AI-2ea44f" alt="On-Device AI" />
</p>

**모두고(ModuGo)**는 고령층 및 시각장애인 사용자가 한 번의 음성 호출(**"모두야 가자!"**)만으로 **SKT 에이닷올, KT 이음큐브, 카카오 톡톡박사**를 쉽고 빠르게 이용할 수 있도록 돕는 **안드로이드(Android) 전용** 오픈소스 AI 음성 라우팅 앱입니다.

> 📢 **iOS(아이폰) 앱 개발 및 Google Play 정책 통과에 힘을 보태주실 분을 찾습니다!**
> - **iOS(아이폰) 앱 개발:** 현재 모두고는 **Android 전용**으로 개발되었습니다. 이 저장소의 코드와 아키텍처(서비스 분기 규칙, 음성 UX 흐름, 피드백 수집 구조 등)를 활용해 **아이폰(iOS) 앱을 함께 만들어 주실 개발자분**의 참여를 기다립니다.
> - **Google Play `AccessibilityService` 정책 통과 지원:** 정식 스토어 등록을 앞두고, 구글의 **접근성 서비스(`AccessibilityService`) 심사 정책 및 소명 절차 통과**에 경험이 있거나 도움을 주실 수 있는 분을 찾습니다.

> 🤖 이 프로젝트는 **Gemini 4**를 활용해 **바이브코딩(Vibe Coding)** 방식으로 개발되었습니다.

---

## 🌟 모두의 비전

<p align="center">
  <img src="docs/modugo_vision.jpg" width="100%" alt="모두고(ModuGo) 모두의 비전" />
</p>

누구나 소외 없이, 말 한마디로 모든 AI 서비스를 자연스럽게 누리는 포용적인 AI 동반자 생태계를 지향합니다.

---

## 🚄 사용 예: KTX 예매

<p align="center">
  <img src="docs/usecase1.jpg" width="100%" alt="모두고(ModuGo) 초기 설정부터 KTX 예매까지 실행 과정" />
</p>

초기 설정부터 빠른 실행 메뉴, `'모두야 가자!'` 음성 호출 인식, KTX 라우팅 실행, AI 기차 예매 대화창 연동까지의 실제 동작 흐름입니다.

---

## ⚠️ 모두의 시한부

<p align="center">
  <img src="docs/modugo_arch.jpg" width="100%" alt="모두고(ModuGo) 시스템 핵심 구조 및 아키텍처 제약" />
</p>

- **한시적·과도기적 보완 기술:** 정부·공공 주도의 통합 AI Agent(공공 AI 비서 등) 및 공식 음성 API가 정식 출시되기 전까지만 한시적으로 유효한 민간·오픈소스 보완 아키텍처입니다.
- **`AccessibilityService` 구조적 한계:**
  - **디바이스 파편화:** 제조사, OS 버전, 화면 비율(폴더블 등)별 UI 노드 구조 차이에 대응해야 합니다.
  - **타사 AI 앱 버전 종속:** 에이닷올, 카카오톡 등 외부 앱 업데이트 및 UI 개편 시 상시 유지보수가 필요합니다.
  - **기능 추가 한계:** 신규 연동 및 UI 구조 변경 시마다 앱별·케이스별 전용 노드 탐색 로직을 수동으로 대응해야 합니다.

---

## 📲 설치 및 Google Play 스토어 등록 계획

- **정식 스토어 등록 예정:** 모두의 AI 기능을 일상에서 문제없이 사용할 수 있을 만큼 안정화되면 **Google Play 스토어**에 정식으로 등록할 예정입니다.
- **사전 이용 방법 (APK 다운로드 설치):** 스토어 등록 전까지는 이 저장소(**Releases**)에 수시로 업데이트되는 **최신 빌드 APK 파일을 직접 다운로드하여 설치**해 주셔야 합니다.
  - 설치 시 *"출처를 알 수 없는 앱 설치"* 허용 안내가 나올 수 있습니다.
  - 새 버전이 올라오면 최신 APK를 받아 덮어쓰기 설치해 주세요.

### 🎂 모두의 생일 (APK Release 계획)

| 버전 | 예정일 | 배포 형태 | 주요 계획 |
| :--- | :--- | :--- | :--- |
| **`v0.3.0-alpha`** | **2026.12.25** | APK (GitHub Releases) | 최소한의 기본 기능 안정화 후 배포 |

- **배포 기준:** 최소한의 기본 기능 안정화 작업을 마친 뒤 APK 파일을 배포합니다.
- **수동 설치 안내:** **개발자 옵션(개발자 기능) 활성화**, **출처를 알 수 없는 앱 설치 허용**, 접근성 권한 설정 등 상세한 수동 설치 방법은 배포 시점에 **Releases 페이지**에 함께 게시될 예정입니다.

---

## 🎯 프로젝트 목적 및 접근 방향

- **이용 창구 통합:** 여러 AI 서비스 앱/웹을 일일이 찾아 실행할 필요 없이, 단일 음성 창구에서 의도를 분류해 알맞은 서비스로 자동 연결합니다.
- **고령층·시각장애인 접근성:**
  - **'모두야 가자!' 음성 호출:** 말로 원하는 사항을 이야기하면 알맞은 AI 서비스에 내용을 전달하고 바로 전송할 수 있도록 돕습니다.
  - **큰 버튼 AI 서비스 메뉴 (퀵 메뉴):** 말하기 어렵거나 빠른 실행이 필요할 때, 화면의 큰 버튼(`전화 대신 걸기`, `병원 예약`, `KTX 예매·결제`, `식당 예약`, `증명서 발급`, `부동산 검색`, `쇼핑 검색`)으로 자주 쓰는 AI 기능을 바로 열 수 있습니다.
  - **말로 입력하는 쉬운 가상 키보드:** 작은 자판 대신 큰 음성 입력 버튼과 붙여넣기·지우기·전송 버튼으로 AI 채팅 입력을 편하게 돕습니다.
  - **전화·문자 바로 연결 지원:** 앱 조작이 어려운 경우 바로 전화나 문자 화면으로 연결해 드립니다.
- **온디바이스 AI 활용 & 개인정보 보호:**
  - **Gemini Nano 지원 기기:** 음성인식(STT) 내용을 <strong>외부 서버로 전달하지 않고 기기 내부(On-Device)</strong>에서 AI가 잘 알아들을 수 있는 자연스러운 문장으로 정제합니다. (미지원 기기는 기본 규칙 정제를 사용합니다.)
  - **보안 및 동의 기반 피드백:** 릴리즈 빌드에서 음성 텍스트 로깅을 제거하고, 사용자 승인을 받은 경우에만 피드백을 일괄 전송합니다.
- **오픈소스 협업:** 누구나 자유롭게 수정·기여할 수 있으며, 더 많은 공공·생활 AI 서비스 연동 확장을 지향합니다.

---

## 🧭 서비스 자동 분기 기준

| 요청 유형 | 연결 서비스 | 비고 |
| :--- | :--- | :--- |
| 전화 대신 걸기, 병원 예약, 공공 증명서 발급 | **SKT 에이닷올** | `출력/인쇄` 발화는 `발급`으로 자동 치환, 앱 미설치 시 카카오 톡톡박사로 폴백 |
| KTX 예매·결제, 식당 예약 화면, 공공시설 예약, HWP 문서 | **카카오 톡톡박사** | 카카오톡 앱 연동 |
| 부동산(직방), 금융(딥서치), 의류(무신사), 수학(콴다) 및 일반 문의 | **KT 이음큐브** | 웹(`https://ax.kt.com/eeumcube`) 즉시 연결 |

### 📞 전화 & 문자 바로 연결 (우선 연결)

복잡한 앱 화면을 찾지 않고도 바로 도움을 받을 수 있도록, 전화나 문자로 연결해 달라고 말씀하시면 **앱·웹보다 전화나 문자 채널을 먼저 연결**해 드립니다.

- **전화 바로 연결:**
  - `"전화"`, `"대신 걸"`, `"통화"`, `"상담"`, `"고객센터"`, `"병원"`, `"전화 예약"`처럼 말로 연결을 원하시면 앱을 찾지 않고 바로 전화를 겁니다. (단, 화면으로 보거나 문자를 보내달라는 말이 함께 없을 때)
  - 요청 내용에 맞는 곳의 대표번호로 즉시 연결됩니다. (`SKT 에이닷올`: `15321000`, `KT 이음큐브`: `100`)
  - 전화 걸기 권한이 꺼져 있으면 화면 아래에 안내 문구를 띄우고, 전화가 연결되면 화면 위 떠 있는 버튼 옆에 👍 / 👎 만족도 버튼이 나타납니다.
- **문자 바로 연결:**
  - `"문자"`, `"메시지"`, `"sms"`처럼 문자로 보내길 원하시면 기본 문자 앱을 바로 열어드립니다.
  - 말씀하신 내용을 보기 좋게 정리해 문자 입력창에 미리 채워두므로, 확인한 뒤 바로 보내기만 하면 됩니다.
- **화면으로 보기 우선 (예외 규칙):**
  - `"앱"`, `"웹"`, `"화면"`, `"글"`, `"채팅"`처럼 화면으로 보겠다고 말씀하시거나, 증명서 발급·KTX 예매·식당 예약처럼 화면 조작이 필요한 경우에는 전화나 문자 대신 알맞은 AI 앱이나 웹 화면으로 연결해 드립니다.

---

## 🧪 테스트 기기 및 OS 목록

```text
ModuGo
└── v0.2.1-alpha (개발 초기 버전)
    └── Android 16
        └── 갤럭시 폴드 8
            └── 테스트 범위: 최소한의 핵심 기능만 테스트됨
```

> **참고:** 현재 개발 초기(`v0.2.1-alpha`) 단계로 **최소한의 핵심 기능만 테스트**된 상태입니다.

---

## 🏗️ 파일 구조 및 주요 아키텍처

### 1) Kotlin 소스 코드 (`app/src/main/java/kr/ai/ngg/modugo/`)

```text
app/src/main/java/kr/ai/ngg/modugo/
├── MainActivity.kt                   # 초기 설정(필수 5단계 + 선택 접근성 접기/펼치기), 큰 버튼 AI 퀵 메뉴(병원 예약 등), Gemini Nano 다운로드, 피드백 일괄 전송
├── VoiceWakeOverlayService.kt        # 상시 음성 대기("모두야 가자!"), 플로팅 배지(👍/👎), 음성 안내, 실시간 파형 표시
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

### 3) 주요 권한 및 동작 요약 (`AndroidManifest.xml` & `res/`)

- **음성 및 상시 대기:** `RECORD_AUDIO`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MICROPHONE`, `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`
- **오버레이 및 편의 기능:** `SYSTEM_ALERT_WINDOW`(플로팅 배지·안내창), `CALL_PHONE`(전화 바로 걸기), `INTERNET`(피드백 일괄 전송 및 웹 연동)
- **타사 AI 앱 조회 (`<queries>`):** Android 11+ 환경에서 카카오톡(`com.kakao.talk`), SKT 에이닷올(`com.skt.nugu.apollo`) 설치 여부를 확인해 자동 분기·폴백
- **키보드 전환 지원 (`method.xml`):** `supportsSwitchingToNextInputMethod="true"` 옵션으로 기존에 쓰던 다른 키보드로 쉽게 전환 가능
- **접근성 보조 및 안내 (`accessibility_service_config.xml`, `strings.xml`):** `isAccessibilityTool="true"`로 고령층·시각장애인 접근성 보조 목적을 명시하고, 입력란 탐색(`canRetrieveWindowContent`) 및 전송 버튼 클릭(`canPerformGestures`)을 수행. `strings.xml`의 `accessibility_service_description`을 통해 대화 내용 미수집·미저장·미전송 원칙과 메인 스위치만 켜면 되는 간편 설정 방법을 안내

---

## 🔄 동작 흐름

1. **음성 호출:** `VoiceWakeOverlayService`가 `"모두야 가자!"`를 감지하면 음성 안내 후 사용자의 말을 인식합니다.
2. **문장 정제:** `NanoRefineActivity` → `GeminiNanoRefiner`가 기기 내부(On-Device)에서 추임새를 제거하고 증명서 요청의 `출력`을 `발급`으로 정리합니다. (미지원 기기는 기본 규칙 정제 사용)
3. **서비스 분기:** `IntentRouter`가 알맞은 운영사를 선택하고 클립보드 백업과 함께 대상 앱/웹/전화/문자를 실행합니다.
4. **텍스트 입력·전송:** 접근성이 켜져 있으면 `ModuGoSendAccessibilityService`가 자동 입력·전송하며, 꺼져 있으면 `ModuGoImeService`가 입력란을 눌렀을 때 바로 넣어줍니다.
5. **피드백 수집:** 플로팅 배지의 👍(칭찬 카운트) / 👎(음성 의견)으로 기기 내부에 모아둔 뒤, 사용자가 승인하면 GitHub Issues로 일괄 등록됩니다.

---

## 💬 사용 테스트·피드백 및 기여하기

- **많은 사용 테스트와 피드백이 모두고를 빠르게 발전시킵니다!**  
  직접 사용해 보시고 불편한 점, 오인식 사례, 추가되면 좋을 기능을 앱의 **👎 버튼(음성 의견) → 피드백 보내기** 또는 **GitHub Issues**로 자유롭게 남겨주세요. 제보해 주신 내용은 확인하는 대로 빠르게 반영해 개선하겠습니다.
- **Google Play `AccessibilityService` 정책 통과 도움:**  
  향후 스토어 정식 등록을 위해 구글의 접근성 서비스 정책 심사(동영상 증빙, 정책 소명 등) 통과에 경험이 있으시거나 도움을 주실 분은 Issues로 편하게 연락해 주세요.
- **iOS(아이폰) 앱 개발자 모집:**  
  본 프로젝트는 안드로이드 전용입니다. 이 코드와 아키텍처를 참고해 iOS 버전 모두고를 만들어 주실 분은 Issues나 Pull Request로 언제든 편하게 연락해 주세요.
- 버그 수정, 새로운 AI 서비스 연동, 접근성 개선 등 모든 Pull Request를 환영합니다.

---

## 📄 라이선스 (License)

이 프로젝트는 **GNU General Public License v3.0 (GPL-3.0)** 라이선스를 따릅니다.  
누구나 코드를 자유롭게 사용, 수정, 배포할 수 있으나, 수정하거나 파생된 결과물의 소스코드 역시 동일한 GPL-3.0 조건으로 공개해야 합니다.