---
name: amp-verify
description: art-market-place 변경을 빌드/테스트로 검증하고 API↔문서↔프론트 경계면을 교차 비교할 때 사용. "검증", "테스트 돌려", "빌드 확인", "스키마 정합성", "QA", "완료 확인" 요청이나 모듈 구현 직후 점진 검증이 필요할 때 반드시 사용. qa-verifier 에이전트 전용.
---

# amp-verify — 검증·통합 정합성

명령을 **실제 실행**하고 출력을 근거로 보고한다. 추정 금지.

## 검증 명령

```bash
# 백엔드 (스키마 정합성 강제)
./mvnw test -Dspring.jpa.hibernate.ddl-auto=validate -Dspring.jpa.properties.hibernate.hbm2ddl.auto=validate

# 프론트 빌드
cd front && npm run build

# 스키마 단독 빠른 확인
./mvnw test -Dtest=SchemaValidationTest -Dspring.jpa.hibernate.ddl-auto=validate -Dspring.jpa.properties.hibernate.hbm2ddl.auto=validate
```

> 로컬 인프라 필요 시: `docker compose -f .docker-compose/docker-compose.yml up -d`.

## 핵심 원칙

- **점진 QA(incremental):** 전체 완성 후 1회가 아니라 모듈(엔티티→서비스→컨트롤러→이벤트) 완성 직후마다 검증. 늦게 잡을수록 비싸다.
- **경계면 교차 비교 (존재 확인이 아님):** 두 면을 동시에 읽고 대조한다.
  - API 응답 DTO ↔ 문서 엔드포인트 표 (필드·타입·상태코드).
  - 새 이벤트: 발행 측 payload ↔ 수신 리스너 시그니처.
  - (있다면) 프론트 훅 shape ↔ 백엔드 응답.
- **완료 판정:** step이 completed여도 검증 명령이 실패하면 완료 아님.

## 보고 형식 `_workspace/05_qa_report.md`

```
## 실행 명령 / 결과 (PASS|FAIL)
## 실패 로그 인용 (있으면 원문)
## 경계면 불일치 목록
## 미해결 항목 + 담당 에이전트
```

## 에러 핸들링

- 실패 시 원인 요약 후 담당 에이전트에 구체 수정 요청. **수정 지속 / 부분 롤백 / 전체 롤백** 판단이 필요하면 리더에 에스컬레이션. 승인 없이 실패 변경을 되돌리지 않는다.
