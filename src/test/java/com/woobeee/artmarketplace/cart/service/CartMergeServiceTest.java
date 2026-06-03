package com.woobeee.artmarketplace.cart.service;

import com.woobeee.artmarketplace.cart.entity.Cart;
import com.woobeee.artmarketplace.cart.entity.CartProduct;
import com.woobeee.artmarketplace.cart.entity.CartStatus;
import com.woobeee.artmarketplace.cart.event.MemberAuthenticatedEvent;
import com.woobeee.artmarketplace.cart.repository.CartProductRepository;
import com.woobeee.artmarketplace.cart.repository.CartRepository;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CartMergeServiceTest {
    @Mock
    private CartRepository cartRepository;

    @Mock
    private CartProductRepository cartProductRepository;

    @InjectMocks
    private CartMergeService cartMergeService;

    // CART-AC-19
    @Test
    void onMemberAuthenticatedIsNoOpWhenGuestCartMissing() {
        when(cartRepository.findFirstByGuestTokenAndStatusOrderByCreatedAtDesc("guest-token-abc", CartStatus.ACTIVE))
                .thenReturn(Optional.empty());

        cartMergeService.onMemberAuthenticated(new MemberAuthenticatedEvent(1L, "guest-token-abc"));

        // 게스트 카트가 없으면 회원 카트 조회/항목 이동/저장이 일어나지 않는다.
        verify(cartRepository, never()).findFirstByBuyerIdAndStatusOrderByCreatedAtDesc(any(), any());
        verify(cartProductRepository, never()).delete(any(CartProduct.class));
    }

    // CART-AC-19
    @Test
    void onMemberAuthenticatedIsNoOpWhenGuestCartIsEmpty() {
        Cart guestCart = guestCartWithId(30L, "guest-token-abc", LocalDateTime.now().plusMinutes(5));

        when(cartRepository.findFirstByGuestTokenAndStatusOrderByCreatedAtDesc("guest-token-abc", CartStatus.ACTIVE))
                .thenReturn(Optional.of(guestCart));
        when(cartProductRepository.findByCartIdOrderByCreatedAtAsc(30L)).thenReturn(List.of());

        cartMergeService.onMemberAuthenticated(new MemberAuthenticatedEvent(1L, "guest-token-abc"));

        // 빈 게스트 카트는 그대로 ACTIVE 로 유지되고 병합이 일어나지 않는다.
        assertThat(guestCart.getStatus()).isEqualTo(CartStatus.ACTIVE);
        assertThat(guestCart.getBuyerId()).isNull();
        verify(cartRepository, never()).findFirstByBuyerIdAndStatusOrderByCreatedAtDesc(any(), any());
        verify(cartProductRepository, never()).delete(any(CartProduct.class));
    }

    // CART-AC-20
    @Test
    void onMemberAuthenticatedReOwnsGuestCartWhenNoMemberActiveCart() {
        Cart guestCart = guestCartWithId(30L, "guest-token-abc", LocalDateTime.now().plusMinutes(5));
        CartProduct guestProduct = guestCartProductWithId(40L, 30L, 99L);

        when(cartRepository.findFirstByGuestTokenAndStatusOrderByCreatedAtDesc("guest-token-abc", CartStatus.ACTIVE))
                .thenReturn(Optional.of(guestCart));
        when(cartProductRepository.findByCartIdOrderByCreatedAtAsc(30L)).thenReturn(List.of(guestProduct));
        when(cartRepository.findFirstByBuyerIdAndStatusOrderByCreatedAtDesc(1L, CartStatus.ACTIVE))
                .thenReturn(Optional.empty());

        cartMergeService.onMemberAuthenticated(new MemberAuthenticatedEvent(1L, "guest-token-abc"));

        // 게스트 카트를 회원이 re-own: buyerId 세팅, guestToken 제거, 상태 유지(ACTIVE).
        assertThat(guestCart.getBuyerId()).isEqualTo(1L);
        assertThat(guestCart.getGuestToken()).isNull();
        assertThat(guestCart.getStatus()).isEqualTo(CartStatus.ACTIVE);
        // 항목도 회원 소유로 갱신(동일 카트 유지).
        assertThat(guestProduct.getBuyerId()).isEqualTo(1L);
        assertThat(guestProduct.getCartId()).isEqualTo(30L);
        // 항목 이동/삭제는 없다.
        verify(cartProductRepository, never()).delete(any(CartProduct.class));
    }

    // CART-AC-21
    @Test
    void onMemberAuthenticatedMovesGuestItemsIntoMemberCartKeepingDuplicatesOnce() {
        LocalDateTime now = LocalDateTime.now();
        Cart guestCart = guestCartWithId(30L, "guest-token-abc", now.plusMinutes(5));
        Cart memberCart = cartWithId(10L, 1L, now.plusMinutes(2));

        // 게스트 항목: 99(회원 카트에 없음 → 이동), 88(회원 카트에 이미 존재 → 게스트 행 삭제로 1개 유지).
        CartProduct guestUnique = guestCartProductWithId(40L, 30L, 99L);
        CartProduct guestDuplicate = guestCartProductWithId(41L, 30L, 88L);
        // 회원 카트 기존 항목: 88.
        CartProduct memberExisting = CartProduct.create(10L, 1L, 88L);
        ReflectionTestUtils.setField(memberExisting, "id", 50L);

        when(cartRepository.findFirstByGuestTokenAndStatusOrderByCreatedAtDesc("guest-token-abc", CartStatus.ACTIVE))
                .thenReturn(Optional.of(guestCart));
        when(cartProductRepository.findByCartIdOrderByCreatedAtAsc(30L))
                .thenReturn(List.of(guestUnique, guestDuplicate));
        when(cartRepository.findFirstByBuyerIdAndStatusOrderByCreatedAtDesc(1L, CartStatus.ACTIVE))
                .thenReturn(Optional.of(memberCart));
        when(cartProductRepository.findByCartIdOrderByCreatedAtAsc(10L)).thenReturn(List.of(memberExisting));

        cartMergeService.onMemberAuthenticated(new MemberAuthenticatedEvent(1L, "guest-token-abc"));

        // 중복되지 않은 항목(99)은 회원 카트로 이동(buyerId/cartId 갱신).
        assertThat(guestUnique.getBuyerId()).isEqualTo(1L);
        assertThat(guestUnique.getCartId()).isEqualTo(10L);
        // 중복 항목(88)은 게스트 행을 삭제해 1개만 유지한다.
        verify(cartProductRepository).delete(guestDuplicate);
        // 게스트 카트는 EXPIRED, 회원 카트 락은 now+20분으로 연장(여전히 ACTIVE).
        assertThat(guestCart.getStatus()).isEqualTo(CartStatus.EXPIRED);
        assertThat(memberCart.getStatus()).isEqualTo(CartStatus.ACTIVE);
        assertThat(memberCart.getExpiresAt()).isAfter(now.plusMinutes(19));
    }

    // CART-AC-22
    // SELLER 경로는 auth.AuthService 가 MemberAuthenticatedEvent 를 발행하지 않으므로 병합 리스너가 호출되지 않는다.
    // 발행 분기(BUYER만 발행)는 auth 도메인 소유이며, 여기서는 병합 측 방어(토큰 부재 시 no-op)를 검증한다.
    // 즉 토큰이 null/blank 로 들어오는 경우(SELLER 미발행과 동치) 어떤 저장소도 건드리지 않는다.
    @Test
    void onMemberAuthenticatedIsNoOpWhenTokenIsBlank() {
        cartMergeService.onMemberAuthenticated(new MemberAuthenticatedEvent(1L, "   "));
        cartMergeService.onMemberAuthenticated(new MemberAuthenticatedEvent(1L, null));

        verifyNoInteractions(cartRepository);
        verifyNoInteractions(cartProductRepository);
    }

    private Cart cartWithId(Long cartId, Long buyerId, LocalDateTime expiresAt) {
        Cart cart = Cart.create(buyerId, expiresAt);
        ReflectionTestUtils.setField(cart, "id", cartId);
        return cart;
    }

    private Cart guestCartWithId(Long cartId, String guestToken, LocalDateTime expiresAt) {
        Cart cart = Cart.createForGuest(guestToken, expiresAt);
        ReflectionTestUtils.setField(cart, "id", cartId);
        return cart;
    }

    private CartProduct guestCartProductWithId(Long id, Long cartId, Long productId) {
        CartProduct cartProduct = CartProduct.createForGuest(cartId, productId);
        ReflectionTestUtils.setField(cartProduct, "id", id);
        return cartProduct;
    }
}
