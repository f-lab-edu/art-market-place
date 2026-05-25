package com.woobeee.artmarketplace.cart.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@Entity
@Table(name = "cart")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Cart {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long buyerId;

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
            CartStatus status,
            LocalDateTime expiresAt,
            LocalDateTime createdAt,
            LocalDateTime updatedAt
    ) {
        this.buyerId = buyerId;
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
