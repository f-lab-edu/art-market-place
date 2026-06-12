package com.woobeee.artmarketplace.auth.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.woobeee.artmarketplace.auth.api.request.AddressCreateRequest;
import com.woobeee.artmarketplace.auth.api.response.AddressResponse;
import com.woobeee.artmarketplace.auth.entity.OwnerType;
import com.woobeee.artmarketplace.auth.exception.AuthRestControllerAdvice;
import com.woobeee.artmarketplace.auth.repository.BuyerRepository;
import com.woobeee.artmarketplace.auth.repository.SellerRepository;
import com.woobeee.artmarketplace.auth.service.AddressService;
import com.woobeee.artmarketplace.auth.token.TokenStore;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest({BuyerAddressController.class, SellerAddressController.class})
@Import(AuthRestControllerAdvice.class)
class AddressControllerTest {

    @Autowired
    private MockMvc mockMvc;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @MockitoBean
    private AddressService addressService;

    @MockitoBean
    private TokenStore tokenStore;

    @MockitoBean
    private BuyerRepository buyerRepository;

    @MockitoBean
    private SellerRepository sellerRepository;

    // ADDR-AC-04: recipientName 이 비어 있으면 생성은 400 을 반환한다(@NotBlank → MethodArgumentNotValidException).
    @Test
    void createWithBlankRecipientNameReturnsBadRequest() throws Exception {
        AddressCreateRequest invalid = new AddressCreateRequest(
                "Home", "  ", "010-1234-5678", "12345", "123 Main St", "Apt 1", false);

        mockMvc.perform(post("/api/buyers/{ownerId}/addresses", 1L)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(invalid)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.header.isSuccessful").value(false))
                .andExpect(jsonPath("$.header.message").value("Recipient name is required"));

        // 검증 실패 시 서비스에 위임하지 않는다.
        verify(addressService, never()).create(any(), any(), any());
    }

    // ADDR-AC-04: 필수 필드(address1)가 비어 있으면 생성은 400 을 반환한다.
    @Test
    void createWithBlankAddress1ReturnsBadRequest() throws Exception {
        AddressCreateRequest invalid = new AddressCreateRequest(
                "Home", "Alice", "010-1234-5678", "12345", "   ", "Apt 1", false);

        mockMvc.perform(post("/api/buyers/{ownerId}/addresses", 1L)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(invalid)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.header.message").value("Address1 is required"));

        verify(addressService, never()).create(any(), any(), any());
    }

    // ADDR-AC-15: buyers 경로는 AddressService 에 ownerType=BUYER 로 위임한다.
    @Test
    void buyersPathDelegatesWithOwnerTypeBuyer() throws Exception {
        AddressCreateRequest request = createRequest();
        when(addressService.create(eq(OwnerType.BUYER), eq(1L), any(AddressCreateRequest.class)))
                .thenReturn(response(100L, true));

        mockMvc.perform(post("/api/buyers/{ownerId}/addresses", 1L)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.header.isSuccessful").value(true))
                .andExpect(jsonPath("$.header.message").value("Address created"))
                .andExpect(jsonPath("$.data.id").value(100))
                .andExpect(jsonPath("$.data.isDefault").value(true));

        // 동일 로직을 ownerType=BUYER 로 위임. SELLER 로는 호출되지 않는다.
        verify(addressService).create(eq(OwnerType.BUYER), eq(1L), any(AddressCreateRequest.class));
        verify(addressService, never()).create(eq(OwnerType.SELLER), any(), any());
    }

    // ADDR-AC-15: sellers 경로는 동일 ownerId 라도 AddressService 에 ownerType=SELLER 로 위임한다.
    @Test
    void sellersPathDelegatesWithOwnerTypeSeller() throws Exception {
        AddressCreateRequest request = createRequest();
        when(addressService.create(eq(OwnerType.SELLER), eq(1L), any(AddressCreateRequest.class)))
                .thenReturn(response(200L, true));

        mockMvc.perform(post("/api/sellers/{ownerId}/addresses", 1L)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.id").value(200));

        // 같은 ownerId=1 이라도 sellers 경로는 SELLER 로만 위임. BUYER 로는 호출되지 않는다.
        verify(addressService).create(eq(OwnerType.SELLER), eq(1L), any(AddressCreateRequest.class));
        verify(addressService, never()).create(eq(OwnerType.BUYER), any(), any());
    }

    private AddressCreateRequest createRequest() {
        return new AddressCreateRequest(
                "Home", "Alice", "010-1234-5678", "12345", "123 Main St", "Apt 1", true);
    }

    private AddressResponse response(Long id, boolean isDefault) {
        LocalDateTime now = LocalDateTime.of(2026, 6, 12, 12, 0);
        return new AddressResponse(
                id, "Home", "Alice", "010-1234-5678", "12345", "123 Main St", "Apt 1", isDefault, now, now);
    }
}
