package com.woobeee.artmarketplace.cart.service;

/**
 * 장바구니 소유자 추상화. 회원({@link BuyerOwner})과 게스트({@link GuestOwner})를 통합한다.
 * 핵심 서비스 메서드는 이 타입 기준으로 동작한다.
 */
public sealed interface CartOwner permits CartOwner.BuyerOwner, CartOwner.GuestOwner {

    record BuyerOwner(Long buyerId) implements CartOwner {
    }

    record GuestOwner(String token) implements CartOwner {
    }
}
