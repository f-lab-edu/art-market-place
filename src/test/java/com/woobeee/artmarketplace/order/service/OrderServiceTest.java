package com.woobeee.artmarketplace.order.service;

import com.woobeee.artmarketplace.auth.api.response.AddressResponse;
import com.woobeee.artmarketplace.auth.entity.Buyer;
import com.woobeee.artmarketplace.auth.entity.OwnerType;
import com.woobeee.artmarketplace.auth.repository.BuyerRepository;
import com.woobeee.artmarketplace.auth.service.AddressService;
import com.woobeee.artmarketplace.auth.token.TokenGenerator;
import com.woobeee.artmarketplace.cart.service.CartService;
import com.woobeee.artmarketplace.order.api.request.CreateOrderRequest;
import com.woobeee.artmarketplace.order.api.request.DirectOrderRequest;
import com.woobeee.artmarketplace.order.api.request.PaymentConfirmRequest;
import com.woobeee.artmarketplace.order.api.response.OrderResponse;
import com.woobeee.artmarketplace.order.entity.Order;
import com.woobeee.artmarketplace.order.entity.OrderItem;
import com.woobeee.artmarketplace.order.entity.OrderStatus;
import com.woobeee.artmarketplace.order.repository.OrderItemRepository;
import com.woobeee.artmarketplace.order.repository.OrderRepository;
import com.woobeee.artmarketplace.product.service.ProductService;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 주문 C-1 OrderService 동작 검증 (ORDER-AC-01~24).
 *
 * <p>도메인 경계상 OrderService는 product/cart/auth 엔티티에 직접 접근하지 않고 공개 서비스 메서드로만
 * 협력하므로, 협력 도메인은 전부 Mockito mock으로 대체한다. 검증 초점은 주문 상태 전이/예약 락 전이/
 * 서버 금액 계산/배송지 스냅샷/lazy 만료의 계약이다.
 */
@ExtendWith(MockitoExtension.class)
class OrderServiceTest {
    private static final Long BUYER_ID = 1L;
    private static final Long ADDRESS_ID = 7L;

    @Mock
    private OrderRepository orderRepository;

    @Mock
    private OrderItemRepository orderItemRepository;

    @Mock
    private BuyerRepository buyerRepository;

    @Mock
    private CartService cartService;

    @Mock
    private ProductService productService;

    @Mock
    private AddressService addressService;

    @Mock
    private TokenGenerator tokenGenerator;

    @InjectMocks
    private OrderService orderService;

    // ----------------------------------------------------------------------
    // 생성 — buyer 검증 / 장바구니 / 바로주문
    // ----------------------------------------------------------------------

    // ORDER-AC-01: 비활성/미존재 buyer가 주문 생성을 요청하면 404.
    @Test
    void createFromCart_withInactiveBuyer_returns404() {
        Buyer inactive = activeBuyer();
        ReflectionTestUtils.setField(inactive, "active", false);
        when(buyerRepository.findById(BUYER_ID)).thenReturn(Optional.of(inactive));

        assertThatThrownBy(() -> orderService.createFromCart(BUYER_ID, new CreateOrderRequest(ADDRESS_ID)))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(ex -> assertThat(status(ex)).isEqualTo(HttpStatus.NOT_FOUND));

        verify(cartService, never()).getActiveCartProductIds(anyLong());
    }

