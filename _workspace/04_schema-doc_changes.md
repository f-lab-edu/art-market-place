# 04 — schema-doc-keeper 변경 기록: 주문 C-2 토스 결제 실연동 문서 동기화

- 날짜: 2026-06-12
- 입력: `_workspace/02_implementer_changes.md`(실제 변경), `docs/order/PRD.md`(spec-author 갱신), 실제 코드(TossPaymentClient/RestClient, TossPaymentProperties, application.yaml `payments.toss`).
- **스키마 변경 없음**(DTO/엔티티 무변경) → `docs/_ddl.sql` 미수정. 문서만 동기화.

## 변경 파일

| 파일 | 변경 내용 |
| --- | --- |
| `docs/order/adr/ADR-004-toss.md` | **신규.** 토스 연동 방식(결제위젯+서버 동기 confirm, 웹훅 미사용), 인증(`Basic Base64(secretKey + ":")`), 엔드포인트(`/v1/payments/confirm`, `/v1/payments/{paymentKey}/cancel`), 검증·전이 규칙(만료 410→멱등(PAID면 토스 무호출)→409→사전 금액검증 400→토스 confirm→응답 금액검증 = 금액 3자 일치), 취소(PAID 토스 cancel 먼저, 성공 시에만 REFUNDED), 실패 미전이·부수효과 차단, `TossPaymentClient` 단일 진입점·도메인 경계(ADR-003 연장), 공개 테스트키·`TOSS_SECRET_KEY`/`NEXT_PUBLIC_TOSS_CLIENT_KEY` 설정. 기존 ADR 형식(상태/범위/맥락/결정/근거/트레이드오프/향후과제). |
| `docs/ARCHITECTURE.md` | order 흐름 제목 `C-1 + C-2 토스 연동`으로. 결제 승인(5)·취소(6) 단계를 토스 실호출(`TossPaymentClient.confirm`/`cancel`, 410/멱등/금액 3자/실패 400)로 갱신. 경계 단계(8)에 토스 단일 진입점·`TossPaymentException` 매핑 추가. order 모듈 설명에 `TossPaymentClient`/`TossPaymentProperties`·ADR-004 링크 추가. |
| `docs/front/PRD.md` | 체크아웃 절을 토스 결제위젯 흐름(주문 생성→`requestPayment`→successUrl confirm→완료, failUrl)으로 4단계 갱신. 오류 처리에 410(만료)·400(토스 실패) 추가, ADR-004 링크. 제약 절에 `NEXT_PUBLIC_TOSS_CLIENT_KEY` 추가. |
| `CLAUDE.md` | 환경변수 목록에 `TOSS_SECRET_KEY`·`TOSS_BASE_URL`, 프론트 `NEXT_PUBLIC_TOSS_CLIENT_KEY` 추가. |

## PRD 검증 결과 (수정 없음)

`docs/order/PRD.md`(spec-author 갱신분)는 실제 구현과 일치 — 검증 순서·410/400/409·AC-14~16·25~30 정확. 중복/오류 없어 보정 불필요.

## 후속

- 코드↔문서 1:1 정합 확인 완료. 스키마 무변경이라 `SchemaValidationTest` 영향 없음.
- qa-verifier: C-2 빌드/테스트 + API↔문서↔프론트 경계 교차 검증 진행.
