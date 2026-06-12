# CLAUDE.md

이 문서는 Claude Code가 `art-market-place` 레포지토리에서 작업할 때 따르는 운영 기준이다. 코드 변경 전 제품 의도와 아키텍처를 먼저 파악하고, 변경을 문서·테스트·스키마 검증과 함께 관리하기 위한 진입점이다.

## 프로젝트 개요

- **백엔드**: Spring Boot 4.0.5, Java 25, Maven 단일 모듈 모놀리스 (`com.woobeee.artmarketplace`)
- **프론트엔드**: `front/` 하위 Next.js 14 + React 18 + TypeScript + Tailwind CSS (shadcn/ui, Radix)
- **데이터/인프라**: PostgreSQL, Redis, S3 호환 스토리지(MinIO/S3), Google OAuth, Kafka(로컬 구성)
- **도메인**: `auth`(인증/회원), `product`(상품·이미지), `cart`(장바구니·예약 락), `blog`(게시글/카테고리/댓글/좋아요)

## 문서 읽기 순서

작업 전 관련 도메인 문서를 먼저 확인한다. 문서는 도메인별로 나뉘어 있다.

1. `docs/_global/PRD.md` — 전체 제품 목표와 범위
2. `docs/ARCHITECTURE.md` — 시스템 경계, 모듈, 주요 데이터 흐름
3. `docs/_global/adr/` — 인프라 의사결정(PostgreSQL/Redis/Kafka/MinIO)
4. 작업 도메인의 `docs/<domain>/PRD.md` 와 `docs/<domain>/adr/`
5. `docs/FRONTEND.md`, `docs/DESIGN.md` — 프론트/디자인 기준
6. 관련 코드와 테스트

문서 트리:

```text
docs/
|-- ARCHITECTURE.md          전체 아키텍처와 도메인별 흐름
|-- DESIGN.md / FRONTEND.md  디자인·프론트 규칙
|-- _ddl.sql                 참고용 스키마 스냅샷
|-- _global/PRD.md           전체 제품 요구사항
|-- _global/adr/             인프라 ADR (postgresql, redis, kafka, minio)
|-- _common/adr/             공통 ADR (인증 헤더 전파, ApiResponse/예외 패턴)
|-- auth/    PRD.md + adr/    회원/인증/토큰 (authdevice, token, member)
|-- product/ PRD.md + adr/   상품·이미지 업로드 (imageupload, productstatus)
|-- cart/    PRD.md + adr/   장바구니·예약 락 (usercart)
|-- blog/    PRD.md + adr/   블로그 (postpaging, i18n)
`-- front/   PRD.md          프론트엔드 제품 요구사항 (구현 규칙은 FRONTEND.md)
```

## 백엔드 구조

패키지: `com.woobeee.artmarketplace`

```text
src/main/java/com/woobeee/artmarketplace/
|-- ArtMarketPlaceApplication.java
|-- _common/          공통 필터·설정 (CORS, access token → loginId 헤더 주입, QueryDSL 설정은 레거시·제거 예정)
|-- auth/             회원가입/로그인/Google OAuth/토큰 발급·재발급
|-- product/          상품 목록·등록, 이미지 presigned 업로드, 스토리지 이동 이벤트
|-- cart/             장바구니 추가/삭제, 상품 RESERVED 예약 락(20분 만료)
`-- blog/             게시글/카테고리/댓글/좋아요
```

각 도메인은 `api`(request/response DTO) · `controller` · `service` · `repository` · `entity` 계층으로 구성되고, 도메인별 `exception` advice를 둔다.

### 주요 API 엔드포인트

| 도메인 | 베이스 경로 | 비고 |
| --- | --- | --- |
| auth | `/api/auth` | `signup/buyers`, `signup/sellers`, `login`, `callback-google`, `access-tokens`, `refresh-tokens` |
| product | `/api/products` | 목록 `GET /` (page,size,q,artist,tag), 단건 `GET /{productId}`, 등록, `POST /images`(presigned), `POST /{productId}/images`(복구) |
| cart | `/api/buyers/{buyerId}/carts/{cartId}` | 조회 `GET /`(cartId=0 → 현재 활성 카트), 상품 추가, `DELETE /`(전체 비우기), `DELETE /products/{productId}` |
| blog | `/api/back/posts`, `/api/back/comments`, `/api/back/likes`, `/api/back/categories` | 게시글/댓글/좋아요/카테고리 |

## 핵심 규칙

- **도메인 패키지 경계를 유지**한다: `auth`, `product`, `cart`, `blog`, `_common`. 도메인 간 직접 의존을 늘리지 않는다.
- **쿼리 구현 규칙** (ARCHITECTURE.md 참조):
  - 단순 조회(PK/단일 컬럼 등)는 Spring Data JPA 파생 메서드.
  - 그 외 모든 커스텀 조회(동적 조건·검색·집계·조인/서브쿼리·목록)는 **로우 쿼리(Native SQL, `@Query(nativeQuery=true)`)** 로 작성한다. QueryDSL은 더 이상 사용하지 않으며 기존 fragment는 로우 쿼리로 마이그레이션 대상이다.
  - 로우 쿼리는 **N+1을 해결한 형태로 작성**한다: 조인으로 한 번에 조회하거나 식별자를 모아 배치(IN) 조회로 합치고, 루프 안 단건 조회를 금지한다. 값은 바인딩 파라미터로만 주입한다.