    // ORDER-AC-01: 미존재 buyer가 주문 생성을 요청하면 404.
    @Test
    void createFromCart_withMissingBuyer_returns404() {
        when(buyerRepository.findById(BUYER_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> orderService.createFromCart(BUYER_ID, new CreateOrderRequest(ADDRESS_ID)))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(ex -> assertThat(status(ex)).isEqualTo(HttpStatus.NOT_FOUND));
    }

    // ORDER-AC-02 / ORDER-AC-12: 활성 카트 항목이 모두 ACTIVE면 항목별 OrderItem을 만들고 PENDING으로 저장한다.
    @Test
    void createFromCart_withAvailableItems_createsPendingOrderWithItems() {
        when(buyerRepository.findById(BUYER_ID)).thenReturn(Optional.of(activeBuyer()));
        when(cartService.getActiveCartProductIds(BUYER_ID)).thenReturn(List.of(101L, 102L));
        stubProduct(101L, "Sunset", new BigDecimal("100.00"));
        stubProduct(102L, "Sunrise", new BigDecimal("250.00"));
        when(orderRepository.existsActiveOrderForProducts(List.of(101L, 102L))).thenReturn(false);
        when(addressService.get(OwnerType.BUYER, BUYER_ID, ADDRESS_ID)).thenReturn(addressSnapshot());
        when(tokenGenerator.nextToken()).thenReturn("toss-order-1");
        stubOrderSave(500L);

        OrderResponse response = orderService.createFromCart(BUYER_ID, new CreateOrderRequest(ADDRESS_ID));

        assertThat(response.status()).isEqualTo(OrderStatus.PENDING);
        assertThat(response.items()).hasSize(2);
        // OrderItem 스냅샷: productName/price 기록, quantity=1 고정.
        assertThat(response.items()).extracting("productId").containsExactly(101L, 102L);
        assertThat(response.items()).extracting("productName").containsExactly("Sunset", "Sunrise");
        assertThat(response.items()).extracting("quantity").containsOnly(1);
        verify(orderItemRepository).saveAll(any());
    }

    // ORDER-AC-03: 장바구니 주문 생성에 성공하면 현재 활성 카트를 비운다.
    @Test
    void createFromCart_onSuccess_clearsActiveCart() {
        when(buyerRepository.findById(BUYER_ID)).thenReturn(Optional.of(activeBuyer()));
        when(cartService.getActiveCartProductIds(BUYER_ID)).thenReturn(List.of(101L));
        stubProduct(101L, "Sunset", new BigDecimal("100.00"));
        when(orderRepository.existsActiveOrderForProducts(List.of(101L))).thenReturn(false);
        when(addressService.get(OwnerType.BUYER, BUYER_ID, ADDRESS_ID)).thenReturn(addressSnapshot());
        when(tokenGenerator.nextToken()).thenReturn("toss-order-1");
        stubOrderSave(500L);

        orderService.createFromCart(BUYER_ID, new CreateOrderRequest(ADDRESS_ID));

        verify(cartService).clearActiveCart(BUYER_ID);
    }

    // ORDER-AC-04: 활성 카트가 비어 있으면 장바구니 주문은 400이고 카트를 비우지 않는다.
    @Test
    void createFromCart_withEmptyCart_returns400() {
        when(buyerRepository.findById(BUYER_ID)).thenReturn(Optional.of(activeBuyer()));
        when(cartService.getActiveCartProductIds(BUYER_ID)).thenReturn(List.of());

        assertThatThrownBy(() -> orderService.createFromCart(BUYER_ID, new CreateOrderRequest(ADDRESS_ID)))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(ex -> assertThat(status(ex)).isEqualTo(HttpStatus.BAD_REQUEST));

        verify(cartService, never()).clearActiveCart(anyLong());
        verify(orderRepository, never()).save(any());
    }

    // ORDER-AC-05: 바로 주문(productId)은 단일 항목 주문을 PENDING으로 만들고 카트는 비우지 않는다.
    @Test
    void createDirect_createsSingleItemOrderWithoutTouchingCart() {
        when(buyerRepository.findById(BUYER_ID)).thenReturn(Optional.of(activeBuyer()));
        stubProduct(101L, "Sunset", new BigDecimal("100.00"));
        when(orderRepository.existsActiveOrderForProducts(List.of(101L))).thenReturn(false);
        when(addressService.get(OwnerType.BUYER, BUYER_ID, ADDRESS_ID)).thenReturn(addressSnapshot());
        when(tokenGenerator.nextToken()).thenReturn("toss-order-1");
        stubOrderSave(500L);

        OrderResponse response = orderService.createDirect(BUYER_ID, new DirectOrderRequest(101L, ADDRESS_ID));

        assertThat(response.status()).isEqualTo(OrderStatus.PENDING);
        assertThat(response.items()).hasSize(1);
        assertThat(response.items().get(0).productId()).isEqualTo(101L);
        // 바로 주문은 카트를 건드리지 않는다.
        verify(cartService, never()).clearActiveCart(anyLong());
        verify(cartService, never()).getActiveCartProductIds(anyLong());
    }

    // ORDER-AC-06: 항목 중 ACTIVE가 아닌 상품이 있으면 주문 생성은 400(가용성 검증은 ProductService에 위임).
    @Test
    void placeOrder_withUnavailableProduct_returns400() {
        when(buyerRepository.findById(BUYER_ID)).thenReturn(Optional.of(activeBuyer()));
        when(productService.getActivePriceForOrder(101L))
                .thenThrow(new ResponseStatusException(HttpStatus.BAD_REQUEST, "Product is not available"));

        assertThatThrownBy(() -> orderService.createDirect(BUYER_ID, new DirectOrderRequest(101L, ADDRESS_ID)))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(ex -> assertThat(status(ex)).isEqualTo(HttpStatus.BAD_REQUEST));

        // 가용성 실패 시 예약 전이/저장으로 진행하지 않는다.
        verify(productService, never()).reserveForOrder(anyLong());
        verify(orderRepository, never()).save(any());
    }

    // ORDER-AC-07: 주문 생성에 성공하면 각 상품을 ACTIVE→RESERVED로 전이하고 reservationExpiresAt=now+20분으로 설정한다.
    @Test
    void placeOrder_reservesEachProductAndSetsExpiryTwentyMinutesAhead() {
        when(buyerRepository.findById(BUYER_ID)).thenReturn(Optional.of(activeBuyer()));
        when(cartService.getActiveCartProductIds(BUYER_ID)).thenReturn(List.of(101L, 102L));
        stubProduct(101L, "Sunset", new BigDecimal("100.00"));
        stubProduct(102L, "Sunrise", new BigDecimal("250.00"));
        when(orderRepository.existsActiveOrderForProducts(List.of(101L, 102L))).thenReturn(false);
        when(addressService.get(OwnerType.BUYER, BUYER_ID, ADDRESS_ID)).thenReturn(addressSnapshot());
        when(tokenGenerator.nextToken()).thenReturn("toss-order-1");
        stubOrderSave(500L);

        LocalDateTime before = LocalDateTime.now();
        OrderResponse response = orderService.createFromCart(BUYER_ID, new CreateOrderRequest(ADDRESS_ID));
        LocalDateTime after = LocalDateTime.now();

        verify(productService).reserveForOrder(101L);
        verify(productService).reserveForOrder(102L);
        // now+20분 ± 호출 사이 경과. [before+20m, after+20m] 범위.
        assertThat(response.reservationExpiresAt())
                .isAfterOrEqualTo(before.plusMinutes(20).minusSeconds(1))
                .isBeforeOrEqualTo(after.plusMinutes(20).plusSeconds(1));
    }

    // ORDER-AC-08: 동일 상품이 다른 PENDING/PAID 주문에 이미 잡혀 있으면 주문 생성은 409.
    @Test
    void placeOrder_whenProductAlreadyHeldByAnotherOrder_returns409() {
        when(buyerRepository.findById(BUYER_ID)).thenReturn(Optional.of(activeBuyer()));
        stubProduct(101L, "Sunset", new BigDecimal("100.00"));
        when(orderRepository.existsActiveOrderForProducts(List.of(101L))).thenReturn(true);

        assertThatThrownBy(() -> orderService.createDirect(BUYER_ID, new DirectOrderRequest(101L, ADDRESS_ID)))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(ex -> assertThat(status(ex)).isEqualTo(HttpStatus.CONFLICT));

        // 점유 충돌 시 예약/저장으로 진행하지 않는다.
        verify(productService, never()).reserveForOrder(anyLong());
        verify(orderRepository, never()).save(any());
    }

    // ORDER-AC-09: totalAmount는 클라이언트 값이 아니라 항목 상품가 합으로 서버가 계산한다.
    @Test
    void placeOrder_computesTotalAmountServerSideFromProductPrices() {
        when(buyerRepository.findById(BUYER_ID)).thenReturn(Optional.of(activeBuyer()));
        when(cartService.getActiveCartProductIds(BUYER_ID)).thenReturn(List.of(101L, 102L));
        stubProduct(101L, "Sunset", new BigDecimal("100.00"));
        stubProduct(102L, "Sunrise", new BigDecimal("250.50"));
        when(orderRepository.existsActiveOrderForProducts(List.of(101L, 102L))).thenReturn(false);
        when(addressService.get(OwnerType.BUYER, BUYER_ID, ADDRESS_ID)).thenReturn(addressSnapshot());
        when(tokenGenerator.nextToken()).thenReturn("toss-order-1");
        stubOrderSave(500L);

        OrderResponse response = orderService.createFromCart(BUYER_ID, new CreateOrderRequest(ADDRESS_ID));

        assertThat(response.totalAmount()).isEqualByComparingTo(new BigDecimal("350.50"));
    }

    // ORDER-AC-10: 본인 배송지를 주문에 스냅샷 복사한다(원본 변경/삭제와 무관하게 보존).
    @Test
    void placeOrder_copiesAddressSnapshotIntoOrder() {
        when(buyerRepository.findById(BUYER_ID)).thenReturn(Optional.of(activeBuyer()));
        stubProduct(101L, "Sunset", new BigDecimal("100.00"));
        when(orderRepository.existsActiveOrderForProducts(List.of(101L))).thenReturn(false);
        when(addressService.get(OwnerType.BUYER, BUYER_ID, ADDRESS_ID)).thenReturn(addressSnapshot());
        when(tokenGenerator.nextToken()).thenReturn("toss-order-1");
        stubOrderSave(500L);

        OrderResponse response = orderService.createDirect(BUYER_ID, new DirectOrderRequest(101L, ADDRESS_ID));

        assertThat(response.recipientName()).isEqualTo("Alice");
        assertThat(response.phoneNumber()).isEqualTo("010-1234-5678");
        assertThat(response.zipcode()).isEqualTo("12345");
        assertThat(response.address1()).isEqualTo("Seoul");
        assertThat(response.address2()).isEqualTo("Apt 101");
    }

    // ORDER-AC-11: 본인 소유가 아니거나 없는 addressId로 주문 생성하면 404(AddressService가 던진 404 전파).
    @Test
    void placeOrder_withForeignOrMissingAddress_returns404() {
        when(buyerRepository.findById(BUYER_ID)).thenReturn(Optional.of(activeBuyer()));
        stubProduct(101L, "Sunset", new BigDecimal("100.00"));
        when(orderRepository.existsActiveOrderForProducts(List.of(101L))).thenReturn(false);
        when(addressService.get(OwnerType.BUYER, BUYER_ID, ADDRESS_ID))
                .thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND, "Address not found"));

