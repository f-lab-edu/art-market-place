package com.woobeee.artmarketplace.auth.controller;

import com.woobeee.artmarketplace.auth.api.ApiResponse;
import com.woobeee.artmarketplace.auth.api.request.AddressCreateRequest;
import com.woobeee.artmarketplace.auth.api.request.AddressUpdateRequest;
import com.woobeee.artmarketplace.auth.api.response.AddressResponse;
import com.woobeee.artmarketplace.auth.entity.OwnerType;
import com.woobeee.artmarketplace.auth.service.AddressService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/sellers/{ownerId}/addresses")
@Tag(name = "Seller Address Controller", description = "판매자 배송지 컨트롤러")
@RequiredArgsConstructor
public class SellerAddressController {

    private static final OwnerType OWNER_TYPE = OwnerType.SELLER;

    private final AddressService addressService;

    @GetMapping
    @Operation(summary = "배송지 목록 조회", description = "판매자 배송지를 기본배송지 우선, 최신순으로 조회합니다.")
    public ApiResponse<List<AddressResponse>> list(@PathVariable Long ownerId) {
        List<AddressResponse> response = addressService.list(OWNER_TYPE, ownerId);
        return ApiResponse.success(response, "Addresses fetched");
    }

    @GetMapping("/{addressId}")
    @Operation(summary = "배송지 단건 조회", description = "판매자 배송지 1건을 조회합니다. 소유자 불일치/미존재는 404.")
    public ApiResponse<AddressResponse> get(
            @PathVariable Long ownerId,
            @PathVariable Long addressId
    ) {
        AddressResponse response = addressService.get(OWNER_TYPE, ownerId, addressId);
        return ApiResponse.success(response, "Address fetched");
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "배송지 생성", description = "판매자 배송지를 생성합니다. 첫 배송지는 자동으로 기본배송지가 됩니다.")
    public ApiResponse<AddressResponse> create(
            @PathVariable Long ownerId,
            @Valid @RequestBody AddressCreateRequest request
    ) {
        AddressResponse response = addressService.create(OWNER_TYPE, ownerId, request);
        return ApiResponse.createSuccess(response, "Address created");
    }

    @PutMapping("/{addressId}")
    @Operation(summary = "배송지 수정", description = "판매자 배송지를 수정합니다. 소유자 불일치/미존재는 404.")
    public ApiResponse<AddressResponse> update(
            @PathVariable Long ownerId,
            @PathVariable Long addressId,
            @Valid @RequestBody AddressUpdateRequest request
    ) {
        AddressResponse response = addressService.update(OWNER_TYPE, ownerId, addressId, request);
        return ApiResponse.success(response, "Address updated");
    }

    @DeleteMapping("/{addressId}")
    @Operation(summary = "배송지 삭제", description = "판매자 배송지를 삭제합니다. 기본배송지 삭제 시 가장 최근 배송지가 기본으로 승격됩니다.")
    public ApiResponse<AddressResponse> delete(
            @PathVariable Long ownerId,
            @PathVariable Long addressId
    ) {
        addressService.delete(OWNER_TYPE, ownerId, addressId);
        return ApiResponse.deleteSuccess(null, "Address deleted");
    }

    @PatchMapping("/{addressId}/default")
    @Operation(summary = "기본배송지 지정", description = "판매자 배송지를 기본배송지로 지정합니다. 기존 기본은 해제됩니다.")
    public ApiResponse<AddressResponse> setDefault(
            @PathVariable Long ownerId,
            @PathVariable Long addressId
    ) {
        AddressResponse response = addressService.setDefault(OWNER_TYPE, ownerId, addressId);
        return ApiResponse.success(response, "Default address set");
    }
}
