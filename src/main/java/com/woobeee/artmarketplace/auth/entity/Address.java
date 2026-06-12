package com.woobeee.artmarketplace.auth.entity;

import java.time.LocalDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@Entity
@Table(name = "address")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Address {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String name;            // 배송지 별칭 (선택)

    @Column(nullable = false)
    private String recipientName;   // 수령인

    @Column(nullable = false)
    private String phoneNumber;

    @Column(nullable = false)
    private String zipcode;

    @Column(nullable = false)
    private String address1;        // 도로명 주소

    private String address2;        // 상세 주소 (선택)

    @Column(nullable = false)
    private boolean isDefault;

    @Column(nullable = false)
    private Long ownerId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private OwnerType ownerType;

    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    @Builder
    private Address(
            String name,
            String recipientName,
            String phoneNumber,
            String zipcode,
            String address1,
            String address2,
            boolean isDefault,
            Long ownerId,
            OwnerType ownerType,
            LocalDateTime createdAt,
            LocalDateTime updatedAt
    ) {
        this.name = name;
        this.recipientName = recipientName;
        this.phoneNumber = phoneNumber;
        this.zipcode = zipcode;
        this.address1 = address1;
        this.address2 = address2;
        this.isDefault = isDefault;
        this.ownerId = ownerId;
        this.ownerType = ownerType;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
    }

    public static Address create(
            OwnerType ownerType,
            Long ownerId,
            String name,
            String recipientName,
            String phoneNumber,
            String zipcode,
            String address1,
            String address2,
            boolean isDefault
    ) {
        LocalDateTime now = LocalDateTime.now();
        return Address.builder()
                .ownerType(ownerType)
                .ownerId(ownerId)
                .name(name)
                .recipientName(recipientName)
                .phoneNumber(phoneNumber)
                .zipcode(zipcode)
                .address1(address1)
                .address2(address2)
                .isDefault(isDefault)
                .createdAt(now)
                .updatedAt(now)
                .build();
    }

    public void update(
            String name,
            String recipientName,
            String phoneNumber,
            String zipcode,
            String address1,
            String address2
    ) {
        this.name = name;
        this.recipientName = recipientName;
        this.phoneNumber = phoneNumber;
        this.zipcode = zipcode;
        this.address1 = address1;
        this.address2 = address2;
        this.updatedAt = LocalDateTime.now();
    }

    public void markDefault() {
        this.isDefault = true;
        this.updatedAt = LocalDateTime.now();
    }

    public void clearDefault() {
        this.isDefault = false;
        this.updatedAt = LocalDateTime.now();
    }
}
