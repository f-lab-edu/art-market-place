package com.woobeee.artmarketplace.order.controller;

import com.woobeee.artmarketplace.order.api.ApiResponse;
import com.woobeee.artmarketplace.order.api.request.CreateOrderRequest;
import com.woobeee.artmarketplace.order.api.request.DirectOrderRequest;
import com.woobeee.artmarketplace.order.api.request.PaymentConfirmRequest;
import com.woobeee.artmarketplace.order.api.response.OrderResponse;
import com.woobeee.artmarketplace.order.service.OrderService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/buyers/{buyerId}/orders")
@Tag(name = "Order Controller", description = "구매자 주문 컨트롤러")
@RequiredArgsConstructor
public class OrderController {
    private final OrderService orderService;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "장바구니 주문 생성", description = "현재 활성 장바구니 항목으로 주문을 생성하고, 성공 시 장바구니를 비웁니다. 상품은 20분간 예약됩니다.")
    public ApiResponse<OrderResponse> createFromCart(
            @PathVariable Long buyerId,
            @Valid @RequestBody CreateOrderRequest request
    ) {
        OrderResponse response = orderService.createFromCart(buyerId, request);
        return ApiResponse.createSuccess(response, "Order created");
    }

    @PostMapping("/direct")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "바로 주문 생성", description = "단일 상품을 즉시 주문합니다. 상품은 20분간 예약됩니다.")
    public ApiResponse<OrderResponse> createDirect(
            @PathVariable Long buyerId,
            @Valid @RequestBody DirectOrderRequest request
    ) {
        OrderResponse response = orderService.createDirect(buyerId, request);
        return ApiResponse.createSuccess(response, "Order created");
    }

    @PostMapping("/{orderId}/payments/confirm")
    @Operation(summary = "결제 승인", description = "금액 일치·예약 만료·멱등성을 검증한 뒤 주문을 결제 완료(PAID)로 전이하고 상품을 SOLD_OUT 처리합니다.")
    public ApiResponse<OrderResponse> confirmPayment(
            @PathVariable Long buyerId,
            @PathVariable Long orderId,
            @Valid @RequestBody PaymentConfirmRequest request
    ) {
        OrderResponse response = orderService.confirmPayment(buyerId, orderId, request);
        return ApiResponse.success(response, "Payment confirmed");
    }

    @GetMapping
    @Operation(summary = "주문 목록 조회", description = "구매자의 주문을 최신순으로 조회합니다(항목 포함).")
    public ApiResponse<List<OrderResponse>> list(@PathVariable Long buyerId) {
        List<OrderResponse> response = orderService.list(buyerId);
        return ApiResponse.success(response, "Orders fetched");
    }

    @GetMapping("/{orderId}")
    @Operation(summary = "주문 상세 조회", description = "단건 주문을 조회합니다. 만료된 PENDING 주문은 조회 시점에 EXPIRED로 반영됩니다.")
    public ApiResponse<OrderResponse> get(
            @PathVariable Long buyerId,
            @PathVariable Long orderId
    ) {
        OrderResponse response = orderService.get(buyerId, orderId);
        return ApiResponse.success(response, "Order fetched");
    }

    @PostMapping("/{orderId}/cancel")
    @Operation(summary = "주문 취소", description = "PENDING 주문은 CANCELED(예약 해제), PAID 주문은 REFUNDED(상품 ACTIVE 복구) 처리합니다.")
    public ApiResponse<OrderResponse> cancel(
            @PathVariable Long buyerId,
            @PathVariable Long orderId
    ) {
        OrderResponse response = orderService.cancel(buyerId, orderId);
        return ApiResponse.success(response, "Order canceled");
    }
}
