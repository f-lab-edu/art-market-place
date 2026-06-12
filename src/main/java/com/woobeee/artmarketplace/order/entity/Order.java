package com.woobeee.artmarketplace.order.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@Entity
@Table(
        name = "orders",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_orders_toss_order_id",
                columnNames = "toss_order_id"
        ),
        indexes = @Index(name = "idx_orders_buyer_id", columnList = "buyer_id")
)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Order {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "buyer_id", nullable = false)
    private Long buyerId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private OrderStatus status;

    // 배송지 스냅샷 (주문 시점 복사 — 이후 Address 변경/삭제와 무관)
    @Column(name = "recipient_name", nullable = false, length = 100)
    private String recipientName;

    @Column(name = "phone_number", nullable = false, length = 30)
    private String phoneNumber;

    @Column(nullable = false, length = 20)
    private String zipcode;

    @Column(nullable = false, length = 300)
    private String address1;

    @Column(length = 300)
    private String address2;

    @Column(name = "total_amount", nullable = false, precision = 19, scale = 2)
    private BigDecimal totalAmount;

    @Column(name = "toss_order_id", nullable = false, length = 100)
    private String tossOrderId;

    @Column(name = "toss_payment_key", length = 200)
    private String tossPaymentKey;

    @Column(name = "reservation_expires_at", nullable = false)
    private LocalDateTime reservationExpiresAt;

    @Column(name = "paid_at")
    private LocalDateTime paidAt;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @Builder
    private Order(
            Long buyerId,
            OrderStatus status,
            String recipientName,
            String phoneNumber,
            String zipcode,
            String address1,
            String address2,
            BigDecimal totalAmount,
            String tossOrderId,
            String tossPaymentKey,
            LocalDateTime reservationExpiresAt,
            LocalDateTime paidAt,
            LocalDateTime createdAt,
            LocalDateTime updatedAt
    ) {
        this.buyerId = buyerId;
        this.status = status;
        this.recipientName = recipientName;
        this.phoneNumber = phoneNumber;
        this.zipcode = zipcode;
        this.address1 = address1;
        this.address2 = address2;
        this.totalAmount = totalAmount;
        this.tossOrderId = tossOrderId;
        this.tossPaymentKey = tossPaymentKey;
        this.reservationExpiresAt = reservationExpiresAt;
        this.paidAt = paidAt;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
    }

    public static Order create(
            Long buyerId,
            String recipientName,
            String phoneNumber,
            String zipcode,
            String address1,
            String address2,
            BigDecimal totalAmount,
            String tossOrderId,
            LocalDateTime reservationExpiresAt
    ) {
        LocalDateTime now = LocalDateTime.now();
        return Order.builder()
                .buyerId(buyerId)
                .status(OrderStatus.PENDING)
                .recipientName(recipientName)
                .phoneNumber(phoneNumber)
                .zipcode(zipcode)
                .address1(address1)
                .address2(address2)
                .totalAmount(totalAmount)
                .tossOrderId(tossOrderId)
                .reservationExpiresAt(reservationExpiresAt)
                .createdAt(now)
                .updatedAt(now)
                .build();
    }

    public boolean isExpiredAt(LocalDateTime now) {
        return status == OrderStatus.PENDING && reservationExpiresAt.isBefore(now);
    }

    public void pay(String paymentKey, LocalDateTime paidAt) {
        if (status != OrderStatus.PENDING) {
            throw new IllegalStateException("Only pending orders can be paid");
        }
        this.status = OrderStatus.PAID;
        this.tossPaymentKey = paymentKey;
        this.paidAt = paidAt;
        this.updatedAt = LocalDateTime.now();
    }

    public void cancel() {
        if (status != OrderStatus.PENDING) {
            throw new IllegalStateException("Only pending orders can be canceled");
        }
        this.status = OrderStatus.CANCELED;
        this.updatedAt = LocalDateTime.now();
    }

    public void refund() {
        if (status != OrderStatus.PAID) {
            throw new IllegalStateException("Only paid orders can be refunded");
        }
        this.status = OrderStatus.REFUNDED;
        this.updatedAt = LocalDateTime.now();
    }

    public void expire() {
        if (status != OrderStatus.PENDING) {
            throw new IllegalStateException("Only pending orders can expire");
        }
        this.status = OrderStatus.EXPIRED;
        this.updatedAt = LocalDateTime.now();
    }
}
