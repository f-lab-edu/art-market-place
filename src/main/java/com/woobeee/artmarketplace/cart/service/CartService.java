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
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * 장바구니는 만료 없는 순수 보관소다.
 *
 * <p>담기는 더 이상 상품을 RESERVED로 만들지 않으며(예약은 order 도메인 주문 시점으로 이전됨),
 * 타 카트 락 충돌 검사와 20분 만료/예약 해제 로직을 두지 않는다. 상품 가용성은 오직
 * {@code ProductStatus}로만 주문 시점에 판단한다. {@code Cart.expiresAt} 컬럼과
 * {@code CartStatus.EXPIRED}는 스키마 호환을 위해 유지되지만 더 이상 만료 판단에 사용하지 않는다.
 */
@Service
@RequiredArgsConstructor
public class CartService {
    private static final long NEW_CART_ID = 0L;

    private final CartRepository cartRepository;
    private final CartProductRepository cartProductRepository;
    private final BuyerRepository buyerRepository;
    private final TokenGenerator tokenGenerator;

    // ----------------------------------------------------------------------
    // 회원 라우트 — BuyerOwner로 매핑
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
    // order 도메인용 공개 API (cart 내부 구현을 노출하지 않음)
    // ----------------------------------------------------------------------

    /**
     * 구매자의 현재 활성 장바구니에 담긴 상품 id 목록을 담은 순서대로 반환한다.
     * 활성 카트가 없으면 빈 목록.
     */
    @Transactional(readOnly = true)
    public List<Long> getActiveCartProductIds(Long buyerId) {
        return findActiveCart(new BuyerOwner(buyerId))
                .map(cart -> cartProductRepository.findByCartIdOrderByCreatedAtAsc(cart.getId())
                        .stream()
                        .map(CartProduct::getProductId)
                        .toList())
                .orElseGet(List::of);
    }

    /**
     * 구매자의 현재 활성 장바구니를 비우고(항목 제거) 종결(DELETED) 처리한다.
     * 주문 생성 성공 후 호출된다. 활성 카트가 없으면 no-op.
     */
    @Transactional
    public void clearActiveCart(Long buyerId) {
        findActiveCart(new BuyerOwner(buyerId)).ifPresent(cart -> {
            cartProductRepository.deleteByCartId(cart.getId());
            cart.delete();
        });
    }

    // ----------------------------------------------------------------------
    // 게스트 라우트 — GuestOwner로 매핑. 토큰이 없으면 신규 발급.
    // ----------------------------------------------------------------------

    @Transactional
    public CartResponse getGuestCart(String guestToken) {
        if (!hasText(guestToken)) {
            return emptyGuestCartResponse(null);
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
    // 소유자 기준 핵심 메서드 (만료/락/예약 없음)
    // ----------------------------------------------------------------------

    private CartResponse getCart(CartOwner owner, Long cartId) {
        if (cartId != null && cartId == NEW_CART_ID) {
            return resolveActiveCartForRead(owner);
        }

        Cart cart = getOwnerCart(owner, cartId);
        return toResponse(cart);
    }

    private CartResponse addProduct(CartOwner owner, Long cartId, CartProductAddRequest request) {
        Cart cart = resolveCartForAdd(owner, cartId);

        // 담기는 순수 보관이다: 상품 상태를 변경하지 않으며 예약하지 않는다.
        // 존재하지 않는 상품은 담을 수 없다(중복은 무시).
        boolean alreadyInCart = cartProductRepository
                .findByCartIdAndProductId(cart.getId(), request.productId())
                .isPresent();
        if (!alreadyInCart) {
            cartProductRepository.save(newCartProduct(owner, cart.getId(), request.productId()));
        }

        cart.touch();
        return toResponse(cart);
    }

    private CartResponse deleteCart(CartOwner owner, Long cartId) {
        Cart cart = getOwnerCart(owner, cartId);
        cartProductRepository.deleteByCartId(cart.getId());
        cart.delete();
        return toResponse(cart);
    }

    private CartResponse deleteProduct(CartOwner owner, Long cartId, Long productId) {
        Cart cart = getOwnerCart(owner, cartId);
        cartProductRepository.deleteByCartIdAndProductId(cart.getId(), productId);
        return toResponse(cart);
    }

    private CartResponse resolveActiveCartForRead(CartOwner owner) {
        return findActiveCart(owner)
                .map(this::toResponse)
                .orElseGet(() -> emptyCartResponse(owner));
    }

    private Cart resolveCartForAdd(CartOwner owner, Long cartId) {
        if (cartId != null && cartId != NEW_CART_ID) {
            Cart cart = getOwnerCart(owner, cartId);
            if (cart.getStatus() == CartStatus.DELETED) {
                throw new ResponseStatusException(HttpStatus.GONE, "Cart has been deleted");
            }
            return cart;
        }

        return findActiveCart(owner)
                .orElseGet(() -> cartRepository.save(newCart(owner)));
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

    private Cart newCart(CartOwner owner) {
        return switch (owner) {
            case BuyerOwner buyerOwner -> Cart.create(buyerOwner.buyerId());
            case GuestOwner guestOwner -> Cart.createForGuest(guestOwner.token());
        };
    }

    private CartProduct newCartProduct(CartOwner owner, Long cartId, Long productId) {
        return switch (owner) {
            case BuyerOwner buyerOwner -> CartProduct.create(cartId, buyerOwner.buyerId(), productId);
            case GuestOwner ignored -> CartProduct.createForGuest(cartId, productId);
        };
    }

    private CartResponse emptyCartResponse(CartOwner owner) {
        LocalDateTime now = LocalDateTime.now();
        return switch (owner) {
            case BuyerOwner buyerOwner -> new CartResponse(
                    NEW_CART_ID,
                    buyerOwner.buyerId(),
                    null,
                    CartStatus.ACTIVE,
                    null,
                    now,
                    now,
                    List.of()
            );
            case GuestOwner guestOwner -> emptyGuestCartResponse(guestOwner.token());
        };
    }

    private CartResponse emptyGuestCartResponse(String guestToken) {
        LocalDateTime now = LocalDateTime.now();
        return new CartResponse(
                NEW_CART_ID,
                null,
                guestToken,
                CartStatus.ACTIVE,
                null,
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
