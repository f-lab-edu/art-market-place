---
name: amp-schema-docs
description: art-market-place의 스키마 스냅샷(docs/_ddl.sql)과 도메인 문서(PRD/ADR/ARCHITECTURE)를 코드 변경과 동기화할 때 사용. "스키마 갱신", "DDL 반영", "문서 업데이트", "ADR 작성", "엔티티 바뀜" 같은 요청이나 엔티티/동작 변경 시 반드시 사용. schema-doc-keeper 에이전트 전용.
---

# amp-schema-docs — 스키마·문서 동기화

엔티티/동작 변경을 스키마 스냅샷과 문서에 반영한다.

## 규칙

- **엔티티 변경 = 스키마 변경.** 컬럼 추가/nullable 변경/제약 변경은 `docs/_ddl.sql`과 도메인 문서에 함께 반영. `SchemaValidationTest`(JPA↔PostgreSQL) 통과할 DDL 작성.
- DDL은 JPA 매핑과 정확히 일치(컬럼명 snake_case, nullable, length, 타입, 유니크/인덱스 제약).
- 새 아키텍처 결정(소유 모델, 도메인 간 이벤트 흐름 등)은 **ADR**로 기록. 기존 ADR 형식 준수: `상태 / 범위 / 맥락 / 결정 / 근거 / 트레이드오프·한계 / 향후 과제`. 파일명 `docs/<domain>/adr/ADR-00N-<slug>.md`.
- destructive SQL 작성/실행 금지. `_ddl.sql`은 참고용 스냅샷 갱신에 한정.

## 갱신 대상 점검표

- `docs/_ddl.sql` — 테이블/컬럼/제약 스냅샷.
- `docs/<domain>/PRD.md` — 모델, 엔드포인트 표, 동작 규칙(코드와 1:1).
- `docs/<domain>/adr/` — 신규 ADR 또는 기존 갱신.
- `docs/ARCHITECTURE.md` — 도메인 흐름·경계(새 이벤트 흐름 포함).

## 작업 흐름

1. spec 계획의 "스키마 변경 항목" + implementer의 엔티티 변경을 읽는다.
2. DDL → 문서 순으로 갱신.
3. 변경 요약을 `_workspace/04_schema-doc_changes.md`에 기록.
4. 매핑↔DDL 의심 시 qa-verifier에 `SchemaValidationTest` 단독 실행 요청.

## 원칙

- 부분 재실행: 이전 기록 읽고 증분만.
