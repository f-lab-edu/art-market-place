---
name: amp-ac-testing
description: art-market-place 백엔드 테스트를 도메인 PRD의 인수기준(AC)에서 도출해 작성/수정할 때 사용. "테스트 작성", "AC 테스트", "테스트 추가/보강", "커버리지" 요청이나 기능 구현 후 검증 테스트가 필요할 때 반드시 사용. test-author 에이전트 전용.
---

# amp-ac-testing — AC 기반 테스트

도메인 PRD의 `## 인수 기준 (Acceptance Criteria)` 표를 단일 출처로 테스트를 만든다.

## 규칙

- **AC 1개 → 테스트 ≥1개.** 메서드명 또는 주석에 AC ID를 명시해 PRD↔테스트 추적성 유지.
  - 예: `// CART-AC-13` `void addProduct_asGuest_createsCartAndReservesProduct()`
- 검증 대상: 성공 경로 + 경계(404/400/409/410) + 상태 전이(ProductStatus RESERVED↔ACTIVE, CartStatus ACTIVE/EXPIRED/DELETED) + 만료/락 연장.
- 의미 있는 단언: 반환값·엔티티 상태·저장소 상호작용·예외 상태코드를 확인한다. "널 아님"만 확인하지 않는다.
- 기존 테스트 스타일·픽스처·헬퍼를 재사용. 새 프레임워크/패턴 임의 도입 금지.

## 작업 흐름

1. 갱신된 AC 표와 구현 변경 파일을 읽는다.
2. AC ID별로 테스트 메서드를 만든다(서비스 단위 테스트 우선, 필요 시 컨트롤러/통합).
3. AC ID ↔ 테스트 메서드 매핑을 `_workspace/03_test-author_coverage.md`에 표로 기록. 미커버 AC를 명시.

## 원칙

- 구현 미완으로 컴파일 불가면 backend-implementer 완료를 기다린다.
- 테스트가 드러낸 동작 결함은 임의 수정하지 말고 implementer·리더에 보고.
- 부분 재실행: 이전 커버리지 표 읽고 누락 AC만 보강.
