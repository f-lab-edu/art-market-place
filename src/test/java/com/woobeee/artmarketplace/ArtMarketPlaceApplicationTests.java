package com.woobeee.artmarketplace;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import com.woobeee.artmarketplace.auth.service.AuthService;
import com.woobeee.artmarketplace.auth.service.TokenService;
import com.woobeee.artmarketplace.auth.repository.BuyerRepository;
import com.woobeee.artmarketplace.auth.repository.SellerRepository;
import com.woobeee.artmarketplace.auth.token.TokenStore;
import com.woobeee.artmarketplace.blog.repository.CategoryRepository;
import com.woobeee.artmarketplace.blog.repository.CommentRepository;
import com.woobeee.artmarketplace.blog.repository.LikeRepository;
import com.woobeee.artmarketplace.blog.repository.PostRepository;
import com.woobeee.artmarketplace.cart.service.CartService;
import com.woobeee.artmarketplace.cart.service.CartMergeService;
import com.woobeee.artmarketplace.product.service.ProductImageStorageService;
import com.woobeee.artmarketplace.product.service.ProductService;
import com.querydsl.jpa.impl.JPAQueryFactory;

@SpringBootTest
@ImportAutoConfiguration(exclude = {
        DataSourceAutoConfiguration.class,
        HibernateJpaAutoConfiguration.class
})
class ArtMarketPlaceApplicationTests {
    @MockitoBean
    private AuthService authService;

    @MockitoBean
    private TokenService tokenService;

    @MockitoBean
    private ProductImageStorageService productImageStorageService;

    @MockitoBean
    private ProductService productService;

    @MockitoBean
    private CartService cartService;

    @MockitoBean
    private CartMergeService cartMergeService;

    @MockitoBean
    private TokenStore tokenStore;

    @MockitoBean
    private BuyerRepository buyerRepository;

    @MockitoBean
    private SellerRepository sellerRepository;

    @MockitoBean
    private CategoryRepository categoryRepository;

    @MockitoBean
    private PostRepository postRepository;

    @MockitoBean
    private CommentRepository commentRepository;

    @MockitoBean
    private LikeRepository likeRepository;

    @MockitoBean
    private JPAQueryFactory jpaQueryFactory;

    @Test
    void contextLoads() {
    }
}
