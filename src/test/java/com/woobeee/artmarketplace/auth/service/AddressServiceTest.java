package com.woobeee.artmarketplace.auth.service;

import com.woobeee.artmarketplace.auth.api.request.AddressCreateRequest;
import com.woobeee.artmarketplace.auth.api.request.AddressUpdateRequest;
import com.woobeee.artmarketplace.auth.api.response.AddressResponse;
import com.woobeee.artmarketplace.auth.entity.Address;
import com.woobeee.artmarketplace.auth.entity.OwnerType;
import com.woobeee.artmarketplace.auth.repository.AddressRepository;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AddressServiceTest {

    @Mock
    private AddressRepository addressRepository;

    @InjectMocks
    private AddressService addressService;

    // ADDR-AC-01: 회원이 첫 배송지를 생성하면 isDefault=true 인 기본배송지로 저장한다.
    @Test
    void createFirstAddressStoresAsDefault() {
        when(addressRepository.existsByOwnerIdAndOwnerType(1L, OwnerType.BUYER)).thenReturn(false);
        when(addressRepository.save(any(Address.class))).thenAnswer(savedWithId(10L));

        AddressResponse response = addressService.create(OwnerType.BUYER, 1L, createRequest(false));

        // 요청 isDefault=false 여도 첫 배송지면 자동으로 기본배송지가 된다.
        assertThat(response.isDefault()).isTrue();
        ArgumentCaptor<Address> captor = ArgumentCaptor.forClass(Address.class);
        verify(addressRepository).save(captor.capture());
        assertThat(captor.getValue().isDefault()).isTrue();
        assertThat(captor.getValue().getOwnerId()).isEqualTo(1L);
        assertThat(captor.getValue().getOwnerType()).isEqualTo(OwnerType.BUYER);
        // 첫 배송지이므로 기존 기본 해제 조회를 하지 않는다.
        verify(addressRepository, never()).findByOwnerIdAndOwnerTypeAndIsDefaultTrue(any(), any());
    }

    // ADDR-AC-02: 이미 배송지가 있는 회원이 isDefault=false 로 생성하면 기존 기본 유지, 새 배송지는 비기본 저장.
    @Test
    void createNonDefaultWhenAlreadyHasAddressesKeepsExistingDefault() {
        when(addressRepository.existsByOwnerIdAndOwnerType(1L, OwnerType.BUYER)).thenReturn(true);
        when(addressRepository.save(any(Address.class))).thenAnswer(savedWithId(11L));

        AddressResponse response = addressService.create(OwnerType.BUYER, 1L, createRequest(false));

        assertThat(response.isDefault()).isFalse();
        ArgumentCaptor<Address> captor = ArgumentCaptor.forClass(Address.class);
        verify(addressRepository).save(captor.capture());
        assertThat(captor.getValue().isDefault()).isFalse();
        // 비기본 생성이므로 기존 기본을 해제하지 않는다.
        verify(addressRepository, never()).findByOwnerIdAndOwnerTypeAndIsDefaultTrue(any(), any());
    }

    // ADDR-AC-03: 이미 기본이 있는 회원이 isDefault=true 로 생성하면 기존 기본 해제 후 새 배송지를 기본으로 저장(정확히 1개).
    @Test
    void createDefaultWhenAlreadyHasDefaultClearsExistingDefault() {
        Address existingDefault = defaultAddress(5L, OwnerType.BUYER, 1L);
        when(addressRepository.existsByOwnerIdAndOwnerType(1L, OwnerType.BUYER)).thenReturn(true);
        when(addressRepository.findByOwnerIdAndOwnerTypeAndIsDefaultTrue(1L, OwnerType.BUYER))
                .thenReturn(Optional.of(existingDefault));
        when(addressRepository.save(any(Address.class))).thenAnswer(savedWithId(12L));

        AddressResponse response = addressService.create(OwnerType.BUYER, 1L, createRequest(true));

        // 기존 기본은 해제되고 새 배송지가 기본이 된다.
        assertThat(existingDefault.isDefault()).isFalse();
        assertThat(response.isDefault()).isTrue();
        ArgumentCaptor<Address> captor = ArgumentCaptor.forClass(Address.class);
        verify(addressRepository).save(captor.capture());
        assertThat(captor.getValue().isDefault()).isTrue();
    }

    // ADDR-AC-05: 비기본 배송지에 기본 지정하면 그 배송지를 기본으로 만들고 기존 기본을 해제한다.
    @Test
    void setDefaultOnNonDefaultPromotesItAndClearsExistingDefault() {
        Address target = nonDefaultAddress(7L, OwnerType.BUYER, 1L);
        Address existingDefault = defaultAddress(5L, OwnerType.BUYER, 1L);
        when(addressRepository.findByIdAndOwnerIdAndOwnerType(7L, 1L, OwnerType.BUYER))
                .thenReturn(Optional.of(target));
        when(addressRepository.findByOwnerIdAndOwnerTypeAndIsDefaultTrue(1L, OwnerType.BUYER))
                .thenReturn(Optional.of(existingDefault));

        AddressResponse response = addressService.setDefault(OwnerType.BUYER, 1L, 7L);

        assertThat(response.id()).isEqualTo(7L);
        assertThat(response.isDefault()).isTrue();
        assertThat(target.isDefault()).isTrue();
        assertThat(existingDefault.isDefault()).isFalse();
    }

    // ADDR-AC-06: 이미 기본인 배송지에 기본 지정을 해도 회원당 기본은 정확히 1개로 유지된다(멱등).
    @Test
    void setDefaultOnAlreadyDefaultStaysDefaultIdempotently() {
        Address target = defaultAddress(5L, OwnerType.BUYER, 1L);
        when(addressRepository.findByIdAndOwnerIdAndOwnerType(5L, 1L, OwnerType.BUYER))
                .thenReturn(Optional.of(target));
        // 이미 기본인 자기 자신이 현재 기본으로 조회되어 해제 후 재지정된다.
        when(addressRepository.findByOwnerIdAndOwnerTypeAndIsDefaultTrue(1L, OwnerType.BUYER))
                .thenReturn(Optional.of(target));

        AddressResponse response = addressService.setDefault(OwnerType.BUYER, 1L, 5L);

        // clearDefault 후 markDefault 가 동일 대상에 적용되어 결과적으로 기본 1개 유지.
        assertThat(response.id()).isEqualTo(5L);
        assertThat(response.isDefault()).isTrue();
        assertThat(target.isDefault()).isTrue();
    }

    // ADDR-AC-07: 기본배송지를 삭제하면 남은 배송지 중 가장 최근 것을 기본으로 승격한다.
    @Test
    void deleteDefaultPromotesMostRecentRemainingAddress() {
        Address toDelete = defaultAddress(5L, OwnerType.BUYER, 1L);
        Address candidate = nonDefaultAddress(8L, OwnerType.BUYER, 1L);
        when(addressRepository.findByIdAndOwnerIdAndOwnerType(5L, 1L, OwnerType.BUYER))
                .thenReturn(Optional.of(toDelete));
        when(addressRepository.findPromotionCandidate(1L, OwnerType.BUYER.name(), 5L))
                .thenReturn(Optional.of(candidate));

        addressService.delete(OwnerType.BUYER, 1L, 5L);

        verify(addressRepository).delete(toDelete);
        // 가장 최근 후보가 기본으로 승격된다.
        assertThat(candidate.isDefault()).isTrue();
    }

    // ADDR-AC-08: 마지막 남은(유일한) 기본배송지를 삭제하면 회원에게 기본배송지가 없는 상태가 된다.
    @Test
    void deleteLastDefaultLeavesNoDefault() {
        Address toDelete = defaultAddress(5L, OwnerType.BUYER, 1L);
        when(addressRepository.findByIdAndOwnerIdAndOwnerType(5L, 1L, OwnerType.BUYER))
                .thenReturn(Optional.of(toDelete));
        // 남은 후보가 없다.
        when(addressRepository.findPromotionCandidate(1L, OwnerType.BUYER.name(), 5L))
                .thenReturn(Optional.empty());

        addressService.delete(OwnerType.BUYER, 1L, 5L);

        verify(addressRepository).delete(toDelete);
        // 승격 후보가 없으므로 어떤 배송지도 기본으로 지정되지 않는다(기본 없음).
        verify(addressRepository).findPromotionCandidate(1L, OwnerType.BUYER.name(), 5L);
    }

    // ADDR-AC-09: 비기본 배송지를 삭제하면 기존 기본배송지는 그대로 유지된다.
    @Test
    void deleteNonDefaultKeepsExistingDefault() {
        Address toDelete = nonDefaultAddress(8L, OwnerType.BUYER, 1L);
        when(addressRepository.findByIdAndOwnerIdAndOwnerType(8L, 1L, OwnerType.BUYER))
                .thenReturn(Optional.of(toDelete));

        addressService.delete(OwnerType.BUYER, 1L, 8L);

        verify(addressRepository).delete(toDelete);
        // 비기본 삭제이므로 승격 후보 조회 자체가 일어나지 않는다(기존 기본 유지).
        verify(addressRepository, never()).findPromotionCandidate(any(), any(), any());
    }

    // ADDR-AC-10: 목록 조회는 기본배송지를 가장 앞에, 그 외에는 최신순으로 정렬해 반환한다.
    @Test
    void listReturnsDefaultFirstThenMostRecentOrder() {
        Address defaultAddr = defaultAddress(5L, OwnerType.BUYER, 1L);
        Address recent = nonDefaultAddress(9L, OwnerType.BUYER, 1L);
        Address older = nonDefaultAddress(8L, OwnerType.BUYER, 1L);
        // 리포지토리 네이티브 쿼리가 이미 기본 우선·최신순으로 정렬해 반환한다.
        when(addressRepository.findOwnedOrderedByDefaultAndRecent(1L, OwnerType.BUYER.name()))
                .thenReturn(List.of(defaultAddr, recent, older));

        List<AddressResponse> result = addressService.list(OwnerType.BUYER, 1L);

        assertThat(result).extracting(AddressResponse::id).containsExactly(5L, 9L, 8L);
        assertThat(result.get(0).isDefault()).isTrue();
        // 소유자 격리·정렬 쿼리를 ownerType name() 문자열로 호출한다.
        verify(addressRepository).findOwnedOrderedByDefaultAndRecent(1L, "BUYER");
    }

    // ADDR-AC-11: 다른 회원 소유의 addressId 를 조회/수정/삭제/기본지정하면 404 를 반환한다(소유자 불일치).
    @Test
    void accessOtherOwnersAddressReturnsNotFound() {
        // 소유자 불일치는 findByIdAndOwnerIdAndOwnerType 가 empty 로 표현된다.
        when(addressRepository.findByIdAndOwnerIdAndOwnerType(7L, 1L, OwnerType.BUYER))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> addressService.get(OwnerType.BUYER, 1L, 7L))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("404 NOT_FOUND")
                .hasMessageContaining("Address not found");

        assertThatThrownBy(() -> addressService.update(OwnerType.BUYER, 1L, 7L, updateRequest(false)))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("404 NOT_FOUND");

        assertThatThrownBy(() -> addressService.delete(OwnerType.BUYER, 1L, 7L))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("404 NOT_FOUND");

        assertThatThrownBy(() -> addressService.setDefault(OwnerType.BUYER, 1L, 7L))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("404 NOT_FOUND");

        verify(addressRepository, never()).delete(any(Address.class));
    }

    // ADDR-AC-12: 존재하지 않는 addressId 를 조회/수정/삭제/기본지정하면 404 를 반환한다.
    @Test
    void accessMissingAddressReturnsNotFound() {
        when(addressRepository.findByIdAndOwnerIdAndOwnerType(999L, 1L, OwnerType.BUYER))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> addressService.get(OwnerType.BUYER, 1L, 999L))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(ex -> assertThat(((ResponseStatusException) ex).getStatusCode())
                        .isEqualTo(HttpStatus.NOT_FOUND));
    }

    // ADDR-AC-13: sellers 경로로 생성한 배송지는 buyers 경로(동일 ownerId)에서 조회되지 않는다(ownerType 격리).
    @Test
    void addressIsolatedByOwnerTypeForSameOwnerId() {
        // SELLER 로 생성된 배송지가 있어도 BUYER 범위 조회/단건 조회에는 잡히지 않는다.
        when(addressRepository.findOwnedOrderedByDefaultAndRecent(1L, OwnerType.BUYER.name()))
                .thenReturn(List.of());
        when(addressRepository.findByIdAndOwnerIdAndOwnerType(5L, 1L, OwnerType.BUYER))
                .thenReturn(Optional.empty());

        List<AddressResponse> buyerList = addressService.list(OwnerType.BUYER, 1L);

        assertThat(buyerList).isEmpty();
        assertThatThrownBy(() -> addressService.get(OwnerType.BUYER, 1L, 5L))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("404 NOT_FOUND");
        // 조회는 BUYER ownerType 으로만 격리되어 위임된다.
        verify(addressRepository).findOwnedOrderedByDefaultAndRecent(1L, "BUYER");
        verify(addressRepository).findByIdAndOwnerIdAndOwnerType(5L, 1L, OwnerType.BUYER);
    }

    // ADDR-AC-14: 배송지를 수정하면 변경 필드를 반영하고 updatedAt 을 갱신한다.
    @Test
    void updateAppliesChangedFieldsAndRefreshesUpdatedAt() {
        Address address = nonDefaultAddress(8L, OwnerType.BUYER, 1L);
        LocalDateTime originalUpdatedAt = LocalDateTime.now().minusDays(1);
        ReflectionTestUtils.setField(address, "updatedAt", originalUpdatedAt);
        when(addressRepository.findByIdAndOwnerIdAndOwnerType(8L, 1L, OwnerType.BUYER))
                .thenReturn(Optional.of(address));

        AddressUpdateRequest req = new AddressUpdateRequest(
                "Office", "Bob", "010-9999-8888", "54321", "456 New Road", "5F", false);
        AddressResponse response = addressService.update(OwnerType.BUYER, 1L, 8L, req);

        // 변경 필드 반영.
        assertThat(response.name()).isEqualTo("Office");
        assertThat(response.recipientName()).isEqualTo("Bob");
        assertThat(response.phoneNumber()).isEqualTo("010-9999-8888");
        assertThat(response.zipcode()).isEqualTo("54321");
        assertThat(response.address1()).isEqualTo("456 New Road");
        assertThat(response.address2()).isEqualTo("5F");
        // updatedAt 갱신.
        assertThat(address.getUpdatedAt()).isAfter(originalUpdatedAt);
        // 비기본→비기본 수정이므로 기본 해제 로직은 동작하지 않는다.
        verify(addressRepository, never()).findByOwnerIdAndOwnerTypeAndIsDefaultTrue(any(), any());
    }

    // ADDR-AC-14 (보강): isDefault=true 로의 전환 수정 시 기존 기본을 해제하고 본인을 기본으로 만든다.
    @Test
    void updateWithDefaultTransitionClearsExistingDefault() {
        Address target = nonDefaultAddress(8L, OwnerType.BUYER, 1L);
        Address existingDefault = defaultAddress(5L, OwnerType.BUYER, 1L);
        when(addressRepository.findByIdAndOwnerIdAndOwnerType(8L, 1L, OwnerType.BUYER))
                .thenReturn(Optional.of(target));
        when(addressRepository.findByOwnerIdAndOwnerTypeAndIsDefaultTrue(1L, OwnerType.BUYER))
                .thenReturn(Optional.of(existingDefault));

        AddressResponse response = addressService.update(OwnerType.BUYER, 1L, 8L, updateRequest(true));

        assertThat(response.isDefault()).isTrue();
        assertThat(target.isDefault()).isTrue();
        assertThat(existingDefault.isDefault()).isFalse();
    }

    // --- fixtures / helpers (CartServiceTest 스타일: ReflectionTestUtils 로 id 주입) ---

    private static org.mockito.stubbing.Answer<Address> savedWithId(Long id) {
        return invocation -> {
            Address saved = invocation.getArgument(0);
            ReflectionTestUtils.setField(saved, "id", id);
            return saved;
        };
    }

    private AddressCreateRequest createRequest(boolean isDefault) {
        return new AddressCreateRequest(
                "Home", "Alice", "010-1234-5678", "12345", "123 Main St", "Apt 1", isDefault);
    }

    private AddressUpdateRequest updateRequest(boolean isDefault) {
        return new AddressUpdateRequest(
                "Home", "Alice", "010-1234-5678", "12345", "123 Main St", "Apt 1", isDefault);
    }

    private Address defaultAddress(Long id, OwnerType ownerType, Long ownerId) {
        return ownedAddress(id, ownerType, ownerId, true);
    }

    private Address nonDefaultAddress(Long id, OwnerType ownerType, Long ownerId) {
        return ownedAddress(id, ownerType, ownerId, false);
    }

    private Address ownedAddress(Long id, OwnerType ownerType, Long ownerId, boolean isDefault) {
        Address address = Address.create(
                ownerType, ownerId, "Home", "Alice", "010-1234-5678", "12345", "123 Main St", "Apt 1", isDefault);
        ReflectionTestUtils.setField(address, "id", id);
        return address;
    }
}
