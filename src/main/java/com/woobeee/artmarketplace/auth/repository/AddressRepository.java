package com.woobeee.artmarketplace.auth.repository;

import com.woobeee.artmarketplace.auth.entity.Address;
import com.woobeee.artmarketplace.auth.entity.OwnerType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AddressRepository extends JpaRepository<Address, Long> {

    Optional<Address> findByIdAndOwnerIdAndOwnerType(Long id, Long ownerId, OwnerType ownerType);

    boolean existsByOwnerIdAndOwnerType(Long ownerId, OwnerType ownerType);

    Optional<Address> findByOwnerIdAndOwnerTypeAndIsDefaultTrue(Long ownerId, OwnerType ownerType);

    /**
     * 소유자(ownerId + ownerType) 필터 + 기본배송지 우선, 최신순 정렬 목록.
     * 단일 소유자 범위라 단일 쿼리로 N+1 없이 조회한다. ownerType은 enum name() 문자열로 바인딩.
     */
    @Query(
            value = """
                    SELECT * FROM address
                    WHERE owner_id = :ownerId
                      AND owner_type = :ownerType
                    ORDER BY is_default DESC,
                             COALESCE(updated_at, created_at) DESC,
                             id DESC
                    """,
            nativeQuery = true
    )
    List<Address> findOwnedOrderedByDefaultAndRecent(
            @Param("ownerId") Long ownerId,
            @Param("ownerType") String ownerType
    );

    /**
     * 기본배송지 삭제 시 승격 후보(가장 최근 1건). 삭제 대상(:excludedId)은 제외.
     */
    @Query(
            value = """
                    SELECT * FROM address
                    WHERE owner_id = :ownerId
                      AND owner_type = :ownerType
                      AND id <> :excludedId
                    ORDER BY COALESCE(updated_at, created_at) DESC,
                             id DESC
                    LIMIT 1
                    """,
            nativeQuery = true
    )
    Optional<Address> findPromotionCandidate(
            @Param("ownerId") Long ownerId,
            @Param("ownerType") String ownerType,
            @Param("excludedId") Long excludedId
    );
}
