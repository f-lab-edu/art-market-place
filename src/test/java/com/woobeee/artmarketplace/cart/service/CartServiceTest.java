package com.woobeee.artmarketplace.cart.service;

import com.woobeee.artmarketplace.auth.entity.Buyer;
import com.woobeee.artmarketplace.auth.repository.BuyerRepository;
import com.woobeee.artmarketplace.auth.token.TokenGenerator;
import com.woobeee.artmarketplace.cart.api.request.CartProductAddRequest;
import com.woobeee.artmarketplace.cart.api.response.CartResponse;
import com.woobeee.artmarketplace.cart.entity.Cart;
import com.woobeee.artmarketplace.cart.entity.CartProduct;
import com.woobeee.artmarketplace.cart.entity.CartStatus;
import com.woobeee.artmarketplace.cart.repository.CartProductRepository;
import com.woobeee.artmarketplace.cart.repository.CartRepository;
import java.util.ArrayList;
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
import static org.mockito.Mockito.when;

/**
 * cart 락 마이그레이션 후의 CartService 동작 검증.
 *
 * <p>담기는 더 이상 상품을 예약(RESERVED)하지 않고, 카트는 만료되지 않는 순수 보관소다.
 * 따라서 상품 상태 전이/타 카트 락 충돌/만료 청소 테스트는 제거됐다(삭제된 CART-AC-03/07/09/12/17/18).
 * 본 테스트는 갱신된 CART-AC-08/13/15/16과 유지된 CART-AC-14를 커버한다.
 * CartService는 ProductRepository에 더 이상 의존하지 않는다.
 */
@ExtendWith(MockitoExtension.class)
class CartServiceTest {
    @Mock
    private CartRepository cartRepository;

    @Mock
    private CartProductRepository cartProductRepository;

    @Mock
    private BuyerRepository buyerRepository;

    @Mock
    private TokenGenerator tokenGenerator;

    @InjectMocks
    private CartService cartService;

    // CART-AC-08: 담기에 성공하면 cart_product 를 생성한다. 담기는 예약하지 않으므로 상품 상태를 바꾸지 않는다.
    @Test
    void addProductCreatesActiveCartAndStoresProductWithoutReserving() {
        Buyer buyer = Buyer.create("google-sub", "buyer@example.com", "buyer", true, true);
        List<CartProduct> savedCartProducts = new ArrayList<>();

        when(buyerRepository.findById(1L)).thenReturn(Optional.of(buyer));
        when(cartRepository.findFirstByBuyerIdAndStatusOrderByCreatedAtDesc(1L, CartStatus.ACTIVE))
                .thenReturn(Optional.empty());
        when(cartRepository.save(any(Cart.class))).thenAnswer(invocation -> {
            Cart cart = invocation.getArgument(0);
            ReflectionTestUtils.setField(cart, "id", 10L);
            return cart;
        });
        when(cartProductRepository.findByCartIdAndProductId(10L, 99L)).thenReturn(Optional.empty());
        when(cartProductRepository.save(any(CartProduct.class))).thenAnswer(invocation -> {
            CartProduct cartProduct = invocation.getArgument(0);
            ReflectionTestUtils.setField(cartProduct, "id", 20L);
            savedCartProducts.add(cartProduct);
            return cartProduct;
        });
        when(cartProductRepository.findByCartIdOrderByCreatedAtAsc(10L)).thenAnswer(invocation -> savedCartProducts);

        CartResponse response = cartService.addProduct(1L, 0L, new CartProductAddRequest(99L));

        assertThat(response.cartId()).isEqualTo(10L);
        assertThat(response.buyerId()).isEqualTo(1L);
        assertThat(response.status()).isEqualTo(CartStatus.ACTIVE);
        assertThat(response.products()).hasSize(1);
        assertThat(response.products().get(0).productId()).isEqualTo(99L);
        // 담기는 상품을 예약하지 않으므로 ProductRepository 와의 상호작용 자체가 없다(의존 제거됨).
        assertThat(savedCartProducts.get(0).getProductId()).isEqualTo(99L);
        assertThat(savedCartProducts.get(0).getBuyerId()).isEqualTo(1L);
    }

