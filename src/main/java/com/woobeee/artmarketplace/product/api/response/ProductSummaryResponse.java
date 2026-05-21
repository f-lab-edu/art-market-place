package com.woobeee.artmarketplace.product.api.response;

import com.woobeee.artmarketplace.product.entity.ProductStatus;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

public record ProductSummaryResponse(
        Long productId,
        Long sellerId,
        String name,
        String description,
        String artist,
        String height,
        String width,
        String shape,
        String material,
        List<String> tags,
        BigDecimal price,
        ProductStatus status,
        String mainImageKey,
        String mainImageUrl,
        List<String> thumbnailImageKeys,
        List<String> thumbnailImageUrls,
        List<String> detailImageKeys,
        List<String> detailImageUrls,
        LocalDateTime createdAt
) {
}
