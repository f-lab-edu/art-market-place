package com.woobeee.artmarketplace.cart.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@Entity
@Table(
        name = "cart",
        indexes = @Index(name = "idx_cart_guest_token", columnList = "guest_token")
)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Cart {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "buyer_id")
    private Long buyerId;

    @Column(name = "guest_token", length = 100)
    private String guestToken;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private CartStatus status;

    @Column(nullable = false)
    private LocalDateTime expiresAt;

    @Column(nullable = false)
    private LocalDateTime createdAt;

    @Column(nullable = false)
    private LocalDateTime updatedAt;

    @Builder
    private Cart(
            Long buyerId,
            String guestToken,
            CartStatus status,
            LocalDateTime expiresAt,
            LocalDateTime createdAt,
            LocalDateTime updatedAt
    ) {
        this.buyerId = buyerId;
        this.guestToken = guestToken;
        this.status = status;
        this.expiresAt = expiresAt;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
    }

    public static Cart create(Long buyerId, LocalDateTime expiresAt) {
        LocalDateTime now = LocalDateTime.now();
        return Cart.builder()
                .buyerId(buyerId)
                .status(CartStatus.ACTIVE)
                .expiresAt(expiresAt)
                .createdAt(now)
                .updatedAt(now)
                .build();
    }

    public static Cart createForGuest(String guestToken, LocalDateTime expiresAt) {
        LocalDateTime now = LocalDateTime.now();
        return Cart.builder()
                .guestToken(guestToken)
                .status(CartStatus.ACTIVE)
                .expiresAt(expiresAt)
                .createdAt(now)
                .updatedAt(now)
                .build();
    }

    /**
     * 게스트 카트를 회원 카트로 재소유한다. buyerId를 세팅하고 guestToken을 비운다.
     */
    public void assignToBuyer(Long buyerId) {
        this.buyerId = buyerId;
        this.guestToken = null;
        this.updatedAt = LocalDateTime.now();
    }

    public boolean isActiveAt(LocalDateTime now) {
        return status == CartStatus.ACTIVE && expiresAt.isAfter(now);
    }

    public void extendLock(LocalDateTime expiresAt) {
        this.status = CartStatus.ACTIVE;
        this.expiresAt = expiresAt;
        this.updatedAt = LocalDateTime.now();
    }

    public void expire() {
        this.status = CartStatus.EXPIRED;
        this.updatedAt = LocalDateTime.now();
    }

    public void delete() {
        this.status = CartStatus.DELETED;
        this.updatedAt = LocalDateTime.now();
    }
}
