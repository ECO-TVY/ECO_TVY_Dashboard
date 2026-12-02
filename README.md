# ECO_TVY_Dashboard
♻️ECO_TVY_Dashboard : 이미지 기반 쓰레기 객체 분류 모델 시각화 웹 대시보드♻️

## 모듈 구조

```
            ┌────────────────────────── ecotvy-api (실행 앱) ──────────────────────────┐
            │  컨트롤러 · 보안(JWT) · 설정 — 아래 모듈을 조립                              │
            └──────┬──────────────┬─────────────┬──────────┬───────────┬───────────┬──┘
                   ▼              ▼             ▼          ▼           ▼           ▼
   adapter-persistence   adapter-redis   adapter-s3   adapter-mail  adapter-ai   ecotvy-jenkins
        (JPA)              (캐시)          (AWS SDK)     (SMTP)      (WebClient)      │
                   └──────────────┴──────┬──────┴──────────┴───────────┘              │
                                         ▼                                            │
                                 ecotvy-application   포트(port.in/out)·서비스·DTO     │
                                         ▼                                            │
                                   ecotvy-domain      엔티티·BaseTimeEntity·도메인 규칙 │
                                         ▼                                            │
                                   ecotvy-common  ◀───────────────────────────────────┘
                                   예외·ErrorCode·ApiResponse (외부 의존 없음)
```

| 모듈 | 패키지 | 주요 외부 의존 |
|---|---|---|
| `ecotvy-common` | `common.exception` · `common.error` · `common.response` | 없음 |
| `ecotvy-domain` | `domain.*` · `domain.common.BaseTimeEntity` | JPA API |
| `ecotvy-application` | `application.port.in` · `application.port.out` · `application.service` · `application.dto` | Spring 기본 |
| `ecotvy-adapter-persistence` | `adapter.out.persistence` (+`.config`: JPA 감사·트랜잭션) | Spring Data JPA |
| `ecotvy-adapter-redis` | `adapter.out.redis` | Redis |
| `ecotvy-adapter-s3` | `adapter.out.s3` | AWS SDK |
| `ecotvy-adapter-mail` | `adapter.out.mail` | Spring Mail |
| `ecotvy-adapter-ai` | `adapter.out.ai` | WebFlux |
| `ecotvy-jenkins` | `infrastructure.jenkins` | WebFlux |
| `ecotvy-api` | `adapter.in.web` · `infrastructure.*` · `EcotvyApplication` | Web·Security 등 |

### 규칙
- **의존은 바깥 → 안쪽으로만.** 안쪽 모듈(common·domain·application)이 어댑터를 import하면 컴파일 오류가 납니다.
- **새 외부 연동**은 `application.port.out`에 인터페이스를 만들고, 기술에 맞는 `adapter-*` 모듈(없으면 새로)에서 구현합니다.
  새 어댑터 모듈은 `settings.gradle`에 `include`하고 `ecotvy-api/build.gradle`에 `runtimeOnly project(...)`로 추가합니다.
- 어댑터는 api 코드가 직접 참조하지 않으므로 `runtimeOnly`로 연결됩니다 (실행 시 스프링이 스캔해 주입).

## 실행

```bash
cp .env.example .env     # 값 채우기 (DB_PASSWORD, JWT_SECRET 필수)
./gradlew :ecotvy-api:bootRun
```

- `.env`와 `secretKey.json`은 **저장소 최상위** 기준으로 읽습니다.
- 배포 파일: `./gradlew :ecotvy-api:bootWar` → `ecotvy-api/build/libs/`
- 테스트: `./gradlew test` (단위 테스트, DB 불필요) · 앱 기동 테스트까지: `./gradlew test -PwithDb` (DB·Redis 필요)
- 보안 점검 결과와 운영 설정: [docs/SECURITY_REVIEW.md](docs/SECURITY_REVIEW.md)
