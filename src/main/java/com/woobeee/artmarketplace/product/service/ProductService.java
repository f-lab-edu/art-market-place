package com.woobeee.artmarketplace.product.service;

import com.woobeee.artmarketplace.auth.entity.Seller;
import com.woobeee.artmarketplace.auth.repository.SellerRepository;
import com.woobeee.artmarketplace.product.api.request.ProductCreateRequest;
import com.woobeee.artmarketplace.product.api.request.ProductImageRecoveryRequest;
import com.woobeee.artmarketplace.product.api.response.ProductCreateResponse;
import com.woobeee.artmarketplace.product.api.response.ProductImageRecoveryResponse;
import com.woobeee.artmarketplace.product.api.response.ProductListResponse;
import com.woobeee.artmarketplace.product.api.response.ProductSummaryResponse;
import com.woobeee.artmarketplace.product.entity.Product;
import com.woobeee.artmarketplace.product.entity.ProductImage;
import com.woobeee.artmarketplace.product.entity.ProductImageType;
import com.woobeee.artmarketplace.product.entity.ProductStatus;
import com.woobeee.artmarketplace.product.entity.ProductTag;
import com.woobeee.artmarketplace.product.entity.Tag;
import com.woobeee.artmarketplace.product.event.ProductImagesRegisteredEvent;
import com.woobeee.artmarketplace.product.repository.ProductImageRepository;
import com.woobeee.artmarketplace.product.repository.ProductRepository;
import com.woobeee.artmarketplace.product.repository.ProductTagRepository;
import com.woobeee.artmarketplace.product.repository.TagRepository;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.web.server.ResponseStatusException;

@Service
@RequiredArgsConstructor
public class ProductService {
    private final SellerRepository sellerRepository;
    private final ProductRepository productRepository;
    private final ProductImageRepository productImageRepository;
    private final ProductTagRepository productTagRepository;
    private final TagRepository tagRepository;
    private final ProductImageStorageService productImageStorageService;
    private final ApplicationEventPublisher applicationEventPublisher;

    @Transactional(readOnly = true)
    public ProductListResponse getProducts(int page, int size, String q, String tag, String artist) {
        int pageNumber = Math.max(page, 0);
        int pageSize = Math.max(1, Math.min(size, 50));
        Page<Product> productPage = productRepository.searchActiveProducts(
                normalizeNullableText(q),
                normalizeNullableText(artist),
                normalizeNullableText(tag),
                PageRequest.of(pageNumber, pageSize)
        );
        List<Product> products = productPage.getContent();
        if (products.isEmpty()) {
            return new ProductListResponse(productPage.hasNext(), List.of());
        }

        List<Long> productIds = products.stream()
                .map(Product::getId)
                .toList();
        List<Long> sellerIds = products.stream()
                .map(Product::getSellerId)
                .distinct()
                .toList();

        Map<Long, String> artistBySellerId = sellerRepository.findAllById(sellerIds).stream()
                .collect(Collectors.toMap(Seller::getId, Seller::getNickname));
        Map<Long, List<ProductImage>> imagesByProductId = productImageRepository
                .findByProductIdInOrderByProductIdAscSortOrderAsc(productIds)
                .stream()
                .collect(Collectors.groupingBy(
                        ProductImage::getProductId,
                        LinkedHashMap::new,
                        Collectors.toList()
                ));
        Map<Long, List<String>> tagsByProductId = getTagsByProductId(productIds);

        List<ProductSummaryResponse> contents = products.stream()
                .map(product -> toSummaryResponse(
                        product,
                        artistBySellerId.get(product.getSellerId()),
                        imagesByProductId.getOrDefault(product.getId(), List.of()),
                        tagsByProductId.getOrDefault(product.getId(), List.of())
                ))
                .toList();

        return new ProductListResponse(productPage.hasNext(), contents);
    }

