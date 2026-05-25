package com.woobeee.artmarketplace.cart.service;

import com.woobeee.artmarketplace.auth.repository.BuyerRepository;
import com.woobeee.artmarketplace.cart.api.request.CartProductAddRequest;
import com.woobeee.artmarketplace.cart.api.response.CartProductResponse;
import com.woobeee.artmarketplace.cart.api.response.CartResponse;
import com.woobeee.artmarketplace.cart.entity.Cart;
import com.woobeee.artmarketplace.cart.entity.CartProduct;
import com.woobeee.artmarketplace.cart.entity.CartStatus;
import com.woobeee.artmarketplace.cart.repository.CartProductRepository;
import com.woobeee.artmarketplace.cart.repository.CartRepository;
import com.woobeee.artmarketplace.product.entity.Product;
import com.woobeee.artmarketplace.product.entity.ProductStatus;
import com.woobeee.artmarketplace.product.repository.ProductRepository;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@RequiredArgsConstructor
public class CartService {
    private static final Duration CART_LOCK_DURATION = Duration.ofMinutes(20);
    private static final long NEW_CART_ID = 0L;

    private final CartRepository cartRepository;
    private final CartProductRepository cartProductRepository;
    private final BuyerRepository buyerRepository;
    private final ProductRepository productRepository;

    @Transactional
    public CartResponse getCart(Long buyerId, Long cartId) {
        LocalDateTime now = LocalDateTime.now();
        expireOldCarts(now);

        Cart cart = getBuyerCart(buyerId, cartId);
        if (cart.isActiveAt(now)) {
            cart.extendLock(lockUntil(now));
        } else if (cart.getStatus() == CartStatus.ACTIVE) {
            cart.expire();
        }

        return toResponse(cart);
    }

    @Transactional
    public CartResponse addProduct(Long buyerId, Long cartId, CartProductAddRequest request) {
        LocalDateTime now = LocalDateTime.now();
        expireOldCarts(now);
        validateBuyer(buyerId);
        validateActiveProduct(request.productId());

        Cart cart = resolveCartForAdd(buyerId, cartId, lockUntil(now));
        assertProductNotLockedByOtherCart(request.productId(), cart.getId(), now);

        cart.extendLock(lockUntil(now));
        cartProductRepository.findByCartIdAndProductId(cart.getId(), request.productId())
                .orElseGet(() -> cartProductRepository.save(
                        CartProduct.create(cart.getId(), buyerId, request.productId())
                ));

        return toResponse(cart);
    }

    @Transactional
    public CartResponse deleteCart(Long buyerId, Long cartId) {
        Cart cart = getBuyerCart(buyerId, cartId);
        cartProductRepository.deleteByCartId(cart.getId());
        cart.delete();
        return toResponse(cart);
    }

    @Transactional
    public CartResponse deleteProduct(Long buyerId, Long cartId, Long productId) {
        Cart cart = getBuyerCart(buyerId, cartId);
        cartProductRepository.deleteByCartIdAndProductId(cart.getId(), productId);
        return toResponse(cart);
    }

    private void validateBuyer(Long buyerId) {
        buyerRepository.findById(buyerId)
                .filter(buyer -> buyer.isActive())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Buyer not found"));
    }

    private void validateActiveProduct(Long productId) {
        Product product = productRepository.findById(productId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Product not found"));
        if (!product.isActive() || product.getStatus() != ProductStatus.ACTIVE) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Product is not available");
        }
    }

    private Cart getBuyerCart(Long buyerId, Long cartId) {
        return cartRepository.findByIdAndBuyerId(cartId, buyerId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Cart not found"));
    }

    private Cart resolveCartForAdd(Long buyerId, Long cartId, LocalDateTime expiresAt) {
        if (cartId != null && cartId != NEW_CART_ID) {
            Cart cart = getBuyerCart(buyerId, cartId);
            if (cart.getStatus() == CartStatus.DELETED) {
                throw new ResponseStatusException(HttpStatus.GONE, "Cart has been deleted");
            }
            return cart;
        }

        return cartRepository.findFirstByBuyerIdAndStatusOrderByCreatedAtDesc(buyerId, CartStatus.ACTIVE)
                .filter(cart -> cart.isActiveAt(LocalDateTime.now()))
                .orElseGet(() -> cartRepository.save(Cart.create(buyerId, expiresAt)));
    }

    private void assertProductNotLockedByOtherCart(Long productId, Long currentCartId, LocalDateTime now) {
        List<CartProduct> cartProducts = cartProductRepository.findByProductId(productId);
        if (cartProducts.isEmpty()) {
            return;
        }

        Set<Long> otherCartIds = cartProducts.stream()
                .map(CartProduct::getCartId)
                .filter(cartId -> !cartId.equals(currentCartId))
                .collect(Collectors.toSet());
        if (otherCartIds.isEmpty()) {
            return;
        }

        boolean locked = cartRepository
                .findByIdInAndStatusAndExpiresAtAfter(otherCartIds, CartStatus.ACTIVE, now)
                .stream()
                .anyMatch(cart -> !cart.getId().equals(currentCartId));

        if (locked) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Product is locked by another cart");
        }
    }

    private void expireOldCarts(LocalDateTime now) {
        cartRepository.findByStatusAndExpiresAtBefore(CartStatus.ACTIVE, now)
                .forEach(Cart::expire);
    }

    private LocalDateTime lockUntil(LocalDateTime now) {
        return now.plus(CART_LOCK_DURATION);
    }

    private CartResponse toResponse(Cart cart) {
        List<CartProductResponse> products = cartProductRepository.findByCartIdOrderByCreatedAtAsc(cart.getId())
                .stream()
                .map(cartProduct -> new CartProductResponse(
                        cartProduct.getId(),
                        cartProduct.getProductId(),
                        cartProduct.getCreatedAt(),
                        cartProduct.getUpdatedAt()
                ))
                .toList();

        return new CartResponse(
                cart.getId(),
                cart.getBuyerId(),
                cart.getStatus(),
                cart.getExpiresAt(),
                cart.getCreatedAt(),
                cart.getUpdatedAt(),
                products
        );
    }
}
