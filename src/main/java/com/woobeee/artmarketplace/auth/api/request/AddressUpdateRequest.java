package com.woobeee.artmarketplace.auth.api.request;

import jakarta.validation.constraints.NotBlank;

public record AddressUpdateRequest(
        String name,
        @NotBlank(message = "Recipient name is required")
        String recipientName,
        @NotBlank(message = "Phone number is required")
        String phoneNumber,
        @NotBlank(message = "Zipcode is required")
        String zipcode,
        @NotBlank(message = "Address1 is required")
        String address1,
        String address2,
        boolean isDefault
) {
}
