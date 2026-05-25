package com.woobeee.artmarketplace.cart.service;

import com.woobeee.artmarketplace.auth.entity.Buyer;
import com.woobeee.artmarketplace.auth.repository.BuyerRepository;
import com.woobeee.artmarketplace.cart.api.request.CartProductAddRequest;
import com.woobeee.artmarketplace.cart.api.response.CartResponse;
import com.woobeee.artmarketplace.cart.entity.Cart;
import com.woobeee.artmarketplace.cart.entity.CartProduct;
import com.woobeee.artmarketplace.cart.entity.CartStatus;
import com.woobeee.artmarketplace.cart.repository.CartProductRepository;
import com.woobeee.artmarketplace.cart.repository.CartRepository;
import com.woobeee.artmarketplace.product.entity.Product;
import com.woobeee.artmarketplace.product.entity.ProductStatus;
import com.woobeee.artmarketplace.product.repository.ProductRepository;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CartServiceTest {
    @Mock
    private CartRepository cartRepository;

    @Mock
    private CartProductRepository cartProductRepository;

    @Mock
    private BuyerRepository buyerRepository;

    @Mock
    private ProductRepository productRepository;

    @InjectMocks
    private CartService cartService;

    @Test
    void addProductCreatesActiveCartAndLocksProductForBuyer() {
        Buyer buyer = Buyer.create("google-sub", "buyer@example.com", "buyer", true, true);
        Product product = activeProduct(99L);
        List<CartProduct> savedCartProducts = new ArrayList<>();

        when(cartRepository.findByStatusAndExpiresAtBefore(any(), any())).thenReturn(List.of());
        when(buyerRepository.findById(1L)).thenReturn(Optional.of(buyer));
        when(productRepository.findById(99L)).thenReturn(Optional.of(product));
        when(cartRepository.findFirstByBuyerIdAndStatusOrderByCreatedAtDesc(1L, CartStatus.ACTIVE))
                .thenReturn(Optional.empty());
        when(cartRepository.save(any(Cart.class))).thenAnswer(invocation -> {
            Cart cart = invocation.getArgument(0);
            ReflectionTestUtils.setField(cart, "id", 10L);
            return cart;
        });
        when(cartProductRepository.findByProductId(99L)).thenReturn(List.of());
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
        assertThat(response.expiresAt()).isAfter(LocalDateTime.now().plusMinutes(19));
        assertThat(response.products()).hasSize(1);
        assertThat(response.products().get(0).productId()).isEqualTo(99L);
        assertThat(product.getStatus()).isEqualTo(ProductStatus.RESERVED);
    }

    @Test
    void addProductFailsWhenProductIsLockedByAnotherActiveCart() {
        Buyer buyer = Buyer.create("google-sub", "buyer@example.com", "buyer", true, true);
        Product product = activeProduct(99L);
        Cart cart = cartWithId(10L, 1L, LocalDateTime.now().plusMinutes(20));
        Cart otherCart = cartWithId(11L, 2L, LocalDateTime.now().plusMinutes(20));
        CartProduct lockedProduct = CartProduct.create(11L, 2L, 99L);

        when(cartRepository.findByStatusAndExpiresAtBefore(any(), any())).thenReturn(List.of());
        when(buyerRepository.findById(1L)).thenReturn(Optional.of(buyer));
        when(productRepository.findById(99L)).thenReturn(Optional.of(product));
        when(cartRepository.findByIdAndBuyerId(10L, 1L)).thenReturn(Optional.of(cart));
        when(cartProductRepository.findByProductId(99L)).thenReturn(List.of(lockedProduct));
        when(cartRepository.findByIdInAndStatusAndExpiresAtAfter(any(), any(), any()))
                .thenReturn(List.of(otherCart));

        assertThatThrownBy(() -> cartService.addProduct(1L, 10L, new CartProductAddRequest(99L)))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("409 CONFLICT")
                .hasMessageContaining("Product is locked by another cart");
    }

    @Test
    void deleteProductReleasesReservedProduct() {
        Product product = activeProduct(99L);
        product.reserve();
        Cart cart = cartWithId(10L, 1L, LocalDateTime.now().plusMinutes(20));
        CartProduct cartProduct = CartProduct.create(10L, 1L, 99L);

        when(cartRepository.findByIdAndBuyerId(10L, 1L)).thenReturn(Optional.of(cart));
        when(cartProductRepository.findByCartIdAndProductId(10L, 99L)).thenReturn(Optional.of(cartProduct));
        when(productRepository.findAllById(List.of(99L))).thenReturn(List.of(product));
        when(cartProductRepository.findByCartIdOrderByCreatedAtAsc(10L)).thenReturn(List.of());

        CartResponse response = cartService.deleteProduct(1L, 10L, 99L);

        assertThat(response.cartId()).isEqualTo(10L);
        assertThat(product.getStatus()).isEqualTo(ProductStatus.ACTIVE);
        verify(cartProductRepository).deleteByCartIdAndProductId(10L, 99L);
    }

    @Test
    void getCartExpiresOldCartAndReleasesReservedProducts() {
        Product product = activeProduct(99L);
        product.reserve();
        Cart expiredCart = cartWithId(10L, 1L, LocalDateTime.now().minusMinutes(1));
        CartProduct cartProduct = CartProduct.create(10L, 1L, 99L);

        when(cartRepository.findByStatusAndExpiresAtBefore(any(), any())).thenReturn(List.of(expiredCart));
        when(cartProductRepository.findByCartIdIn(List.of(10L))).thenReturn(List.of(cartProduct));
        when(productRepository.findAllById(List.of(99L))).thenReturn(List.of(product));
        when(cartRepository.findByIdAndBuyerId(10L, 1L)).thenReturn(Optional.of(expiredCart));
        when(cartProductRepository.findByCartIdOrderByCreatedAtAsc(10L)).thenReturn(List.of(cartProduct));

        CartResponse response = cartService.getCart(1L, 10L);

        assertThat(response.status()).isEqualTo(CartStatus.EXPIRED);
        assertThat(product.getStatus()).isEqualTo(ProductStatus.ACTIVE);
    }

    private Product activeProduct(Long productId) {
        Product product = Product.create(
                7L,
                "Blue Garden",
                "A calm blue garden painting.",
                "120cm",
                "80cm",
                "rectangle",
                "canvas",
                new BigDecimal("150000.00")
        );
        ReflectionTestUtils.setField(product, "id", productId);
        product.activate();
        return product;
    }

    private Cart cartWithId(Long cartId, Long buyerId, LocalDateTime expiresAt) {
        Cart cart = Cart.create(buyerId, expiresAt);
        ReflectionTestUtils.setField(cart, "id", cartId);
        return cart;
    }
}
