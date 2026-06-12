"use client"

// 행정안전부 도로명주소 JS 팝업(juso.go.kr) 연동 헬퍼.
// 공식 가이드(addrLinkUrl.do + returnUrl 콜백) 방식을 따른다.
//   1) 숨김 form 을 popup 으로 submit -> juso 검색 UI.
//   2) 주소 선택 시 juso 가 returnUrl 로 결과를 POST.
//   3) returnUrl 페이지(`/mypage/addresses/juso-callback`)가
//      window.opener 의 jusoCallBack(roadAddr, zipNo, ...) 을 호출.
// 승인키는 NEXT_PUBLIC_JUSO_CONFIRM_KEY, 없으면 juso 가 배포한 개발용 테스트키 사용.

export const JUSO_CONFIRM_KEY =
    process.env.NEXT_PUBLIC_JUSO_CONFIRM_KEY ||
    "devU01TX0FVVEgyMDIzMDEwMTAwMDAwMDExNDY2NTI=" // 개발용 샘플 승인키 (fallback)

const JUSO_POPUP_URL = "https://business.juso.go.kr/addrlink/addrLinkUrl.do"

export interface JusoResult {
    zipNo: string // 우편번호 -> zipcode
    roadAddr: string // 전체 도로명주소 -> address1
    roadAddrPart1: string
    roadAddrPart2: string
    jibunAddr: string
    bdNm: string // 건물명
    siNm: string
    sggNm: string
    emdNm: string
}

// 전역 콜백 타입 선언 (juso-callback 페이지 ↔ opener)
declare global {
    interface Window {
        jusoCallBack?: (result: JusoResult) => void
    }
}

// SSR 가드 + 팝업 오픈. onComplete 로 선택 결과를 전달한다.
export function openJusoPopup(onComplete: (result: JusoResult) => void): void {
    if (typeof window === "undefined") {
        return
    }

    // opener 가 호출할 콜백 등록 (juso-callback 페이지에서 window.opener.jusoCallBack 호출)
    window.jusoCallBack = (result: JusoResult) => {
        try {
            onComplete(result)
        } finally {
            window.jusoCallBack = undefined
        }
    }

    const returnUrl = `${window.location.origin}/mypage/addresses/juso-callback`

    const popup = window.open(
        "",
        "jusoPopup",
        "width=570,height=420,scrollbars=yes,resizable=yes"
    )
    if (!popup) {
        alert("팝업이 차단되었습니다. 브라우저 팝업 차단을 해제해 주세요.")
        window.jusoCallBack = undefined
        return
    }

    const form = document.createElement("form")
    form.method = "post"
    form.action = JUSO_POPUP_URL
    form.target = "jusoPopup"
    form.acceptCharset = "UTF-8"
    form.style.display = "none"

    const fields: Record<string, string> = {
        confmKey: JUSO_CONFIRM_KEY,
        returnUrl,
        resultType: "4", // roadAddr/zipNo 등 상세 결과 포함
        useDetail: "Y",
    }

    Object.entries(fields).forEach(([name, value]) => {
        const input = document.createElement("input")
        input.type = "hidden"
        input.name = name
        input.value = value
        form.appendChild(input)
    })

    document.body.appendChild(form)
    form.submit()
    document.body.removeChild(form)
}
