package com.woobeee.artmarketplace.cart.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.LocalDateTime;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@Entity
@Table(
        name = "cart_product",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_cart_product_cart_id_product_id",
                columnNames = {"cart_id", "product_id"}
        )
)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class CartProduct {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long cartId;

    @Column(name = "buyer_id")
    private Long buyerId;

    @Column(nullable = false)
    private Long productId;

    @Column(nullable = false)
    private LocalDateTime createdAt;

    @Column(nullable = false)
    private LocalDateTime updatedAt;

    @Builder
    private CartProduct(
            Long cartId,
            Long buyerId,
            Long productId,
            LocalDateTime createdAt,
            LocalDateTime updatedAt
    ) {
        this.cartId = cartId;
        this.buyerId = buyerId;
        this.productId = productId;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
    }

    public static CartProduct create(Long cartId, Long buyerId, Long productId) {
        LocalDateTime now = LocalDateTime.now();
        return CartProduct.builder()
                .cartId(cartId)
                .buyerId(buyerId)
                .productId(productId)
                .createdAt(now)
                .updatedAt(now)
                .build();
    }

    public static CartProduct createForGuest(Long cartId, Long productId) {
        LocalDateTime now = LocalDateTime.now();
        return CartProduct.builder()
                .cartId(cartId)
                .productId(productId)
                .createdAt(now)
                .updatedAt(now)
                .build();
    }

    /**
     * 게스트 항목을 회원 카트로 이동한다. buyerId와 대상 cartId를 갱신한다.
     */
    public void assignToBuyerAndCart(Long buyerId, Long cartId) {
        this.buyerId = buyerId;
        this.cartId = cartId;
        this.updatedAt = LocalDateTime.now();
    }
}
