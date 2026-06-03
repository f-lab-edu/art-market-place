package com.woobeee.artmarketplace.cart.controller;

import com.woobeee.artmarketplace.cart.api.ApiResponse;
import com.woobeee.artmarketplace.cart.api.request.CartProductAddRequest;
import com.woobeee.artmarketplace.cart.api.response.CartResponse;
import com.woobeee.artmarketplace.cart.service.CartService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/guest/carts")
@Tag(name = "Guest Cart Controller", description = "게스트(비회원) 장바구니 컨트롤러")
@RequiredArgsConstructor
public class GuestCartController {
    private static final String GUEST_TOKEN_HEADER = "Guest-Token";

    private final CartService cartService;

    @GetMapping
    @Operation(summary = "게스트 장바구니 조회", description = "Guest-Token 헤더로 게스트 장바구니를 조회하고 활성 장바구니의 상품 락을 20분 연장합니다. 토큰이 없으면 빈 장바구니를 반환합니다.")
    public ApiResponse<CartResponse> getCart(
            @RequestHeader(value = GUEST_TOKEN_HEADER, required = false) String guestToken
    ) {
        CartResponse response = cartService.getGuestCart(guestToken);
        return ApiResponse.success(response, "Cart fetched");
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "게스트 장바구니 상품 추가", description = "상품을 게스트 장바구니에 추가하고 20분간 락 처리합니다. Guest-Token이 없으면 신규 토큰을 발급해 응답 guestToken으로 반환합니다.")
    public ApiResponse<CartResponse> addProduct(
            @RequestHeader(value = GUEST_TOKEN_HEADER, required = false) String guestToken,
            @Valid @RequestBody CartProductAddRequest request
    ) {
        CartResponse response = cartService.addGuestProduct(guestToken, request);
        return ApiResponse.createSuccess(response, "Product added to cart");
    }

    @DeleteMapping
    @Operation(summary = "게스트 장바구니 삭제", description = "게스트 장바구니를 삭제 처리하고 상품 락을 해제합니다.")
    public ApiResponse<CartResponse> deleteCart(
            @RequestHeader(value = GUEST_TOKEN_HEADER, required = false) String guestToken
    ) {
        CartResponse response = cartService.deleteGuestCart(guestToken);
        return ApiResponse.deleteSuccess(response, "Cart deleted");
    }

    @DeleteMapping("/products/{productId}")
    @Operation(summary = "게스트 장바구니 상품 삭제", description = "게스트 장바구니에서 특정 상품을 삭제하고 해당 상품 락을 해제합니다.")
    public ApiResponse<CartResponse> deleteProduct(
            @RequestHeader(value = GUEST_TOKEN_HEADER, required = false) String guestToken,
            @PathVariable Long productId
    ) {
        CartResponse response = cartService.deleteGuestProduct(guestToken, productId);
        return ApiResponse.deleteSuccess(response, "Product removed from cart");
    }
}
