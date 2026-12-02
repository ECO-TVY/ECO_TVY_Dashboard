# ECO_TVY_Dashboard
♻️ECO_TVY_Dashboard : 이미지 기반 쓰레기 객체 분류 모델 시각화 웹 대시보드♻️

## 모듈 구조

```
ecotvy (root)
├── ecotvy-core   도메인·유스케이스·포트·서비스 + 공통 예외/에러코드 (라이브러리)
└── ecotvy-api    실행되는 Spring Boot 앱 (웹·영속성·외부 연동 어댑터, 보안, 설정)
```

| 모듈 | 패키지 | 내용 |
|---|---|---|
| `ecotvy-core` | `domain` | JPA 엔티티, enum, 도메인 규칙 |
| | `application` | `port.in`(유스케이스) · `port.out`(외부 연동 인터페이스) · `service` · `dto` |
| | `common` | `exception`(BusinessException 등) · `error.ErrorCode` · `entity.BaseTimeEntity` |
| `ecotvy-api` | `adapter.in.web` | 컨트롤러, 전역 예외 처리 |
| | `adapter.out` | JPA·Redis·S3·메일·AI 서버 등 `port.out` 구현 |
| | `infrastructure` | 보안(JWT), 설정, AOP, Jenkins 연동 |

**의존 방향은 `ecotvy-api → ecotvy-core` 한 방향만 허용됩니다.** core는 api를 참조할 수 없으므로(컴파일 오류),
DB·외부 서비스가 필요하면 core에 `port.out` 인터페이스를 두고 api에서 구현하세요.

## 실행

```bash
cp .env.example .env     # 값 채우기 (DB_PASSWORD, JWT_SECRET 필수)
./gradlew :ecotvy-api:bootRun
```

- `.env`와 `secretKey.json`은 **저장소 최상위** 기준으로 읽습니다.
- 배포 파일: `./gradlew :ecotvy-api:bootWar` → `ecotvy-api/build/libs/`
- 테스트: `./gradlew :ecotvy-core:test` (서비스·도메인 단위 테스트, DB 불필요)
