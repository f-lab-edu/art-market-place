package com.woobeee.artmarketplace.product.repository;

import com.querydsl.core.BooleanBuilder;
import com.querydsl.core.types.dsl.BooleanExpression;
import com.querydsl.jpa.impl.JPAQueryFactory;
import com.woobeee.artmarketplace.auth.entity.QSeller;
import com.woobeee.artmarketplace.product.entity.Product;
import com.woobeee.artmarketplace.product.entity.QProduct;
import com.woobeee.artmarketplace.product.entity.QProductTag;
import com.woobeee.artmarketplace.product.entity.QTag;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Repository;
import org.springframework.util.StringUtils;

@Repository
@RequiredArgsConstructor
public class ProductQueryRepositoryImpl implements ProductQueryRepository {
    private final JPAQueryFactory queryFactory;

    @Override
    public Page<Product> searchActiveProducts(String keyword, String artist, String tag, Pageable pageable) {
        QProduct product = QProduct.product;
        BooleanBuilder conditions = activeProductConditions(keyword, artist, tag);

        List<Product> contents = queryFactory
                .selectFrom(product)
                .where(conditions)
                .orderBy(product.createdAt.desc(), product.id.desc())
                .offset(pageable.getOffset())
                .limit(pageable.getPageSize())
                .fetch();

        Long total = queryFactory
                .select(product.count())
                .from(product)
                .where(conditions)
                .fetchOne();

        return new PageImpl<>(contents, pageable, total == null ? 0 : total);
    }

    private BooleanBuilder activeProductConditions(String keyword, String artist, String tag) {
        QProduct product = QProduct.product;
        QSeller seller = QSeller.seller;
        QProductTag productTag = QProductTag.productTag;
        QTag tagEntity = QTag.tag;

        BooleanBuilder conditions = new BooleanBuilder(product.active.isTrue());
        if (StringUtils.hasText(keyword)) {
            String trimmedKeyword = keyword.trim();
            conditions.and(product.name.containsIgnoreCase(trimmedKeyword)
                    .or(product.description.containsIgnoreCase(trimmedKeyword))
                    .or(product.height.containsIgnoreCase(trimmedKeyword))
                    .or(product.width.containsIgnoreCase(trimmedKeyword))
                    .or(product.shape.containsIgnoreCase(trimmedKeyword))
                    .or(product.material.containsIgnoreCase(trimmedKeyword))
                    .or(sellerNicknameContains(trimmedKeyword, product, seller))
                    .or(tagNameContains(trimmedKeyword, product, productTag, tagEntity)));
        }
        if (StringUtils.hasText(artist)) {
            conditions.and(sellerNicknameContains(artist.trim(), product, seller));
        }
        if (StringUtils.hasText(tag)) {
            conditions.and(tagNameContains(tag.trim(), product, productTag, tagEntity));
        }

        return conditions;
    }

    private BooleanExpression sellerNicknameContains(String keyword, QProduct product, QSeller seller) {
        return queryFactory
                .selectOne()
                .from(seller)
                .where(
                        seller.id.eq(product.sellerId),
                        seller.nickname.containsIgnoreCase(keyword)
                )
                .exists();
    }

    private BooleanExpression tagNameContains(String keyword, QProduct product, QProductTag productTag, QTag tagEntity) {
        return queryFactory
                .selectOne()
                .from(productTag, tagEntity)
                .where(
                        productTag.productId.eq(product.id),
                        tagEntity.id.eq(productTag.tagId),
                        tagEntity.name.containsIgnoreCase(keyword)
                )
                .exists();
    }
}
