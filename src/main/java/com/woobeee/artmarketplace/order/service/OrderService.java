package com.woobeee.artmarketplace.order.service;

import com.woobeee.artmarketplace.auth.api.response.AddressResponse;
import com.woobeee.artmarketplace.auth.entity.OwnerType;
import com.woobeee.artmarketplace.auth.repository.BuyerRepository;
import com.woobeee.artmarketplace.auth.service.AddressService;
import com.woobeee.artmarketplace.auth.token.TokenGenerator;
import com.woobeee.artmarketplace.cart.service.CartService;
import com.woobeee.artmarketplace.order.api.request.CreateOrderRequest;
import com.woobeee.artmarketplace.order.api.request.DirectOrderRequest;
import com.woobeee.artmarketplace.order.api.request.PaymentConfirmRequest;
import com.woobeee.artmarketplace.order.api.response.OrderItemResponse;
import com.woobeee.artmarketplace.order.api.response.OrderResponse;
import com.woobeee.artmarketplace.order.entity.Order;
import com.woobeee.artmarketplace.order.entity.OrderItem;
import com.woobeee.artmarketplace.order.entity.OrderStatus;
import com.woobeee.artmarketplace.order.repository.OrderItemRepository;
import com.woobeee.artmarketplace.order.repository.OrderRepository;
import com.woobeee.artmarketplace.order.service.dto.TossConfirmResponse;
import com.woobeee.artmarketplace.product.service.ProductService;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * 주문 생성/조회/취소/내부 결제 전이를 담당한다.
 *
 * <p>락(상품 예약)은 주문 시점에 발생한다. 도메인 경계상 order는 product/cart/auth 엔티티에
 * 직접 접근하지 않고 각 도메인의 공개 서비스 메서드로만 협력한다.
 */
@Service
@RequiredArgsConstructor
public class OrderService {
    private static final Duration ORDER_RESERVATION_DURATION = Duration.ofMinutes(20);

    private final OrderRepository orderRepository;
    private final OrderItemRepository orderItemRepository;
    private final BuyerRepository buyerRepository;
    private final CartService cartService;
    private final ProductService productService;
    private final AddressService addressService;
    private final TokenGenerator tokenGenerator;
    private final TossPaymentClient tossPaymentClient;

    @Transactional
    public OrderResponse createFromCart(Long buyerId, CreateOrderRequest request) {
        validateBuyer(buyerId);

        List<Long> productIds = cartService.getActiveCartProductIds(buyerId);
        if (productIds.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Cart is empty");
        }

        OrderResponse response = placeOrder(buyerId, productIds, request.addressId());
        cartService.clearActiveCart(buyerId);
        return response;
    }

    @Transactional
    public OrderResponse createDirect(Long buyerId, DirectOrderRequest request) {
        validateBuyer(buyerId);
        return placeOrder(buyerId, List.of(request.productId()), request.addressId());
    }

    @Transactional
    public OrderResponse confirmPayment(Long buyerId, Long orderId, PaymentConfirmRequest request) {
        Order order = findOwnedOrThrow(buyerId, orderId);
        List<OrderItem> items = orderItemRepository.findByOrderId(order.getId());

        expireIfNeeded(order, items, LocalDateTime.now());
        if (order.getStatus() == OrderStatus.EXPIRED) {
            throw new ResponseStatusException(HttpStatus.GONE, "Order reservation expired");
        }

        // 이미 결제된 주문은 멱등 처리한다.
        if (order.getStatus() == OrderStatus.PAID) {
            return toResponse(order, items);
        }

        if (order.getStatus() != OrderStatus.PENDING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Order cannot be paid in its current state");
        }

        // (ORDER-AC-15) 요청 amount ↔ totalAmount 사전 검증: 다르면 토스 호출 전에 거부, 미전이.
        if (order.getTotalAmount().compareTo(request.amount()) != 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Payment amount does not match order total");
        }

        // (ORDER-AC-25/26) 토스 confirm 호출. 서버가 신뢰하는 tossOrderId/totalAmount로 승인 요청한다.
        // 실패 시 TossPaymentException → advice가 400으로 매핑, 주문은 PENDING 유지·상품 미전이(예약은 만료까지 유효).
        TossConfirmResponse confirmResponse = tossPaymentClient.confirm(
                request.paymentKey(),
                order.getTossOrderId(),
                order.getTotalAmount());

        // (ORDER-AC-27) 토스 응답 amount ↔ totalAmount 3자 일치 검증의 마지막 축. 불일치 시 미전이.
        if (confirmResponse.totalAmount() == null
                || confirmResponse.totalAmount().compareTo(order.getTotalAmount()) != 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Toss confirmed amount does not match order total");
        }

        // (ORDER-AC-14/25) confirm 성공(DONE) + 금액 3자 일치일 때만 전이. paymentKey는 요청 키를 저장.
        order.pay(request.paymentKey(), LocalDateTime.now());
        items.forEach(item -> productService.sellForOrder(item.getProductId()));

        return toResponse(order, items);
    }

    @Transactional(readOnly = true)
    public List<OrderResponse> list(Long buyerId) {
        validateBuyer(buyerId);

        List<Order> orders = orderRepository.findByBuyerIdOrderByCreatedAtDescIdDesc(buyerId);
        if (orders.isEmpty()) {
            return List.of();
        }

        Map<Long, List<OrderItemResponse>> itemsByOrderId = loadItemsByOrderId(
                orders.stream().map(Order::getId).toList());

        return orders.stream()
                .map(order -> OrderResponse.from(
                        order,
                        itemsByOrderId.getOrDefault(order.getId(), List.of())))
                .toList();
    }

