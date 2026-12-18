# 모두고 (ModuGo)

**모두고(ModuGo)**는 고령층 및 시각장애인 사용자가 한 번의 음성 호출(**"모두야 가자"**)만으로 **SKT 에이닷올, KT 이음큐브, 카카오 톡톡박사**를 쉽고 빠르게 이용할 수 있도록 돕는 오픈소스 안드로이드 음성 AI 라우팅 앱입니다.

## 🎯 프로젝트 목적 및 접근 방향

- **이용 창구 통합:** 여러 AI 서비스 앱/웹을 일일이 찾아 실행할 필요 없이, 단일 음성 창구에서 의도를 분류해 최적의 서비스로 자동 연결합니다.
- **고령층·시각장애인 접근성:** 상시 음성 대기(`모두야 가자`), 큰 버튼 퀵 메뉴, 7-바 실시간 음성 파형 안내, 하단 시스템 네비게이션 바 간섭을 없앤 커스텀 쉬운 키보드를 제공합니다.
- **온디바이스 AI 활용 & 개인정보 보호:** Google ML Kit GenAI Prompt API(Gemini Nano)로 기기 내부에서 문장을 정제하며, 릴리즈 빌드에서 음성 텍스트 로깅을 제거하고 사용자 동의 기반으로만 피드백을 수집합니다.
- **오픈소스 협업:** 누구나 자유롭게 수정·기여할 수 있으며, 더 많은 공공·생활 AI 서비스 연동 확장을 지향합니다.

## 🧭 서비스 자동 분기 기준

| 요청 유형 | 연결 서비스 | 비고 |
| :--- | :--- | :--- |
| 전화 대신 걸기, 병원 예약, 공공 증명서 발급 | **SKT 에이닷올** | `출력/인쇄` 발화는 `발급`으로 자동 치환, 앱 미설치 시 카카오 톡톡박사로 폴백 |
| KTX 예매·결제, 식당 예약 화면, 공공시설 예약, HWP 문서 | **카카오 톡톡박사** | 카카오톡 앱 연동 |
| 부동산(직방), 금융(딥서치), 의류(무신사), 수학(콴다) 및 일반 문의 | **KT 이음큐브** | 웹(`https://ax.kt.com/eeumcube`) 즉시 연결 |

## 🏗️ 파일 구조 및 주요 아키텍처

```text
app/src/main/java/kr/ai/ngg/modugo/
├── MainActivity.kt                  # 초기 설정(필수 5단계 + 선택 접근성), 6개 퀵 메뉴, Gemini Nano 다운로드, 피드백 일괄 전송
├── VoiceWakeOverlayService.kt       # 상시 음성 대기("모두야 가자"), 플로팅 배지(👍/👎), 음성 파형(VoiceWaveformView), TTS 안내
├── NanoRefineActivity.kt            # Gemini Nano 온디바이스 LLM 호출용 투명 포그라운드 액티비티
├── GeminiNanoRefiner.kt             # ML Kit GenAI Prompt API 연동 및 규칙 기반 폴백 정제
├── IntentRouter.kt                  # 발화 키워드 분류, 증명서 용어 정규화("출력"→"발급"), 3사 앱/웹/전화/문자 라우팅
├── ModuGoImeService.kt              # 커스텀 쉬운 키보드(InputMethodService), 클립보드/대기 문장 자동 주입 및 전송 제어
├── ModuGoSendAccessibilityService.kt # [선택] 채팅 앱 입력란 자동 주입(ACTION_SET_TEXT) 및 전송 버튼 클릭(dispatchGesture)
├── ModuGoStateManager.kt            # 서비스·IME·액티비티 간 공통 상태 및 콜백 관리
└── FeedbackStore.kt                 # 칭찬(👍 카운트) 및 불만(👎 상세 내역) 로컬 저장, 일괄 전송 유틸
