package com.woobeee.artmarketplace.order.repository;

import com.woobeee.artmarketplace.order.entity.OrderItem;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface OrderItemRepository extends JpaRepository<OrderItem, Long> {

    List<OrderItem> findByOrderId(Long orderId);

    /**
     * 목록 화면용 배치 로딩: 여러 주문의 항목을 IN 한 번으로 조회(N+1 없음).
     */
    List<OrderItem> findByOrderIdInOrderByOrderIdAscIdAsc(Collection<Long> orderIds);

    void deleteByOrderId(Long orderId);
}
