package com.woobeee.artmarketplace.auth.api.response;

import com.woobeee.artmarketplace.auth.entity.Address;
import java.time.LocalDateTime;

public record AddressResponse(
        Long id,
        String name,
        String recipientName,
        String phoneNumber,
        String zipcode,
        String address1,
        String address2,
        boolean isDefault,
        LocalDateTime createdAt,
        LocalDateTime updatedAt
) {
    public static AddressResponse from(Address address) {
        return new AddressResponse(
                address.getId(),
                address.getName(),
                address.getRecipientName(),
                address.getPhoneNumber(),
                address.getZipcode(),
                address.getAddress1(),
                address.getAddress2(),
                address.isDefault(),
                address.getCreatedAt(),
                address.getUpdatedAt()
        );
    }
}
