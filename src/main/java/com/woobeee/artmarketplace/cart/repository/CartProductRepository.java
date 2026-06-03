package com.woobeee.artmarketplace.cart.repository;

import com.woobeee.artmarketplace.cart.entity.CartProduct;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CartProductRepository extends JpaRepository<CartProduct, Long> {
    List<CartProduct> findByCartIdOrderByCreatedAtAsc(Long cartId);

    List<CartProduct> findByCartIdIn(List<Long> cartIds);

    List<CartProduct> findByProductId(Long productId);

    Optional<CartProduct> findByCartIdAndProductId(Long cartId, Long productId);

    void deleteByCartId(Long cartId);

    void deleteByCartIdAndProductId(Long cartId, Long productId);
}
