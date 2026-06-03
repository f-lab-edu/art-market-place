---
name: amp-backend-impl
description: art-market-place Spring Boot 백엔드(엔티티·서비스·컨트롤러·DTO·도메인 이벤트·예외)를 구현/수정할 때 사용. "구현해", "엔티티 추가", "서비스 작성", "컨트롤러 만들어", "이벤트로 연결" 같은 백엔드 코드 작성 요청에 반드시 사용. backend-implementer 에이전트 전용.
---

# amp-backend-impl — 백엔드 구현

`com.woobeee.artmarketplace` 코드를 프로젝트 규칙에 맞춰 작성한다.

## 절대 규칙 (위반 금지)

1. **도메인 경계 유지** — `auth`/`product`/`cart`/`blog`/`_common`. 도메인 간 직접 import를 늘리지 않는다.
   - 불가피한 교차 호출은 **Spring `ApplicationEvent`**로 디커플링(발행 측은 수신 도메인을 import하지 않음) 또는 인터페이스 단방향 의존.
2. **쿼리**:
   - 단순 조회(PK/단일 컬럼)는 Spring Data JPA 파생 메서드.
   - 동적·검색·집계·조인·목록은 **네이티브 SQL** `@Query(nativeQuery=true)`. QueryDSL 신규 금지.
   - N+1 제거: 조인 또는 IN 배치. 루프 안 단건 조회 금지. 값은 바인딩 파라미터로만.
3. **엔티티 변경 = 스키마 변경** — JPA 매핑만 정확히 작성하고, DDL/문서는 schema-doc-keeper에 인계. `SchemaValidationTest`가 통과할 매핑 보장(컬럼명·nullable·length·타입).

## 기존 관용구 (따를 것)

- 엔티티: `@NoArgsConstructor(access=PROTECTED)` + private `@Builder` 생성자 + 정적 팩토리 `create(...)` + 상태 전이 메서드를 엔티티 안에(`reserve()`, `expire()`, `delete()`).
- 컨트롤러: 얇게. 도메인별 `ApiResponse`(success/createSuccess/deleteSuccess) 사용. `@Operation`/`@Tag` 스웨거 주석.
- 서비스: `@Transactional`, 검증 실패는 `ResponseStatusException(HttpStatus.x, msg)` 또는 도메인 `RestControllerAdvice`.
- 생성자 주입 `@RequiredArgsConstructor` + `final` 필드.

## 작업 흐름

1. 계획(`_workspace/01_*`)과 대상 코드를 읽는다.
2. 의존 순서대로 구현(엔티티 → repository → service → controller → event/listener).
3. 스키마 변경 항목을 schema-doc-keeper에 넘긴다.
4. 변경 파일 목록·새 이벤트 계약을 `_workspace/02_implementer_changes.md`에 기록.

## 원칙

- 컴파일 막힘 1회 자체수정 후 막히면 보고하고 대기. 실패 변경 임의 롤백 금지.
- 부분 재실행: 이전 변경 기록 읽고 증분만.
