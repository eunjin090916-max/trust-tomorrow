# 일해라 내일의 나 — Claude Code 작업 메모

전날 정한 폰/PC 사용 일정을 당일에는 못 바꾸게 하는 자기 통제 앱. 폰(안드로이드)과 PC(윈도우)가 Supabase 계정 하나로 일정을 공유한다.

## 구조
- `android/`: Kotlin + Jetpack Compose. `core/`(판정 규칙), `data/`(Supabase REST, 저장소, 동기화, 업데이트 확인), `guard/`(접근성 차단, 감시 서비스, Device Owner 보호), `ui/`
- `windows/TrustTomorrow/`: .NET 8 실행 파일 하나. 인자로 역할이 갈린다: 없음(설치 전=설치 창, 설치 후=상태 창), `--service`, `--agent`, `--install-run`, `--uninstall`
- `supabase/setup.sql`: 테이블(days, escapes, settings), RLS, 봉인 함수 `seal_time`, 비상탈출 함수 `use_escape`
- `shared/app.properties`: 서버 주소, publishable 키, 버전. 폰(gradle)과 PC(MSBuild)가 같이 읽는다
- `shared/policy_cases.json`: 판정 규칙 공용 테스트 사례. 폰과 PC 테스트가 둘 다 이 파일로 검사한다
- PC 일정 편집: 편집 창(일반 권한)은 로그인 정보가 없다. `Core/EditorLink.cs`(이름 있는 파이프)로 서비스에 부탁하고, 서비스가 봉인과 형식을 다시 검사한 뒤 서버에 저장한다
- 시간표 칸: 한 시간이 한 줄. 폰은 10분 6칸(`ui/TimeGrid.kt`), PC는 5분 12칸(`Agent/TimeGrid.cs`)
- `docs/index.html`: GitHub Pages 다운로드 페이지
- 이름: 전체 이름은 `일해라 내일의 나`, 짧은 이름은 `내일의 나`(폰 앱 이름, 바로가기, 작업 표시줄 알림). 영어 식별자 `TrustTomorrow`, `com.trusttomorrow.app`, 서비스 이름, 파일 이름은 바꾸지 않는다 (바꾸면 업데이트, 서명, 설치된 서비스가 이어지지 않는다)
- PC 설치: 시작 메뉴 바로가기는 매번, 공용 바탕화면 바로가기는 처음 한 번만 만든다(지운 사람에게 다시 생기지 않게)
- 폰 기기 관리자 켜기 화면(ACTION_ADD_DEVICE_ADMIN)은 FLAG_ACTIVITY_NEW_TASK를 붙이면 안드로이드가 바로 닫는다. 결과를 받는 방식으로 연다
- 폰 강한 잠금(`guard/Strict.kt`에 판정): 보호 시간에 맨 앞 앱뿐 아니라 화면에 떠 있는 앱 창 전부(분할 화면, 팝업, PIP)를 보고, 알림창·빠른 설정은 바로 닫고, 최근 앱 화면은 홈으로 보낸다. 알림창은 통화 중(AudioManager 모드가 NORMAL이 아님), 잠금 화면, 전원 메뉴, 볼륨 창에서는 건드리지 않는다
- 접근성이 꺼졌을 때의 예비 감시(`guard/FallbackGuard.kt`): 감시 서비스가 1초마다 사용 정보로 맨 앞 앱을 보고, '다른 앱 위에 표시' 가림막을 덮는다. 가림막 화면은 `guard/BlockOverlay.kt` 하나를 같이 쓴다
- `.github/workflows/release.yml`: 릴리스 발행 시 APK, Setup.exe를 빌드해 첨부

## 지켜야 할 규칙
- 판정 규칙(Policy.kt, Policy.cs)은 항상 둘 다 같이 바꾸고 `policy_cases.json`에 사례를 추가한다
- 시간은 한국 시간(UTC+9) 고정. D일 일정의 봉인 = 전날 23:00 KST. 봉인 판정은 서버(DB now())가 한다
- 기기 시계 대신 서버 응답의 Date 헤더로 보정한 TrustedClock을 쓴다
- Supabase refresh 토큰은 쓸 때마다 바뀐다. 새 토큰은 다른 일보다 먼저 저장한다 (안 그러면 로그아웃됨)
- 비밀번호를 바꾸면 Supabase가 다른 기기의 로그인을 모두 끊는다. PC의 다시 로그인은 설치할 때 쓴 계정만 받는다 (빈 계정으로 갈아타서 일정을 피하지 못하게)
- 비밀번호 재설정은 메일 링크가 아니라 코드로 한다 (`ui/ResetScreen.kt`). Supabase의 Reset password 메일 양식은 `supabase/recovery_email.html`이고 `{{ .Token }}`이 꼭 있어야 한다. 코드는 한 번만 쓸 수 있다
- 서버 응답에 일정이 없다고 기기의 사본(오늘 일정)을 지우지 않는다
- 애매하면 '자유' 쪽으로 판정한다 (데이터가 깨져도 기기가 잠기지 않게)
- 전화, 긴급 전화, 홈 화면은 어떤 경우에도 막지 않는다
- 서명 키(`android/keystore/`, `*.jks`)와 Supabase secret 키는 저장소에 넣지 않는다. 서명 키는 GitHub Secrets(KEYSTORE_BASE64, KEYSTORE_PASSWORD)에만 있다
- 앱 화면 문구와 사용자 문서(README, `docs/`, 메일 양식)는 한국어 경어체(해요체: ~해요, ~해 주세요). CLAUDE.md와 코드 주석은 평서체(~다)
- 비상탈출 때 따라 쓰는 글귀는 `core/Quotes.kt`에 있다. 따라 쓰는 문장에는 한글, 띄어쓰기, `. , ? !`만 넣고(한글 키보드만으로 치게), 말한 사람과 출처는 `source`에 따로 둔다. `QuotesTest`가 검사한다
- 새 블록의 허용 앱(폰)과 허용 프로그램(PC)은 마지막으로 정한 목록을 미리 넣는다

## 명령
```bash
cd android && ./gradlew :app:testDebugUnitTest      # 폰 테스트
cd android && ./gradlew :app:assembleRelease        # 서명하려면 android/keystore/signing.properties 필요
dotnet test windows/TrustTomorrow.Tests             # PC 테스트
dotnet publish windows/TrustTomorrow -c Release -o out   # 리눅스, 맥에서도 빌드됨 (EnableWindowsTargeting)
```

## 새 버전 내기
`shared/app.properties`의 version을 올리고 커밋 > GitHub Releases에서 `v버전` 태그로 릴리스 발행 > Actions가 빌드해서 첨부.

## 아직 남은 일
- 실제 Supabase 서버를 거친 폰-PC 왕복 테스트를 아직 하지 않았다 (가짜 서버 테스트와 로컬 DB 규칙 테스트만 통과)
- 실제 기기 테스트가 필요하다: 삼성 폰의 접근성 차단 동작, 윈도우 서비스 설치와 로그아웃, 설치 창 화면 배치
- 2027년부터 안드로이드 개발자 인증이 전 세계로 확대된다. APK 직접 배포를 계속하려면 Android Developer Console에 개발자와 앱 등록이 필요하다
