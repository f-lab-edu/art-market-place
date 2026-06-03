package com.woobeee.artmarketplace.cart.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.woobeee.artmarketplace.auth.repository.BuyerRepository;
import com.woobeee.artmarketplace.auth.repository.SellerRepository;
import com.woobeee.artmarketplace.auth.token.TokenStore;
import com.woobeee.artmarketplace.cart.api.request.CartProductAddRequest;
import com.woobeee.artmarketplace.cart.api.response.CartProductResponse;
import com.woobeee.artmarketplace.cart.api.response.CartResponse;
import com.woobeee.artmarketplace.cart.entity.CartStatus;
import com.woobeee.artmarketplace.cart.exception.CartRestControllerAdvice;
import com.woobeee.artmarketplace.cart.service.CartService;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(CartController.class)
@Import(CartRestControllerAdvice.class)
class CartControllerTest {
    @Autowired
    private MockMvc mockMvc;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @MockitoBean
    private CartService cartService;

    @MockitoBean
    private TokenStore tokenStore;

    @MockitoBean
    private BuyerRepository buyerRepository;

    @MockitoBean
    private SellerRepository sellerRepository;

    @Test
    void getCartReturnsCartResponse() throws Exception {
        CartResponse response = response(CartStatus.ACTIVE);
        when(cartService.getCart(1L, 10L)).thenReturn(response);

        mockMvc.perform(get("/api/buyers/{buyerId}/carts/{cartId}", 1L, 10L))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.header.isSuccessful").value(true))
                .andExpect(jsonPath("$.header.message").value("Cart fetched"))
                .andExpect(jsonPath("$.data.cartId").value(10))
                .andExpect(jsonPath("$.data.buyerId").value(1))
                .andExpect(jsonPath("$.data.status").value("ACTIVE"))
                .andExpect(jsonPath("$.data.products[0].productId").value(99));

        verify(cartService).getCart(1L, 10L);
    }

    @Test
    void addProductReturnsCreatedCartResponse() throws Exception {
        CartProductAddRequest request = new CartProductAddRequest(99L);
        CartResponse response = response(CartStatus.ACTIVE);
        when(cartService.addProduct(eq(1L), eq(0L), eq(request))).thenReturn(response);

        mockMvc.perform(post("/api/buyers/{buyerId}/carts/{cartId}", 1L, 0L)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.header.isSuccessful").value(true))
                .andExpect(jsonPath("$.header.message").value("Product added to cart"))
                .andExpect(jsonPath("$.data.cartId").value(10))
                .andExpect(jsonPath("$.data.products[0].productId").value(99));

        verify(cartService).addProduct(1L, 0L, request);
    }

    @Test
    void deleteProductReturnsCartResponse() throws Exception {
        CartResponse response = response(CartStatus.ACTIVE);
        when(cartService.deleteProduct(1L, 10L, 99L)).thenReturn(response);

        mockMvc.perform(delete("/api/buyers/{buyerId}/carts/{cartId}/products/{productId}", 1L, 10L, 99L))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.header.isSuccessful").value(true))
                .andExpect(jsonPath("$.header.message").value("Product removed from cart"));

        verify(cartService).deleteProduct(1L, 10L, 99L);
    }

    private CartResponse response(CartStatus status) {
        LocalDateTime now = LocalDateTime.of(2026, 5, 24, 12, 0);
        return new CartResponse(
                10L,
                1L,
                null,
                status,
                now.plusMinutes(20),
                now,
                now,
                List.of(new CartProductResponse(20L, 99L, now, now))
        );
    }
}
