---
name: amp-spec-and-ac
description: art-market-place에서 확정 설계를 spec 문서 + 도메인 PRD의 인수기준(AC) 표 갱신 + 단계별 구현 계획으로 전개할 때 사용. "spec 작성", "AC 갱신", "인수기준 추가", "구현 계획 세워" 같은 요청이나 백엔드 기능 구현 착수 직전에 반드시 사용. spec-author 에이전트 전용.
---

# amp-spec-and-ac — 명세·인수기준 전개

확정된 설계를 구현 가능한 형태로 내린다. 코드를 쓰기 전 단계다.

## 산출물

1. **설계 문서** `docs/superpowers/specs/YYYY-MM-DD-<topic>-design.md`
   - 목표, 데이터 모델 변경, API, 흐름, 도메인 경계 영향, 테스트 전략, 문서 갱신 목록.
2. **PRD AC 표 갱신** — 영향받는 `docs/<domain>/PRD.md` 의 `## 인수 기준 (Acceptance Criteria)`.
3. **구현 계획** `_workspace/01_spec-author_plan.md`

## AC 작성 규칙 (이 프로젝트의 단일 출처)

- 동작/계약을 바꾸면 **테스트보다 AC를 먼저** 갱신한다. AC 표가 무엇을 테스트할지의 source of truth다.
- AC ID = `<DOMAIN>-AC-<n>` (예: `CART-AC-13`). 도메인 기존 마지막 번호 다음부터 부여.
- 각 행: `| ID | Given–When–Then 한 줄 | 커버 테스트(클래스명) |`.
- 새 기능은 AC를 먼저 적고 테스트로 내려보낸다.

## 구현 계획 형식

```
## 변경 파일 목록 (도메인·파일 단위)
## 도메인 경계 영향 (새 의존? 이벤트/인터페이스로 단방향 유지 방법)
## 스키마 변경 항목 (schema-doc-keeper 인계용: 컬럼/제약/nullable/DDL/문서)
## 구현 순서 (의존 순서) + 각 단계 완료 판정 기준
## 신규 AC ID 목록
```

## 원칙

- 설계에 없는 기능 추가 금지(YAGNI). 모호하면 리더에 질문.
- 기존 코드 관용구·패턴을 계획에 반영(엔티티 정적 팩토리, ApiResponse, advice, 네이티브 SQL).
- 부분 재실행: 이전 `_workspace/01_*`가 있으면 읽고 증분만.
