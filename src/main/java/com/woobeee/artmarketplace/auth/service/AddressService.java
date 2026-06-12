package com.woobeee.artmarketplace.auth.service;

import com.woobeee.artmarketplace.auth.api.request.AddressCreateRequest;
import com.woobeee.artmarketplace.auth.api.request.AddressUpdateRequest;
import com.woobeee.artmarketplace.auth.api.response.AddressResponse;
import com.woobeee.artmarketplace.auth.entity.Address;
import com.woobeee.artmarketplace.auth.entity.OwnerType;
import com.woobeee.artmarketplace.auth.repository.AddressRepository;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@RequiredArgsConstructor
public class AddressService {

    private final AddressRepository addressRepository;

    @Transactional(readOnly = true)
    public List<AddressResponse> list(OwnerType ownerType, Long ownerId) {
        return addressRepository
                .findOwnedOrderedByDefaultAndRecent(ownerId, ownerType.name())
                .stream()
                .map(AddressResponse::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public AddressResponse get(OwnerType ownerType, Long ownerId, Long addressId) {
        return AddressResponse.from(findOwnedOrThrow(ownerType, ownerId, addressId));
    }

    @Transactional
    public AddressResponse create(OwnerType ownerType, Long ownerId, AddressCreateRequest req) {
        boolean hasExisting = addressRepository.existsByOwnerIdAndOwnerType(ownerId, ownerType);

        // 첫 배송지는 자동 기본. 이후엔 요청 isDefault를 따른다.
        boolean makeDefault = !hasExisting || req.isDefault();

        if (hasExisting && makeDefault) {
            clearCurrentDefault(ownerType, ownerId);
        }

        Address address = Address.create(
                ownerType,
                ownerId,
                req.name(),
                req.recipientName(),
                req.phoneNumber(),
                req.zipcode(),
                req.address1(),
                req.address2(),
                makeDefault
        );

        return AddressResponse.from(addressRepository.save(address));
    }

    @Transactional
    public AddressResponse update(OwnerType ownerType, Long ownerId, Long addressId, AddressUpdateRequest req) {
        Address address = findOwnedOrThrow(ownerType, ownerId, addressId);

        address.update(
                req.name(),
                req.recipientName(),
                req.phoneNumber(),
                req.zipcode(),
                req.address1(),
                req.address2()
        );

        // isDefault=true로의 전환이면 기존 기본 해제 후 본인 기본 지정.
        if (req.isDefault() && !address.isDefault()) {
            clearCurrentDefault(ownerType, ownerId);
            address.markDefault();
        }

        return AddressResponse.from(address);
    }

    @Transactional
    public void delete(OwnerType ownerType, Long ownerId, Long addressId) {
        Address address = findOwnedOrThrow(ownerType, ownerId, addressId);
        boolean wasDefault = address.isDefault();

        addressRepository.delete(address);

        if (wasDefault) {
            // 남은 것 중 가장 최근 1건을 기본으로 승격. 없으면 기본 없음.
            addressRepository
                    .findPromotionCandidate(ownerId, ownerType.name(), addressId)
                    .ifPresent(Address::markDefault);
        }
    }

    @Transactional
    public AddressResponse setDefault(OwnerType ownerType, Long ownerId, Long addressId) {
        Address address = findOwnedOrThrow(ownerType, ownerId, addressId);

        // 기존 기본 해제 후 대상 지정 — 이미 기본이어도 정확히 1개 보장(멱등).
        clearCurrentDefault(ownerType, ownerId);
        address.markDefault();

        return AddressResponse.from(address);
    }

    private Address findOwnedOrThrow(OwnerType ownerType, Long ownerId, Long addressId) {
        return addressRepository
                .findByIdAndOwnerIdAndOwnerType(addressId, ownerId, ownerType)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Address not found"));
    }

    private void clearCurrentDefault(OwnerType ownerType, Long ownerId) {
        Optional<Address> current =
                addressRepository.findByOwnerIdAndOwnerTypeAndIsDefaultTrue(ownerId, ownerType);
        current.ifPresent(Address::clearDefault);
    }
}
