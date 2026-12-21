# 일해라 내일의 나

어제의 내가 정한 일정대로 오늘의 폰과 PC를 쓰게 돕는 앱이에요.

- 내일 일정은 오늘 밤 23:00(한국 시간)까지만 고칠 수 있고, 그 뒤로는 서버가 수정을 거절해요.
- 일정 블록은 세 종류예요: **기기 없이**(폰, PC 모두 잠금), **정해서 사용**(기기, 앱, 시간 지정), **쉬는 시간**(자유).
- **비상탈출**은 한 달에 2번이에요. 응원 글귀를 10개 이상(400자 이상) 따라 쓰고 5분을 기다리면 지금 블록 하나가 풀려요. 한글 키보드만 있으면 되고, 글귀를 말한 사람과 출처는 따라 쓰지 않아요. 글귀는 `android/app/src/main/java/com/trusttomorrow/app/core/Quotes.kt`에 있어요.

내려받기 페이지: `https://<GitHub 계정>.github.io/<저장소 이름>/`

## 구조

| 폴더 | 내용 |
|---|---|
| `android/` | 폰 앱 (Kotlin, Jetpack Compose). 접근성 서비스로 앱을 가리고(분할 화면, 팝업 창 포함), 보호 시간에는 알림창과 최근 앱 화면을 닫아요. 접근성이 꺼지면 감시 서비스가 사용 정보와 '다른 앱 위에 표시'로 대신 막아요 |
| `windows/` | PC 프로그램 (.NET 8, 실행 파일 하나). 설치 창, 윈도우 서비스, 트레이 앱이 모두 이 파일 하나예요 |
| `supabase/setup.sql` | 서버 설정. 테이블, 행 단위 보안, 봉인 규칙, 비상탈출 함수 |
| `shared/` | 폰과 PC가 같이 쓰는 설정(`app.properties`)과 판정 규칙 테스트 사례 |
| `docs/` | 내려받기 페이지 (GitHub Pages) |
| `.github/workflows/release.yml` | 릴리스를 만들면 APK와 PC 설치 파일을 빌드해서 붙여요 |

## 처음 한 번 할 일

1. **Supabase**
   - SQL Editor에서 `supabase/setup.sql`을 실행해요.
   - Authentication > Sign In / Providers > Email에서 **Confirm email**을 꺼요. (기본 메일 서비스는 팀 주소로만 보내기 때문)
   - 비밀번호를 메일로 재설정하려면 메일 발송 서비스(Brevo)를 연결해요.
     1. Brevo에서 발신 주소를 등록하고, Settings > SMTP & API > SMTP에서 SMTP 키를 만들어요.
     2. Supabase의 Authentication > Emails > SMTP Settings에서 **Enable custom SMTP**를 켜요. Host는 `smtp-relay.brevo.com`, Port는 `587`, Username과 Password는 Brevo의 SMTP 로그인과 SMTP 키예요. SMTP 키는 여기에만 넣고 저장소에 올리지 않아요.
     3. Authentication > Emails > Templates > Reset password에 `supabase/recovery_email.html`의 제목과 본문을 붙여 넣어요. 앱은 링크가 아니라 코드(`{{ .Token }}`)를 써요.
2. **GitHub Secrets** (Settings > Secrets and variables > Actions > New repository secret)
   - `KEYSTORE_BASE64`: 앱 서명 키 파일을 base64로 바꾼 값
   - `KEYSTORE_PASSWORD`: 서명 키 비밀번호
   - 서명 키 파일은 저장소에 올리지 말고 따로 보관해요. 잃어버리면 이미 설치한 사람에게 업데이트를 줄 수 없어요.
3. **GitHub Pages** (Settings > Pages)
   - Source: Deploy from a branch, Branch: `main`, 폴더: `/docs`

## 새 버전 내기

1. `shared/app.properties`의 `version`을 올려요. (예: `1.1.0` > `1.2.0`)
2. Releases > **Draft a new release** > Choose a tag에 `v1.2.0`을 쓰고 Create new tag > **Publish release**.
3. Actions 탭에서 빌드가 끝나면(약 10분) 릴리스에 `TrustTomorrow.apk`, `TrustTomorrow-Setup.exe`가 붙어요.
4. 이미 설치한 사람은 폰 앱 홈 화면과 PC 트레이 아이콘에서 새 버전 알림을 받아요.

## 보안 메모

- `shared/app.properties`의 `sb_publishable_...` 키는 앱에 들어가도 되는 공개 키예요. 데이터는 행 단위 보안 규칙이 지켜요.
- `sb_secret_...` 키는 어디에도 넣지 않아요.
- 봉인과 비상탈출 횟수는 서버(DB)가 서버 시각으로 판정해요. 기기 시계를 바꿔도 소용없어요.

## 테스트

```bash
# 폰 앱: 판정 규칙, 서버 통신, 비상탈출 글귀
cd android && ./gradlew :app:testDebugUnitTest
# PC 프로그램: 판정 규칙, 서버 통신
dotnet test windows/TrustTomorrow.Tests
```

판정 규칙은 `shared/policy_cases.json` 하나로 폰과 PC를 같이 검사해요.