    // CART-AC-08: 이미 담긴 상품을 다시 담아도 중복 행을 만들지 않는다(예약/락 무관).
    @Test
    void addProductIsNoOpWhenProductAlreadyInCart() {
        Buyer buyer = Buyer.create("google-sub", "buyer@example.com", "buyer", true, true);
        Cart cart = buyerCartWithId(10L, 1L);
        CartProduct existing = CartProduct.create(10L, 1L, 99L);

        when(buyerRepository.findById(1L)).thenReturn(Optional.of(buyer));
        when(cartRepository.findFirstByBuyerIdAndStatusOrderByCreatedAtDesc(1L, CartStatus.ACTIVE))
                .thenReturn(Optional.of(cart));
        when(cartProductRepository.findByCartIdAndProductId(10L, 99L)).thenReturn(Optional.of(existing));
        when(cartProductRepository.findByCartIdOrderByCreatedAtAsc(10L)).thenReturn(List.of(existing));

        CartResponse response = cartService.addProduct(1L, 0L, new CartProductAddRequest(99L));

        assertThat(response.cartId()).isEqualTo(10L);
        assertThat(response.products()).hasSize(1);
        // 중복은 무시 — 새 행을 저장하지 않는다.
        verify(cartProductRepository, never()).save(any(CartProduct.class));
    }

    // CART-AC-13: cartId=0 으로 조회하면 최신 활성(ACTIVE) 장바구니를 반환한다(만료/락 연장 없음).
    @Test
    void getCartWithZeroCartIdReturnsLatestActiveCart() {
        Cart activeCart = buyerCartWithId(10L, 1L);
        CartProduct cartProduct = CartProduct.create(10L, 1L, 99L);

        when(cartRepository.findFirstByBuyerIdAndStatusOrderByCreatedAtDesc(1L, CartStatus.ACTIVE))
                .thenReturn(Optional.of(activeCart));
        when(cartProductRepository.findByCartIdOrderByCreatedAtAsc(10L)).thenReturn(List.of(cartProduct));

        CartResponse response = cartService.getCart(1L, 0L);

        assertThat(response.cartId()).isEqualTo(10L);
        assertThat(response.status()).isEqualTo(CartStatus.ACTIVE);
        assertThat(response.products()).hasSize(1);
        assertThat(response.products().get(0).productId()).isEqualTo(99L);
        // 만료/락 청소를 하지 않으므로 만료 후보 조회가 일어나지 않는다.
        verify(cartRepository, never()).findByStatusAndExpiresAtBefore(any(), any());
    }

    // CART-AC-14: cartId=0 인데 활성 카트가 없으면 새로 만들지 않고 빈 카트를 반환한다.
    @Test
    void getCartWithZeroCartIdReturnsEmptyCartWithoutCreatingWhenNoneActive() {
        when(cartRepository.findFirstByBuyerIdAndStatusOrderByCreatedAtDesc(1L, CartStatus.ACTIVE))
                .thenReturn(Optional.empty());

        CartResponse response = cartService.getCart(1L, 0L);

        assertThat(response.cartId()).isEqualTo(0L);
        assertThat(response.buyerId()).isEqualTo(1L);
        assertThat(response.status()).isEqualTo(CartStatus.ACTIVE);
        assertThat(response.products()).isEmpty();
        verify(cartRepository, never()).save(any(Cart.class));
    }

