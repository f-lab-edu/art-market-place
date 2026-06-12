package com.woobeee.artmarketplace.order.repository;

import com.woobeee.artmarketplace.order.entity.Order;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface OrderRepository extends JpaRepository<Order, Long> {

    // 단순 조회는 파생 메서드.
    Optional<Order> findByIdAndBuyerId(Long id, Long buyerId);

    /**
     * 구매자 주문을 최신순으로 조회한다. 항목은 서비스에서 IN 배치로 합친다(N+1 없음).
     */
    List<Order> findByBuyerIdOrderByCreatedAtDescIdDesc(Long buyerId);

    /**
     * 주어진 상품 중 하나라도 PENDING/PAID 주문에 점유돼 있으면 true.
     * order_items ⋈ orders 단일 조인, productId는 IN 바인딩(루프 단건 조회 없음).
     */
    @Query(
            value = """
                    SELECT EXISTS (
                        SELECT 1
                        FROM order_items oi
                        JOIN orders o ON oi.order_id = o.id
                        WHERE o.status IN ('PENDING', 'PAID')
                          AND oi.product_id IN (:productIds)
                    )
                    """,
            nativeQuery = true
    )
    boolean existsActiveOrderForProducts(@Param("productIds") Collection<Long> productIds);

    /**
     * 만료 대상(PENDING & 예약 만료 시각이 지난) 주문 id를 모아 반환한다.
     */
    @Query(
            value = """
                    SELECT o.id
                    FROM orders o
                    WHERE o.status = 'PENDING'
                      AND o.reservation_expires_at < :now
                    """,
            nativeQuery = true
    )
    List<Long> findExpiredPendingIds(@Param("now") LocalDateTime now);
}