- **엔티티 변경 = 스키마 변경**으로 간주한다. 문서와 마이그레이션 계획을 함께 갱신하고, `SchemaValidationTest`(JPA 매핑 ↔ 실제 PostgreSQL 스키마 검증)가 통과해야 한다.
- 동작이나 구조가 바뀌면 해당 도메인의 `docs/<domain>/*` 문서를 함께 갱신한다.
- **테스트는 PRD의 인수 기준에서 도출한다** (테스트 결정 프로세스):
  - 각 도메인 PRD의 `## 인수 기준 (Acceptance Criteria)` 표가 무엇을 테스트할지의 단일 출처(source of truth)다. 별도 테스트 케이스 문서는 두지 않는다.
  - 동작/API 계약을 바꾸면 **먼저 해당 AC 표를 갱신**하고, 그 AC를 커버하는 테스트를 함께 추가/수정한다.
  - 가능하면 테스트 메서드 이름·주석에 AC ID(예: `CART-AC-07`)를 참조해 PRD ↔ 테스트 추적을 유지한다.
  - 새 기능은 AC를 먼저 적고 테스트로 내려보낸다. AC가 "미작성 — 추가 필요"로 표시된 항목(현재 blog 도메인)은 테스트 백로그다.
- 프론트엔드는 `front/` 내부 규칙과 기존 컴포넌트 체계(shadcn/ui, Radix, Tailwind)를 따른다.

## 빌드 · 실행 · 검증

### 로컬 인프라

PostgreSQL·Redis·Kafka·MinIO는 docker-compose로 띄운다. 기본 포트는 `application.yaml` 기준 PostgreSQL `9432`, Redis `9379`, 서버 `8000`.

```bash
docker compose -f .docker-compose/docker-compose.yml up -d
```

### 기본 검증 명령

스키마 정합성을 강제한 백엔드 테스트와 프론트 빌드:

```bash
./mvnw test -Dspring.jpa.hibernate.ddl-auto=validate -Dspring.jpa.properties.hibernate.hbm2ddl.auto=validate
cd front && npm run build
```

> `application.yaml`의 평소 기본값은 `hbm2ddl.auto=update`다. 검증 실행에서는 위처럼 `validate`로 덮어써서 JPA 매핑과 실제 스키마 불일치를 잡는다.

### 백엔드/프론트 개발 서버

```bash
./mvnw spring-boot:run            # 백엔드 :8000
cd front && npm run dev           # 프론트 (Next.js)
```

### 필요한 환경변수

`application.yaml`이 참조하는 주요 변수(미설정 시 기본값 사용):

- `GOOGLE_CLIENT_SECRET`, `GOOGLE_REDIRECT_URI`
- `S3_ENDPOINT`, `S3_REGION`, `S3_BUCKET`, `S3_ACCESS_KEY`, `S3_SECRET_KEY`
- `TOSS_SECRET_KEY`(토스 결제 시크릿 키; 미설정 시 공개 테스트 키 기본값), `TOSS_BASE_URL`(기본 `https://api.tosspayments.com`)
- 프론트: `NEXT_PUBLIC_TOSS_CLIENT_KEY`(토스 결제위젯 클라이언트 키; 공개 테스트 키)

## 안전 수칙

- 위험 명령(`rm -rf`, `git reset --hard`, `git push --force`, destructive SQL)은 사용자의 명시적 승인 없이 실행하지 않는다.
- 구현/검증 중 테스트·빌드가 실패하면 원인을 요약하고 **수정 지속 / 부분 롤백 / 전체 롤백** 중 어떤 방향으로 갈지 사용자에게 확인한다. 승인 없이 실패한 변경을 임의로 되돌리지 않는다.
- Harness step이 `completed`로 표시되어도 검증 명령이 실패하면 완료로 처리하지 않는다.

## 하네스: 백엔드 기능 구현 (Claude 에이전트 팀)

**목표:** 백엔드 기능을 5인 에이전트 팀으로 구현해 프로젝트 규칙(도메인 경계·네이티브 SQL·AC 기반 테스트·스키마 정합성·문서 동기화)을 자동 준수시킨다.

**트리거:** auth/product/cart/blog 도메인 기능 추가·변경, 엔티티/스키마 변경, AC 테스트, 문서 동기화 작업 요청 시 `amp-backend-feature` 스킬을 사용하라. 단순 질문은 직접 응답 가능.

**변경 이력:**
| 날짜 | 변경 내용 | 대상 | 사유 |
|------|----------|------|------|
| 2026-06-03 | 초기 구성 (5인 팀: spec-author/backend-implementer/test-author/schema-doc-keeper/qa-verifier + 오케스트레이터 amp-backend-feature) | 전체 | cart 비회원 장바구니+병합 구현 착수 |

## Harness 참고 (Codex 유산)

기존 Harness 실행기는 `scripts/execute.py`이며 검증 명령은 `.codex/settings.json`의 `validation.commands`에 정의되어 있다. 실행기 자체 검증:

```bash
.venv/bin/python -m pytest scripts/test_execute.py -q
```