    @Transactional
    public OrderResponse get(Long buyerId, Long orderId) {
        Order order = findOwnedOrThrow(buyerId, orderId);
        List<OrderItem> items = orderItemRepository.findByOrderId(order.getId());
        expireIfNeeded(order, items, LocalDateTime.now());
        return toResponse(order, items);
    }

    @Transactional
    public OrderResponse cancel(Long buyerId, Long orderId) {
        Order order = findOwnedOrThrow(buyerId, orderId);
        List<OrderItem> items = orderItemRepository.findByOrderId(order.getId());

        expireIfNeeded(order, items, LocalDateTime.now());

        switch (order.getStatus()) {
            case PENDING -> {
                order.cancel();
                items.forEach(item -> productService.releaseForOrder(item.getProductId()));
            }
            case PAID -> {
                // (ORDER-AC-28/29) 토스 cancel을 먼저 호출하고, 성공한 경우에만 REFUNDED로 전이한다.
                // 실패 시 TossPaymentException → advice가 400으로 매핑, 상태/상품 미변경.
                // 토스 호출이 상태 전이보다 앞에 와야 실패 시 트랜잭션 부수효과가 없다.
                // (취소 성공 후 DB 전이 중 예외가 나면 토스만 취소된 불일치가 가능하나, 동기/테스트키 범위에서 허용 — 웹훅/보상은 범위 외)
                tossPaymentClient.cancel(order.getTossPaymentKey(), "Buyer requested cancellation");
                order.refund();
                items.forEach(item -> productService.restoreSoldForOrder(item.getProductId()));
            }
            default -> throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Order cannot be canceled in its current state");
        }

        return toResponse(order, items);
    }

    // ----------------------------------------------------------------------
    // 내부 헬퍼
    // ----------------------------------------------------------------------

    private OrderResponse placeOrder(Long buyerId, List<Long> productIds, Long addressId) {
        // 1. 각 상품 가용성 검증 + 가격 조회(ACTIVE 아니면 400, 미존재 404).
        Map<Long, BigDecimal> priceByProductId = new LinkedHashMap<>();
        Map<Long, String> nameByProductId = new LinkedHashMap<>();
        for (Long productId : productIds) {
            priceByProductId.put(productId, productService.getActivePriceForOrder(productId));
            nameByProductId.put(productId, productService.getProductName(productId));
        }

        // 2. 다른 PENDING/PAID 주문에 점유돼 있으면 409.
        if (orderRepository.existsActiveOrderForProducts(productIds)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Product is already reserved by another order");
        }

        // 3. 본인 소유 배송지 조회(404 그대로 전파) → 스냅샷.
        AddressResponse address = addressService.get(OwnerType.BUYER, buyerId, addressId);

        // 4. 각 상품 ACTIVE → RESERVED 예약.
        productIds.forEach(productService::reserveForOrder);

        // 5. 합계는 서버가 상품가로 계산.
        BigDecimal totalAmount = priceByProductId.values().stream()
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        LocalDateTime reservationExpiresAt = LocalDateTime.now().plus(ORDER_RESERVATION_DURATION);

        // 6. Order(PENDING) + OrderItem 스냅샷 저장.
        Order order = orderRepository.save(Order.create(
                buyerId,
                address.recipientName(),
                address.phoneNumber(),
                address.zipcode(),
                address.address1(),
                address.address2(),
                totalAmount,
                tokenGenerator.nextToken(),
                reservationExpiresAt
        ));

        List<OrderItem> items = productIds.stream()
                .map(productId -> OrderItem.create(
                        order.getId(),
                        productId,
                        nameByProductId.get(productId),
                        priceByProductId.get(productId)))
                .toList();
        orderItemRepository.saveAll(items);

        return toResponse(order, items);
    }

    private void expireIfNeeded(Order order, List<OrderItem> items, LocalDateTime now) {
        if (order.isExpiredAt(now)) {
            order.expire();
            items.forEach(item -> productService.releaseForOrder(item.getProductId()));
        }
    }

    private Order findOwnedOrThrow(Long buyerId, Long orderId) {
        return orderRepository.findByIdAndBuyerId(orderId, buyerId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Order not found"));
    }

    private void validateBuyer(Long buyerId) {
        buyerRepository.findById(buyerId)
                .filter(buyer -> buyer.isActive())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Buyer not found"));
    }

    private Map<Long, List<OrderItemResponse>> loadItemsByOrderId(List<Long> orderIds) {
        Map<Long, List<OrderItemResponse>> itemsByOrderId = new LinkedHashMap<>();
        for (OrderItem item : orderItemRepository.findByOrderIdInOrderByOrderIdAscIdAsc(orderIds)) {
            itemsByOrderId
                    .computeIfAbsent(item.getOrderId(), ignored -> new ArrayList<>())
                    .add(OrderItemResponse.from(item));
        }
        return itemsByOrderId;
    }

    private OrderResponse toResponse(Order order, List<OrderItem> items) {
        return OrderResponse.from(
                order,
                items.stream().map(OrderItemResponse::from).toList());
    }
}
