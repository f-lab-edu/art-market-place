package com.woobeee.artmarketplace.cart.service;

import com.woobeee.artmarketplace.auth.repository.BuyerRepository;
import com.woobeee.artmarketplace.auth.token.TokenGenerator;
import com.woobeee.artmarketplace.cart.api.request.CartProductAddRequest;
import com.woobeee.artmarketplace.cart.api.response.CartProductResponse;
import com.woobeee.artmarketplace.cart.api.response.CartResponse;
import com.woobeee.artmarketplace.cart.entity.Cart;
import com.woobeee.artmarketplace.cart.entity.CartProduct;
import com.woobeee.artmarketplace.cart.entity.CartStatus;
import com.woobeee.artmarketplace.cart.repository.CartProductRepository;
import com.woobeee.artmarketplace.cart.repository.CartRepository;
import com.woobeee.artmarketplace.cart.service.CartOwner.BuyerOwner;
import com.woobeee.artmarketplace.cart.service.CartOwner.GuestOwner;
import com.woobeee.artmarketplace.product.entity.Product;
import com.woobeee.artmarketplace.product.entity.ProductStatus;
import com.woobeee.artmarketplace.product.repository.ProductRepository;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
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
    private final TokenGenerator tokenGenerator;

    // ----------------------------------------------------------------------
    // 회원 라우트 (기존 동작 유지) — BuyerOwner로 매핑
    // ----------------------------------------------------------------------

    @Transactional
    public CartResponse getCart(Long buyerId, Long cartId) {
        return getCart(new BuyerOwner(buyerId), cartId);
    }

    @Transactional
    public CartResponse addProduct(Long buyerId, Long cartId, CartProductAddRequest request) {
        validateBuyer(buyerId);
        return addProduct(new BuyerOwner(buyerId), cartId, request);
    }

    @Transactional
    public CartResponse deleteCart(Long buyerId, Long cartId) {
        return deleteCart(new BuyerOwner(buyerId), cartId);
    }

    @Transactional
    public CartResponse deleteProduct(Long buyerId, Long cartId, Long productId) {
        return deleteProduct(new BuyerOwner(buyerId), cartId, productId);
    }

    // ----------------------------------------------------------------------
    // 게스트 라우트 — GuestOwner로 매핑. 토큰이 없으면 신규 발급.
    // ----------------------------------------------------------------------

    @Transactional
    public CartResponse getGuestCart(String guestToken) {
        if (!hasText(guestToken)) {
            LocalDateTime now = LocalDateTime.now();
            return emptyGuestCartResponse(null, now);
        }
        return getCart(new GuestOwner(guestToken), NEW_CART_ID);
    }

    @Transactional
    public CartResponse addGuestProduct(String guestToken, CartProductAddRequest request) {
        String token = hasText(guestToken) ? guestToken : tokenGenerator.nextToken();
        return addProduct(new GuestOwner(token), NEW_CART_ID, request);
    }

    @Transactional
    public CartResponse deleteGuestCart(String guestToken) {
        if (!hasText(guestToken)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Cart not found");
        }
        return deleteCart(new GuestOwner(guestToken), NEW_CART_ID);
    }

    @Transactional
    public CartResponse deleteGuestProduct(String guestToken, Long productId) {
        if (!hasText(guestToken)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Cart not found");
        }
        return deleteProduct(new GuestOwner(guestToken), NEW_CART_ID, productId);
    }

    // ----------------------------------------------------------------------
    // 소유자 기준 핵심 메서드
    // ----------------------------------------------------------------------

    private CartResponse getCart(CartOwner owner, Long cartId) {
        LocalDateTime now = LocalDateTime.now();
        expireOldCarts(now);

        if (cartId != null && cartId == NEW_CART_ID) {
            return resolveActiveCartForRead(owner, now);
        }

        Cart cart = getOwnerCart(owner, cartId);
        if (cart.isActiveAt(now)) {
            cart.extendLock(lockUntil(now));
        } else if (cart.getStatus() == CartStatus.ACTIVE) {
            cart.expire();
        }

        return toResponse(cart);
    }

    private CartResponse addProduct(CartOwner owner, Long cartId, CartProductAddRequest request) {
        LocalDateTime now = LocalDateTime.now();
        expireOldCarts(now);

        Cart cart = resolveCartForAdd(owner, cartId, lockUntil(now));
        Product product = getProduct(request.productId());
        Optional<CartProduct> existingCartProduct =
                cartProductRepository.findByCartIdAndProductId(cart.getId(), request.productId());

        cart.extendLock(lockUntil(now));
        if (existingCartProduct.isEmpty()) {
            validateProductAvailable(product);
            assertProductNotLockedByOtherCart(request.productId(), cart.getId(), now);
            product.reserve();
            cartProductRepository.save(newCartProduct(owner, cart.getId(), request.productId()));
        } else if (product.getStatus() == ProductStatus.ACTIVE) {
            product.reserve();
        }

        return toResponse(cart);
    }

    private CartResponse deleteCart(CartOwner owner, Long cartId) {
        Cart cart = getOwnerCart(owner, cartId);
        List<CartProduct> cartProducts = cartProductRepository.findByCartIdOrderByCreatedAtAsc(cart.getId());
        releaseProductReservations(cartProducts);
        cartProductRepository.deleteByCartId(cart.getId());
        cart.delete();
        return toResponse(cart);
    }

    private CartResponse deleteProduct(CartOwner owner, Long cartId, Long productId) {
        Cart cart = getOwnerCart(owner, cartId);
        cartProductRepository.findByCartIdAndProductId(cart.getId(), productId)
                .ifPresent(cartProduct -> releaseProductReservations(List.of(cartProduct)));
        cartProductRepository.deleteByCartIdAndProductId(cart.getId(), productId);
        return toResponse(cart);
    }

    private CartResponse resolveActiveCartForRead(CartOwner owner, LocalDateTime now) {
        return findActiveCart(owner)
                .filter(cart -> cart.isActiveAt(now))
                .map(cart -> {
                    cart.extendLock(lockUntil(now));
                    return toResponse(cart);
                })
                .orElseGet(() -> emptyCartResponse(owner, now));
    }

    private Cart resolveCartForAdd(CartOwner owner, Long cartId, LocalDateTime expiresAt) {
        if (cartId != null && cartId != NEW_CART_ID) {
            Cart cart = getOwnerCart(owner, cartId);
            if (cart.getStatus() == CartStatus.DELETED) {
                throw new ResponseStatusException(HttpStatus.GONE, "Cart has been deleted");
            }
            return cart;
        }

        return findActiveCart(owner)
                .filter(cart -> cart.isActiveAt(LocalDateTime.now()))
                .orElseGet(() -> cartRepository.save(newCart(owner, expiresAt)));
    }

    private Cart getOwnerCart(CartOwner owner, Long cartId) {
        Optional<Cart> cart = switch (owner) {
            case BuyerOwner buyerOwner -> {
                if (cartId == null || cartId == NEW_CART_ID) {
                    yield findActiveCart(owner);
                }
                yield cartRepository.findByIdAndBuyerId(cartId, buyerOwner.buyerId());
            }
            // 게스트는 cartId 라우트가 없으므로 토큰 기준 활성 카트를 사용한다.
            case GuestOwner ignored -> findActiveCart(owner);
        };

        return cart.orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Cart not found"));
    }

    private Optional<Cart> findActiveCart(CartOwner owner) {
        return switch (owner) {
            case BuyerOwner buyerOwner ->
                    cartRepository.findFirstByBuyerIdAndStatusOrderByCreatedAtDesc(buyerOwner.buyerId(), CartStatus.ACTIVE);
            case GuestOwner guestOwner ->
                    cartRepository.findFirstByGuestTokenAndStatusOrderByCreatedAtDesc(guestOwner.token(), CartStatus.ACTIVE);
        };
    }

    private Cart newCart(CartOwner owner, LocalDateTime expiresAt) {
        return switch (owner) {
            case BuyerOwner buyerOwner -> Cart.create(buyerOwner.buyerId(), expiresAt);
            case GuestOwner guestOwner -> Cart.createForGuest(guestOwner.token(), expiresAt);
        };
    }

    private CartProduct newCartProduct(CartOwner owner, Long cartId, Long productId) {
        return switch (owner) {
            case BuyerOwner buyerOwner -> CartProduct.create(cartId, buyerOwner.buyerId(), productId);
            case GuestOwner ignored -> CartProduct.createForGuest(cartId, productId);
        };
    }

    private CartResponse emptyCartResponse(CartOwner owner, LocalDateTime now) {
        return switch (owner) {
            case BuyerOwner buyerOwner -> new CartResponse(
                    NEW_CART_ID,
                    buyerOwner.buyerId(),
                    null,
                    CartStatus.ACTIVE,
                    lockUntil(now),
                    now,
                    now,
                    List.of()
            );
            case GuestOwner guestOwner -> emptyGuestCartResponse(guestOwner.token(), now);
        };
    }

    private CartResponse emptyGuestCartResponse(String guestToken, LocalDateTime now) {
        return new CartResponse(
                NEW_CART_ID,
                null,
                guestToken,
                CartStatus.ACTIVE,
                lockUntil(now),
                now,
                now,
                List.of()
        );
    }

    private void validateBuyer(Long buyerId) {
        buyerRepository.findById(buyerId)
                .filter(buyer -> buyer.isActive())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Buyer not found"));
    }

    private Product getProduct(Long productId) {
        return productRepository.findById(productId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Product not found"));
    }

    private void validateProductAvailable(Product product) {
        if (!product.isAvailableForCart()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Product is not available");
        }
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
        List<Cart> expiredCarts = cartRepository.findByStatusAndExpiresAtBefore(CartStatus.ACTIVE, now);
        if (expiredCarts.isEmpty()) {
            return;
        }

        List<Long> expiredCartIds = expiredCarts.stream()
                .map(Cart::getId)
                .toList();
        releaseProductReservations(cartProductRepository.findByCartIdIn(expiredCartIds));
        expiredCarts.forEach(Cart::expire);
    }

    private void releaseProductReservations(Collection<CartProduct> cartProducts) {
        List<Long> productIds = cartProducts.stream()
                .map(CartProduct::getProductId)
                .distinct()
                .toList();
        if (productIds.isEmpty()) {
            return;
        }

        productRepository.findAllById(productIds)
                .forEach(Product::releaseReservation);
    }

    private LocalDateTime lockUntil(LocalDateTime now) {
        return now.plus(CART_LOCK_DURATION);
    }

    private boolean hasText(String value) {
        return value != null && !value.isBlank();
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
                cart.getGuestToken(),
                cart.getStatus(),
                cart.getExpiresAt(),
                cart.getCreatedAt(),
                cart.getUpdatedAt(),
                products
        );
    }
}