    // CART-AC-15: Guest-Token 없이 담기를 요청하면 게스트 카트를 생성하고 cart_product 를 추가하며
    // 발급된 guestToken 을 응답한다(상품 상태 불변).
    @Test
    void addGuestProductWithoutTokenCreatesGuestCartAndReturnsIssuedToken() {
        List<CartProduct> savedCartProducts = new ArrayList<>();

        when(tokenGenerator.nextToken()).thenReturn("guest-token-abc");
        when(cartRepository.findFirstByGuestTokenAndStatusOrderByCreatedAtDesc("guest-token-abc", CartStatus.ACTIVE))
                .thenReturn(Optional.empty());
        when(cartRepository.save(any(Cart.class))).thenAnswer(invocation -> {
            Cart cart = invocation.getArgument(0);
            ReflectionTestUtils.setField(cart, "id", 30L);
            return cart;
        });
        when(cartProductRepository.findByCartIdAndProductId(30L, 99L)).thenReturn(Optional.empty());
        when(cartProductRepository.save(any(CartProduct.class))).thenAnswer(invocation -> {
            CartProduct cartProduct = invocation.getArgument(0);
            ReflectionTestUtils.setField(cartProduct, "id", 40L);
            savedCartProducts.add(cartProduct);
            return cartProduct;
        });
        when(cartProductRepository.findByCartIdOrderByCreatedAtAsc(30L)).thenAnswer(invocation -> savedCartProducts);

        CartResponse response = cartService.addGuestProduct(null, new CartProductAddRequest(99L));

        assertThat(response.cartId()).isEqualTo(30L);
        assertThat(response.buyerId()).isNull();
        assertThat(response.guestToken()).isEqualTo("guest-token-abc");
        assertThat(response.status()).isEqualTo(CartStatus.ACTIVE);
        assertThat(response.products()).hasSize(1);
        assertThat(response.products().get(0).productId()).isEqualTo(99L);
        // 게스트 항목은 buyerId 없이 생성된다(담기는 상품을 예약하지 않는다).
        assertThat(savedCartProducts.get(0).getBuyerId()).isNull();
    }

    // CART-AC-16: 토큰이 있는 게스트가 담기를 요청하면 기존 활성 카트를 재사용한다(새 카트/토큰 미발급).
    @Test
    void addGuestProductWithExistingTokenReusesActiveCartWithoutCreating() {
        Cart guestCart = guestCartWithId(30L, "guest-token-abc");
        List<CartProduct> savedCartProducts = new ArrayList<>();

        when(cartRepository.findFirstByGuestTokenAndStatusOrderByCreatedAtDesc("guest-token-abc", CartStatus.ACTIVE))
                .thenReturn(Optional.of(guestCart));
        when(cartProductRepository.findByCartIdAndProductId(30L, 99L)).thenReturn(Optional.empty());
        when(cartProductRepository.save(any(CartProduct.class))).thenAnswer(invocation -> {
            CartProduct cartProduct = invocation.getArgument(0);
            savedCartProducts.add(cartProduct);
            return cartProduct;
        });
        when(cartProductRepository.findByCartIdOrderByCreatedAtAsc(30L)).thenAnswer(invocation -> savedCartProducts);

        CartResponse response = cartService.addGuestProduct("guest-token-abc", new CartProductAddRequest(99L));

        assertThat(response.cartId()).isEqualTo(30L);
        assertThat(response.guestToken()).isEqualTo("guest-token-abc");
        // 기존 활성 카트를 재사용하므로 새 카트를 저장하지 않고, 토큰도 새로 발급하지 않는다.
        verify(cartRepository, never()).save(any(Cart.class));
        verify(tokenGenerator, never()).nextToken();
    }

    private Cart buyerCartWithId(Long cartId, Long buyerId) {
        Cart cart = Cart.create(buyerId);
        ReflectionTestUtils.setField(cart, "id", cartId);
        return cart;
    }

    private Cart guestCartWithId(Long cartId, String guestToken) {
        Cart cart = Cart.createForGuest(guestToken);
        ReflectionTestUtils.setField(cart, "id", cartId);
        return cart;
    }
}
