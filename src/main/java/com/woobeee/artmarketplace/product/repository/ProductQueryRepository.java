package com.woobeee.artmarketplace.product.repository;

import com.woobeee.artmarketplace.product.entity.Product;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

public interface ProductQueryRepository {
    Page<Product> searchActiveProducts(String keyword, String artist, String tag, Pageable pageable);
}
