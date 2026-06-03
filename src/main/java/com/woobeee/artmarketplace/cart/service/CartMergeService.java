package com.woobeee.artmarketplace.cart.service;

import com.woobeee.artmarketplace.cart.entity.Cart;
import com.woobeee.artmarketplace.cart.entity.CartProduct;
import com.woobeee.artmarketplace.cart.entity.CartStatus;
import com.woobeee.artmarketplace.cart.event.MemberAuthenticatedEvent;
import com.woobeee.artmarketplace.cart.repository.CartProductRepository;
import com.woobeee.artmarketplace.cart.repository.CartRepository;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 게스트 장바구니를 회원 장바구니로 병합한다.
 *
 * <p>{@link MemberAuthenticatedEvent}의 동기 리스너로, auth가 이벤트를 발행한 트랜잭션
 * 안에서 실행되어 세션 발급과 병합의 원자성을 보장한다.
 */
@Service
@RequiredArgsConstructor
public class CartMergeService {
    private static final Duration CART_LOCK_DURATION = Duration.ofMinutes(20);

    private final CartRepository cartRepository;
    private final CartProductRepository cartProductRepository;

    @EventListener
    @Transactional
    public void onMemberAuthenticated(MemberAuthenticatedEvent event) {
        merge(event.buyerId(), event.guestToken());
    }

    private void merge(Long buyerId, String guestToken) {
        if (buyerId == null || guestToken == null || guestToken.isBlank()) {
            return;
        }

        LocalDateTime now = LocalDateTime.now();

        // (a) 토큰으로 게스트 활성 카트 로드. 없거나 비었으면 no-op.
        Optional<Cart> guestCartOptional =
                cartRepository.findFirstByGuestTokenAndStatusOrderByCreatedAtDesc(guestToken, CartStatus.ACTIVE);
        if (guestCartOptional.isEmpty()) {
            return;
        }
        Cart guestCart = guestCartOptional.get();
        List<CartProduct> guestProducts = cartProductRepository.findByCartIdOrderByCreatedAtAsc(guestCart.getId());
        if (guestProducts.isEmpty()) {
            return;
        }

        Optional<Cart> memberCartOptional =
                cartRepository.findFirstByBuyerIdAndStatusOrderByCreatedAtDesc(buyerId, CartStatus.ACTIVE);

        // (b) 회원 활성 카트가 없으면 게스트 카트를 re-own.
        if (memberCartOptional.isEmpty()) {
            guestCart.assignToBuyer(buyerId);
            guestProducts.forEach(cartProduct -> cartProduct.assignToBuyerAndCart(buyerId, guestCart.getId()));
            return;
        }

        // (c) 회원 활성 카트가 있으면 게스트 항목을 회원 카트로 이동(중복 1개 유지).
        Cart memberCart = memberCartOptional.get();
        Set<Long> existingProductIds = cartProductRepository.findByCartIdOrderByCreatedAtAsc(memberCart.getId())
                .stream()
                .map(CartProduct::getProductId)
                .collect(Collectors.toSet());

        for (CartProduct guestProduct : guestProducts) {
            if (existingProductIds.contains(guestProduct.getProductId())) {
                // 회원 카트에 이미 동일 상품이 있으면 게스트 중복 행 제거(상품은 계속 RESERVED 유지).
                cartProductRepository.delete(guestProduct);
            } else {
                guestProduct.assignToBuyerAndCart(buyerId, memberCart.getId());
                existingProductIds.add(guestProduct.getProductId());
            }
        }

        guestCart.expire();
        memberCart.extendLock(now.plus(CART_LOCK_DURATION));
    }
}
