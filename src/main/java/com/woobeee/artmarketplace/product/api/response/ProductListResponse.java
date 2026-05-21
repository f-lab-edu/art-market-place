package com.woobeee.artmarketplace.product.api.response;

import java.util.List;

public record ProductListResponse(
        boolean hasNext,
        List<ProductSummaryResponse> contents
) {
}
