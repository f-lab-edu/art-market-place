package com.woobeee.artmarketplace.cart.repository;

import com.woobeee.artmarketplace.cart.entity.Cart;
import com.woobeee.artmarketplace.cart.entity.CartStatus;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CartRepository extends JpaRepository<Cart, Long> {
    Optional<Cart> findByIdAndBuyerId(Long id, Long buyerId);

    Optional<Cart> findFirstByBuyerIdAndStatusOrderByCreatedAtDesc(Long buyerId, CartStatus status);

    Optional<Cart> findFirstByGuestTokenAndStatusOrderByCreatedAtDesc(String guestToken, CartStatus status);

    List<Cart> findByStatusAndExpiresAtBefore(CartStatus status, LocalDateTime expiresAt);

    List<Cart> findByIdInAndStatusAndExpiresAtAfter(Collection<Long> ids, CartStatus status, LocalDateTime expiresAt);
}