        assertThatThrownBy(() -> orderService.createDirect(BUYER_ID, new DirectOrderRequest(101L, ADDRESS_ID)))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(ex -> assertThat(status(ex)).isEqualTo(HttpStatus.NOT_FOUND));

        verify(productService, never()).reserveForOrder(anyLong());
        verify(orderRepository, never()).save(any());
    }

    // ORDER-AC-13: 주문 생성 시 고유 tossOrderId를 발급한다.
    @Test
    void placeOrder_issuesTossOrderId() {
        when(buyerRepository.findById(BUYER_ID)).thenReturn(Optional.of(activeBuyer()));
        stubProduct(101L, "Sunset", new BigDecimal("100.00"));
        when(orderRepository.existsActiveOrderForProducts(List.of(101L))).thenReturn(false);
        when(addressService.get(OwnerType.BUYER, BUYER_ID, ADDRESS_ID)).thenReturn(addressSnapshot());
        when(tokenGenerator.nextToken()).thenReturn("toss-order-unique-xyz");
        stubOrderSave(500L);

        OrderResponse response = orderService.createDirect(BUYER_ID, new DirectOrderRequest(101L, ADDRESS_ID));

        assertThat(response.tossOrderId()).isEqualTo("toss-order-unique-xyz");
        verify(tokenGenerator).nextToken();
    }

    // ----------------------------------------------------------------------
    // 결제 승인 (내부 전이)
    // ----------------------------------------------------------------------

    // ORDER-AC-14: amount가 totalAmount와 일치하면 PENDING→PAID, 상품 RESERVED→SOLD_OUT, paymentKey/paidAt 기록.
    @Test
    void confirmPayment_withMatchingAmount_transitionsToPaidAndSellsProducts() {
        Order order = pendingOrder(600L, new BigDecimal("350.00"), futureExpiry());
        OrderItem item = orderItem(600L, 101L, new BigDecimal("350.00"));
        when(orderRepository.findByIdAndBuyerId(600L, BUYER_ID)).thenReturn(Optional.of(order));
        when(orderItemRepository.findByOrderId(600L)).thenReturn(List.of(item));

        OrderResponse response = orderService.confirmPayment(
                BUYER_ID, 600L, new PaymentConfirmRequest("pay-key-1", new BigDecimal("350.00")));

        assertThat(response.status()).isEqualTo(OrderStatus.PAID);
        assertThat(response.tossPaymentKey()).isEqualTo("pay-key-1");
        assertThat(response.paidAt()).isNotNull();
        verify(productService).sellForOrder(101L);
    }

    // ORDER-AC-15: amount가 totalAmount와 다르면 400이고 상태/상품을 바꾸지 않는다.
    @Test
    void confirmPayment_withMismatchedAmount_returns400AndDoesNotTransition() {
        Order order = pendingOrder(600L, new BigDecimal("350.00"), futureExpiry());
        OrderItem item = orderItem(600L, 101L, new BigDecimal("350.00"));
        when(orderRepository.findByIdAndBuyerId(600L, BUYER_ID)).thenReturn(Optional.of(order));
        when(orderItemRepository.findByOrderId(600L)).thenReturn(List.of(item));

        assertThatThrownBy(() -> orderService.confirmPayment(
                BUYER_ID, 600L, new PaymentConfirmRequest("pay-key-1", new BigDecimal("999.00"))))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(ex -> assertThat(status(ex)).isEqualTo(HttpStatus.BAD_REQUEST));

        assertThat(order.getStatus()).isEqualTo(OrderStatus.PENDING);
        verify(productService, never()).sellForOrder(anyLong());
    }

    // ORDER-AC-16: 예약 만료된 PENDING 주문에 결제 승인하면 EXPIRED 전이 + 상품 release 후 410.
    @Test
    void confirmPayment_onExpiredReservation_expiresAndReturnsGone() {
        Order order = pendingOrder(600L, new BigDecimal("350.00"), pastExpiry());
        OrderItem item = orderItem(600L, 101L, new BigDecimal("350.00"));
        when(orderRepository.findByIdAndBuyerId(600L, BUYER_ID)).thenReturn(Optional.of(order));
        when(orderItemRepository.findByOrderId(600L)).thenReturn(List.of(item));

        assertThatThrownBy(() -> orderService.confirmPayment(
                BUYER_ID, 600L, new PaymentConfirmRequest("pay-key-1", new BigDecimal("350.00"))))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(ex -> assertThat(status(ex)).isEqualTo(HttpStatus.GONE));

        assertThat(order.getStatus()).isEqualTo(OrderStatus.EXPIRED);
        // 만료 시 상품 예약을 ACTIVE로 해제하고 결제 전이는 일어나지 않는다.
        verify(productService).releaseForOrder(101L);
        verify(productService, never()).sellForOrder(anyLong());
    }

    // ORDER-AC-17: 이미 PAID인 주문에 동일 결제 승인을 다시 하면 멱등하게 동일 결과를 반환하고 부수효과가 없다.
    @Test
    void confirmPayment_whenAlreadyPaid_isIdempotent() {
        Order order = pendingOrder(600L, new BigDecimal("350.00"), futureExpiry());
        order.pay("pay-key-1", LocalDateTime.now());
        OrderItem item = orderItem(600L, 101L, new BigDecimal("350.00"));
        when(orderRepository.findByIdAndBuyerId(600L, BUYER_ID)).thenReturn(Optional.of(order));
        when(orderItemRepository.findByOrderId(600L)).thenReturn(List.of(item));

        OrderResponse response = orderService.confirmPayment(
                BUYER_ID, 600L, new PaymentConfirmRequest("pay-key-1", new BigDecimal("350.00")));

        assertThat(response.status()).isEqualTo(OrderStatus.PAID);
        // 중복 전이/판매 부수효과 없음.
        verify(productService, never()).sellForOrder(anyLong());
    }

    // ----------------------------------------------------------------------
    // 목록 / 상세 / 소유자 격리 / lazy 만료
    // ----------------------------------------------------------------------

    // ORDER-AC-18: 목록 조회는 buyer 주문을 최신순으로, 항목을 포함해(N+1 없이 IN 배치) 반환한다.
    @Test
    void list_returnsOrdersWithItemsBatchedById() {
        when(buyerRepository.findById(BUYER_ID)).thenReturn(Optional.of(activeBuyer()));
        Order o1 = pendingOrder(601L, new BigDecimal("100.00"), futureExpiry());
        Order o2 = pendingOrder(602L, new BigDecimal("200.00"), futureExpiry());
        when(orderRepository.findByBuyerIdOrderByCreatedAtDescIdDesc(BUYER_ID)).thenReturn(List.of(o2, o1));
        OrderItem i2 = orderItem(602L, 102L, new BigDecimal("200.00"));
        OrderItem i1 = orderItem(601L, 101L, new BigDecimal("100.00"));
        when(orderItemRepository.findByOrderIdInOrderByOrderIdAscIdAsc(List.of(602L, 601L)))
                .thenReturn(List.of(i1, i2));

        List<OrderResponse> result = orderService.list(BUYER_ID);

        assertThat(result).extracting("id").containsExactly(602L, 601L);
        assertThat(result.get(0).items()).extracting("productId").containsExactly(102L);
        assertThat(result.get(1).items()).extracting("productId").containsExactly(101L);
        // 항목은 한 번의 IN 배치 조회로 채운다(주문별 단건 조회 금지 — N+1 없음).
        verify(orderItemRepository).findByOrderIdInOrderByOrderIdAscIdAsc(List.of(602L, 601L));
        verify(orderItemRepository, never()).findByOrderId(anyLong());
    }

    // ORDER-AC-19: 상세 조회는 주문/항목/배송지 스냅샷/금액/상태를 반환한다.
    @Test
    void get_returnsOrderDetailWithItemsAndSnapshot() {
        Order order = pendingOrder(600L, new BigDecimal("350.00"), futureExpiry());
        OrderItem item = orderItem(600L, 101L, new BigDecimal("350.00"));
        when(orderRepository.findByIdAndBuyerId(600L, BUYER_ID)).thenReturn(Optional.of(order));
        when(orderItemRepository.findByOrderId(600L)).thenReturn(List.of(item));

        OrderResponse response = orderService.get(BUYER_ID, 600L);

        assertThat(response.id()).isEqualTo(600L);
        assertThat(response.status()).isEqualTo(OrderStatus.PENDING);
        assertThat(response.totalAmount()).isEqualByComparingTo(new BigDecimal("350.00"));
        assertThat(response.recipientName()).isEqualTo("Alice");
        assertThat(response.items()).hasSize(1);
    }

    // ORDER-AC-20: 다른 buyer 소유이거나 없는 orderId를 조회/취소/결제하면 404(소유자 불일치 포함).
    @Test
    void get_withForeignOrMissingOrder_returns404() {
        when(orderRepository.findByIdAndBuyerId(600L, BUYER_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> orderService.get(BUYER_ID, 600L))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(ex -> assertThat(status(ex)).isEqualTo(HttpStatus.NOT_FOUND));
    }

    // ORDER-AC-24: PENDING이며 예약 만료된 주문에 접근(상세)하면 lazy로 EXPIRED 전이하고 상품 예약을 ACTIVE로 해제한다.
    @Test
    void get_onExpiredPendingOrder_lazilyExpiresAndReleasesReservation() {
        Order order = pendingOrder(600L, new BigDecimal("350.00"), pastExpiry());
        OrderItem item = orderItem(600L, 101L, new BigDecimal("350.00"));
        when(orderRepository.findByIdAndBuyerId(600L, BUYER_ID)).thenReturn(Optional.of(order));
        when(orderItemRepository.findByOrderId(600L)).thenReturn(List.of(item));

        OrderResponse response = orderService.get(BUYER_ID, 600L);

        assertThat(response.status()).isEqualTo(OrderStatus.EXPIRED);
        assertThat(order.getStatus()).isEqualTo(OrderStatus.EXPIRED);
        verify(productService).releaseForOrder(101L);
    }

    // ----------------------------------------------------------------------
    // 취소 / 환불
    // ----------------------------------------------------------------------

    // ORDER-AC-21: PENDING 주문을 취소하면 CANCELED로 전이하고 상품 예약을 ACTIVE로 해제한다.
    @Test
    void cancel_pendingOrder_transitionsToCanceledAndReleasesReservation() {
        Order order = pendingOrder(600L, new BigDecimal("350.00"), futureExpiry());
        OrderItem item = orderItem(600L, 101L, new BigDecimal("350.00"));
        when(orderRepository.findByIdAndBuyerId(600L, BUYER_ID)).thenReturn(Optional.of(order));
        when(orderItemRepository.findByOrderId(600L)).thenReturn(List.of(item));

        OrderResponse response = orderService.cancel(BUYER_ID, 600L);

        assertThat(response.status()).isEqualTo(OrderStatus.CANCELED);
        verify(productService).releaseForOrder(101L);
        verify(productService, never()).restoreSoldForOrder(anyLong());
    }

    // ORDER-AC-22: PAID 주문을 취소하면 REFUNDED로 전이하고 상품을 SOLD_OUT→ACTIVE로 복구한다.
    @Test
    void cancel_paidOrder_transitionsToRefundedAndRestoresProduct() {
        Order order = pendingOrder(600L, new BigDecimal("350.00"), futureExpiry());
        order.pay("pay-key-1", LocalDateTime.now());
        OrderItem item = orderItem(600L, 101L, new BigDecimal("350.00"));
        when(orderRepository.findByIdAndBuyerId(600L, BUYER_ID)).thenReturn(Optional.of(order));
        when(orderItemRepository.findByOrderId(600L)).thenReturn(List.of(item));

        OrderResponse response = orderService.cancel(BUYER_ID, 600L);

        assertThat(response.status()).isEqualTo(OrderStatus.REFUNDED);
        verify(productService).restoreSoldForOrder(101L);
        verify(productService, never()).releaseForOrder(anyLong());
    }

    // ORDER-AC-23: 이미 종결 상태(CANCELED/REFUNDED/EXPIRED)인 주문을 취소하면 409.
    @Test
    void cancel_alreadyTerminalOrder_returns409() {
        Order order = pendingOrder(600L, new BigDecimal("350.00"), futureExpiry());
        order.cancel(); // 이미 CANCELED 종결 상태.
        OrderItem item = orderItem(600L, 101L, new BigDecimal("350.00"));
        when(orderRepository.findByIdAndBuyerId(600L, BUYER_ID)).thenReturn(Optional.of(order));
        when(orderItemRepository.findByOrderId(600L)).thenReturn(List.of(item));

        assertThatThrownBy(() -> orderService.cancel(BUYER_ID, 600L))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(ex -> assertThat(status(ex)).isEqualTo(HttpStatus.CONFLICT));

        verify(productService, never()).releaseForOrder(anyLong());
        verify(productService, never()).restoreSoldForOrder(anyLong());
    }

    // ----------------------------------------------------------------------
    // 픽스처 / 헬퍼
    // ----------------------------------------------------------------------

    private Buyer activeBuyer() {
        return Buyer.create("google-sub", "buyer@example.com", "buyer", true, true);
    }

    private AddressResponse addressSnapshot() {
        LocalDateTime now = LocalDateTime.now();
        return new AddressResponse(
                ADDRESS_ID, "Home", "Alice", "010-1234-5678",
                "12345", "Seoul", "Apt 101", true, now, now);
    }

    private void stubProduct(Long productId, String name, BigDecimal price) {
        when(productService.getActivePriceForOrder(productId)).thenReturn(price);
        when(productService.getProductName(productId)).thenReturn(name);
    }

    private void stubOrderSave(Long generatedId) {
        when(orderRepository.save(any(Order.class))).thenAnswer(invocation -> {
            Order order = invocation.getArgument(0);
            ReflectionTestUtils.setField(order, "id", generatedId);
            return order;
        });
        lenient().when(orderItemRepository.saveAll(any())).thenAnswer(invocation -> invocation.getArgument(0));
    }

    private Order pendingOrder(Long id, BigDecimal totalAmount, LocalDateTime reservationExpiresAt) {
        Order order = Order.create(
                BUYER_ID, "Alice", "010-1234-5678", "12345", "Seoul", "Apt 101",
                totalAmount, "toss-order-" + id, reservationExpiresAt);
        ReflectionTestUtils.setField(order, "id", id);
        return order;
    }

    private OrderItem orderItem(Long orderId, Long productId, BigDecimal price) {
        return OrderItem.create(orderId, productId, "Product-" + productId, price);
    }

    private LocalDateTime futureExpiry() {
        return LocalDateTime.now().plusMinutes(20);
    }

    private LocalDateTime pastExpiry() {
        return LocalDateTime.now().minusMinutes(1);
    }

    private HttpStatus status(Throwable ex) {
        return HttpStatus.valueOf(((ResponseStatusException) ex).getStatusCode().value());
    }
}
