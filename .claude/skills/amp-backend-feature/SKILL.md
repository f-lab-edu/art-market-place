---
name: amp-backend-feature
description: art-market-place 백엔드 기능을 5인 에이전트 팀으로 구현/확장/수정할 때 사용하는 오케스트레이터. 도메인(auth/product/cart/blog) 기능 추가·변경, 엔티티/스키마 변경, AC 기반 테스트, 문서 동기화를 파이프라인으로 조율한다. "기능 구현", "백엔드 작업", "이 기능 추가/수정", "다시 실행", "재실행", "이전 결과 기반 보완", "<도메인>의 일부만 다시" 같은 요청에 반드시 사용. 단순 질문은 직접 응답 가능.
---

# amp-backend-feature — 백엔드 기능 구현 오케스트레이터

art-market-place 백엔드 기능을 5인 팀으로 구현한다. **실행 모드: 에이전트 팀** (파이프라인 + 생성-검증).

## 팀 구성

| 에이전트 | 타입 | 스킬 |
|---|---|---|
| spec-author | (정의 파일) | amp-spec-and-ac |
| backend-implementer | (정의 파일) | amp-backend-impl |
| test-author | (정의 파일) | amp-ac-testing |
| schema-doc-keeper | (정의 파일) | amp-schema-docs |
| qa-verifier | general-purpose | amp-verify |

모든 Agent/팀원 호출에 `model: "opus"`.

## Phase 0: 컨텍스트 확인 (초기 / 후속 / 부분 재실행 판별)

1. `_workspace/` 존재 여부 확인.
   - 미존재 → **초기 실행**.
   - 존재 + 사용자가 부분 수정 요청 → **부분 재실행** (해당 에이전트만 재호출, 나머지 산출물 재사용).
   - 존재 + 새 기능/입력 → **새 실행** (`_workspace/`를 `_workspace_prev/`로 이동 후 초기 실행).
2. 기존 하네스 drift 점검: `.claude/agents/`·`.claude/skills/`가 이 오케스트레이터 구성과 일치하는지 확인.

## Phase 1: 준비

- 확정 설계/요구를 `_workspace/00_design.md`에 저장.
- `TeamCreate`로 팀 구성, `TaskCreate`로 작업 등록(의존 관계 포함).

## Phase 2: 파이프라인 실행

```
spec-author ─▶ (계획 + AC 갱신)
   │
   ├─▶ backend-implementer ──▶ schema-doc-keeper (스키마/문서)
   │            │
   │            └─(변경 파일)─▶ test-author (AC 테스트)
   │
   └─▶ qa-verifier: 각 모듈 완성 직후 점진 검증 (엔티티→서비스→컨트롤러→이벤트)
                       │
                       └─ 실패 시 담당 에이전트에 수정 요청 → 재검증
```

- **순서:** spec-author 완료 후 backend-implementer 착수. implementer가 엔티티를 끝내면 즉시 schema-doc-keeper(스키마)와 qa-verifier(엔티티 단위 검증) 병행. 서비스/컨트롤러/이벤트가 나올 때마다 test-author·qa-verifier가 증분 진행.
- **게이트:** qa-verifier의 최종 검증(`mvnw test ...validate` + `front build`) PASS 전에는 완료로 보지 않는다.

## 데이터 전달 프로토콜

- **태스크 기반**(TaskCreate/Update): 진행·의존 추적.
- **파일 기반**(`_workspace/`): 산출물.
  - `00_design.md` (설계), `01_spec-author_plan.md`, `02_implementer_changes.md`, `03_test-author_coverage.md`, `04_schema-doc_changes.md`, `05_qa_report.md`.
- **메시지 기반**(SendMessage): 이벤트 계약 공유, 검증 실패 피드백, 실시간 조율.
- 최종 산출물(코드·문서)은 정규 경로에 출력. `_workspace/`는 보존(감사 추적).

## 에러 핸들링

- 검증/빌드 실패: 담당 에이전트 1회 재시도. 재실패 시 결과 없이 진행하지 않고 리더가 **수정 지속 / 부분 롤백 / 전체 롤백**을 사용자에게 확인. 승인 없이 실패 변경 임의 롤백 금지.
- 상충 정보는 삭제하지 않고 출처 병기.
- 도메인 경계 위반(직접 import 증가)이 감지되면 implementer에 이벤트/인터페이스 디커플링으로 재작업 요청.

## 안전 수칙

- 위험 명령(`rm -rf`, `git reset --hard`, `git push --force`, destructive SQL)은 사용자 명시 승인 없이 실행 금지.

## 테스트 시나리오

- **정상 흐름:** "cart 비회원 장바구니 + 로그인 시 회원 병합 구현" → spec-author가 CART-AC-13.. 부여·계획 → implementer가 Cart.buyerId nullable+guestToken, CartOwner 추상화, 게스트 컨트롤러, auth→cart ApplicationEvent 병합 구현 → schema-doc-keeper가 `_ddl.sql`·PRD·ADR-002·ARCHITECTURE 갱신 → test-author가 AC 테스트 → qa-verifier가 `mvnw test ...validate`+`front build` PASS 확인.
- **에러 흐름:** `SchemaValidationTest`가 nullable 불일치로 FAIL → qa-verifier가 로그 인용·schema-doc-keeper/implementer에 수정 요청 → DDL/매핑 정렬 후 재검증 → 그래도 실패면 리더가 롤백 방향을 사용자에 확인.

## 후속 작업

- 부분 수정 요청("게스트 만료만 다시", "ADR만 보강")은 Phase 0에서 부분 재실행으로 분기, 해당 에이전트만 재호출.
- 변경 후 CLAUDE.md 하네스 변경 이력 테이블을 갱신한다.