    @Transactional(readOnly = true)
    public ProductSummaryResponse getProduct(Long productId) {
        Product product = productRepository.findById(productId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Product not found"));

        String artist = sellerRepository.findById(product.getSellerId())
                .map(Seller::getNickname)
                .orElse(null);
        List<ProductImage> images = productImageRepository
                .findByProductIdInOrderByProductIdAscSortOrderAsc(List.of(productId));
        List<String> tags = getTagsByProductId(List.of(productId))
                .getOrDefault(productId, List.of());

        return toSummaryResponse(product, artist, images, tags);
    }

    @Transactional
    public ProductCreateResponse createProduct(ProductCreateRequest request) {
        String mainImageKey = request.mainImageKey().trim();
        List<String> detailImageKeys = normalizeList(request.detailImageKeys());
        List<String> tags = normalizeList(request.tags());
        List<String> tempFileKeys = collectAndValidateTempFileKeys(mainImageKey, detailImageKeys);

        sellerRepository.findById(request.sellerId())
                .filter(seller -> seller.isActive())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Seller not found"));

        Product product = productRepository.saveAndFlush(Product.create(
                request.sellerId(),
                request.name().trim(),
                request.description().trim(),
                request.height().trim(),
                request.width().trim(),
                request.shape().trim(),
                request.material().trim(),
                request.price()
        ));

        Map<String, String> fileKeyMap = createProductFileKeyMap(product.getId(), tempFileKeys);

        String mainProductFileKey = fileKeyMap.get(mainImageKey);
        List<String> detailProductFileKeys = detailImageKeys.stream()
                .map(fileKeyMap::get)
                .toList();

        saveImages(product.getId(), mainProductFileKey, detailProductFileKeys);
        saveTags(product.getId(), tags);
        applicationEventPublisher.publishEvent(new ProductImagesRegisteredEvent(product.getId(), tempFileKeys, fileKeyMap));

        return new ProductCreateResponse(
                product.getId(),
                product.getSellerId(),
                product.getName(),
                product.getDescription(),
                product.getHeight(),
                product.getWidth(),
                product.getShape(),
                product.getMaterial(),
                tags,
                product.getPrice(),
                product.getStatus(),
                mainProductFileKey,
                detailProductFileKeys
        );
    }

    @Transactional
    public ProductImageRecoveryResponse recoverProductImages(
            Long productId,
            ProductImageRecoveryRequest request
    ) {
        Product product = productRepository.findById(productId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Product not found"));

        if (product.getStatus() == ProductStatus.ACTIVE) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Active product images cannot be recovered");
        }

        String mainImageKey = request.mainImageKey().trim();
        List<String> detailImageKeys = normalizeList(request.detailImageKeys());
        List<String> tempFileKeys = collectAndValidateTempFileKeys(mainImageKey, detailImageKeys);
        Map<String, String> fileKeyMap = createProductFileKeyMap(product.getId(), tempFileKeys);

        String mainProductFileKey = fileKeyMap.get(mainImageKey);
        List<String> detailProductFileKeys = detailImageKeys.stream()
                .map(fileKeyMap::get)
                .toList();

        productImageRepository.deleteByProductId(product.getId());
        saveImages(product.getId(), mainProductFileKey, detailProductFileKeys);
        product.markImagePending();
        applicationEventPublisher.publishEvent(new ProductImagesRegisteredEvent(product.getId(), tempFileKeys, fileKeyMap));

        return new ProductImageRecoveryResponse(
                product.getId(),
                product.getStatus(),
                mainProductFileKey,
                detailProductFileKeys
        );
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void activateProduct(Long productId) {
        productRepository.findById(productId)
                .ifPresent(Product::activate);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void markProductImageFailed(Long productId) {
        productRepository.findById(productId)
                .ifPresent(Product::markImageFailed);
    }

    // ----------------------------------------------------------------------
    // 주문(order) 도메인용 예약/판매/복구 공개 API.
    // order 패키지는 Product 엔티티를 직접 import 하지 않고 이 메서드들로만 상태 전이를 수행한다.
    // 호출 트랜잭션에 합류해(전파 기본) 주문 트랜잭션과 원자적으로 롤백된다.
    // ----------------------------------------------------------------------

    /**
     * 주문 시 ACTIVE 상품의 가격을 조회하면서 가용성을 검증한다.
     * ACTIVE가 아니면 400, 미존재면 404.
     */
    @Transactional(readOnly = true)
    public BigDecimal getActivePriceForOrder(Long productId) {
        Product product = getProductOrThrow(productId);
        if (!product.isAvailableForCart()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Product is not available");
        }
        return product.getPrice();
    }

    /**
     * 주문 항목 스냅샷용 상품명을 조회한다.
     */
    @Transactional(readOnly = true)
    public String getProductName(Long productId) {
        return getProductOrThrow(productId).getName();
    }

    /**
     * 주문 생성 시 ACTIVE → RESERVED 예약.
     */
    @Transactional
    public void reserveForOrder(Long productId) {
        getProductOrThrow(productId).reserve();
    }

    /**
     * 결제 성공 시 RESERVED → SOLD_OUT.
     */
    @Transactional
    public void sellForOrder(Long productId) {
        getProductOrThrow(productId).sell();
    }

    /**
     * 주문 취소/만료 시 RESERVED → ACTIVE (해제). 멱등.
     */
    @Transactional
    public void releaseForOrder(Long productId) {
        productRepository.findById(productId)
                .ifPresent(Product::releaseReservation);
    }

    /**
     * 환불 시 SOLD_OUT → ACTIVE 복구. 멱등.
     */
    @Transactional
    public void restoreSoldForOrder(Long productId) {
        productRepository.findById(productId)
                .ifPresent(Product::restoreFromSold);
    }

    private Product getProductOrThrow(Long productId) {
        return productRepository.findById(productId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Product not found"));
    }

    private List<String> collectAndValidateTempFileKeys(String mainImageKey, List<String> detailImageKeys) {
        productImageStorageService.validateTempProductFileKey(mainImageKey);

        LinkedHashSet<String> fileKeys = new LinkedHashSet<>();
        fileKeys.add(mainImageKey);

        for (String detailImageKey : detailImageKeys) {
            productImageStorageService.validateTempProductFileKey(detailImageKey);
            if (!fileKeys.add(detailImageKey)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Product image keys must not be duplicated");
            }
        }

        return new ArrayList<>(fileKeys);
    }

    private Map<String, String> createProductFileKeyMap(Long productId, List<String> tempFileKeys) {
        Map<String, String> fileKeyMap = new LinkedHashMap<>();
        for (String tempFileKey : tempFileKeys) {
            fileKeyMap.put(tempFileKey, productImageStorageService.toProductFileKey(productId, tempFileKey));
        }
        return fileKeyMap;
    }

    private void saveImages(Long productId, String mainProductFileKey, List<String> detailProductFileKeys) {
        List<ProductImage> productImages = new ArrayList<>();
        productImages.add(ProductImage.create(productId, mainProductFileKey, ProductImageType.MAIN, 0));

        for (int index = 0; index < detailProductFileKeys.size(); index++) {
            productImages.add(ProductImage.create(
                    productId,
                    detailProductFileKeys.get(index),
                    ProductImageType.DETAIL,
                    index + 1
            ));
        }

        productImageRepository.saveAll(productImages);
    }

    private void saveTags(Long productId, List<String> tags) {
        if (tags.isEmpty()) {
            return;
        }

        Map<String, Tag> tagByName = findOrCreateTags(tags);

        productTagRepository.saveAll(tags.stream()
                .map(tag -> ProductTag.create(productId, tagByName.get(tag).getId()))
                .toList());
    }

    private Map<String, Tag> findOrCreateTags(List<String> tagNames) {
        Map<String, Tag> tagByName = new HashMap<>();
        tagRepository.findByNameIn(tagNames)
                .forEach(tag -> tagByName.put(tag.getName(), tag));

        List<Tag> newTags = tagNames.stream()
                .filter(tagName -> !tagByName.containsKey(tagName))
                .map(Tag::create)
                .toList();

        tagRepository.saveAll(newTags)
                .forEach(tag -> tagByName.put(tag.getName(), tag));

        return tagByName;
    }

    private List<String> normalizeList(List<String> values) {
        if (values == null) {
            return List.of();
        }

        return values.stream()
                .filter(StringUtils::hasText)
                .map(String::trim)
                .distinct()
                .toList();
    }

    private String normalizeNullableText(String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }

        return value.trim();
    }

    private Map<Long, List<String>> getTagsByProductId(List<Long> productIds) {
        List<ProductTag> productTags = productTagRepository.findByProductIdIn(productIds);
        if (productTags.isEmpty()) {
            return Map.of();
        }

        Map<Long, String> tagNameById = new HashMap<>();
        tagRepository.findAllById(productTags.stream()
                        .map(ProductTag::getTagId)
                        .distinct()
                        .toList())
                .forEach(tag -> tagNameById.put(tag.getId(), tag.getName()));

        Map<Long, List<String>> tagsByProductId = new LinkedHashMap<>();
        for (ProductTag productTag : productTags) {
            String tagName = tagNameById.get(productTag.getTagId());
            if (!StringUtils.hasText(tagName)) {
                continue;
            }

            tagsByProductId
                    .computeIfAbsent(productTag.getProductId(), ignored -> new ArrayList<>())
                    .add(tagName);
        }

        return tagsByProductId;
    }

    private ProductSummaryResponse toSummaryResponse(
            Product product,
            String artist,
            List<ProductImage> images,
            List<String> tags
    ) {
        String mainImageKey = images.stream()
                .filter(image -> image.getType() == ProductImageType.MAIN)
                .map(ProductImage::getFileKey)
                .findFirst()
                .orElse(null);
        List<String> detailImageKeys = images.stream()
                .filter(image -> image.getType() == ProductImageType.DETAIL)
                .map(ProductImage::getFileKey)
                .toList();

        return new ProductSummaryResponse(
                product.getId(),
                product.getSellerId(),
                product.getName(),
                product.getDescription(),
                artist,
                product.getHeight(),
                product.getWidth(),
                product.getShape(),
                product.getMaterial(),
                tags,
                product.getPrice(),
                product.getStatus(),
                mainImageKey,
                productImageStorageService.createPresignedDownloadUrl(mainImageKey),
                List.of(),
                List.of(),
                detailImageKeys,
                detailImageKeys.stream()
                        .map(productImageStorageService::createPresignedDownloadUrl)
                        .toList(),
                product.getCreatedAt()
        );
    }
}
