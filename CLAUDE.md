# 믿는다, 내일의 나 — Claude Code 작업 메모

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
- 앱 화면 문구와 문서는 한국어 평서체(~다)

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
