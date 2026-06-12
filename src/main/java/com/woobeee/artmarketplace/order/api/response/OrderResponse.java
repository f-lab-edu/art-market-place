package com.woobeee.artmarketplace.order.api.response;

import com.woobeee.artmarketplace.order.entity.Order;
import com.woobeee.artmarketplace.order.entity.OrderStatus;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

public record OrderResponse(
        Long id,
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
        LocalDateTime updatedAt,
        List<OrderItemResponse> items
) {
    public static OrderResponse from(Order order, List<OrderItemResponse> items) {
        return new OrderResponse(
                order.getId(),
                order.getBuyerId(),
                order.getStatus(),
                order.getRecipientName(),
                order.getPhoneNumber(),
                order.getZipcode(),
                order.getAddress1(),
                order.getAddress2(),
                order.getTotalAmount(),
                order.getTossOrderId(),
                order.getTossPaymentKey(),
                order.getReservationExpiresAt(),
                order.getPaidAt(),
                order.getCreatedAt(),
                order.getUpdatedAt(),
                items
        );
    }
}
