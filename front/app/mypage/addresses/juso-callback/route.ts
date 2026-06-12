import { NextRequest, NextResponse } from "next/server"

// 행안부 도로명주소 팝업(juso.go.kr) 콜백 라우트.
// juso 가 주소 선택 결과를 이 returnUrl 로 POST(application/x-www-form-urlencoded)한다.
// resultType=4 이면 roadAddr/zipNo 등 상세 필드가 본문에 직접 담겨오므로,
// 그 값을 읽어 opener(window.opener.jusoCallBack)로 전달하는 HTML 을 돌려준다.

export const dynamic = "force-dynamic"

function buildHtml(params: URLSearchParams): string {
    const fields = [
        "zipNo",
        "roadAddr",
        "roadAddrPart1",
        "roadAddrPart2",
        "jibunAddr",
        "bdNm",
        "siNm",
        "sggNm",
        "emdNm",
    ]

    const result: Record<string, string> = {}
    for (const key of fields) {
        result[key] = params.get(key) ?? ""
    }

    const resultJson = JSON.stringify(result)
        .replace(/</g, "\\u003c")
        .replace(/>/g, "\\u003e")
        .replace(/&/g, "\\u0026")

    return `<!DOCTYPE html>
<html lang="ko">
<head><meta charset="utf-8"><title>주소 선택</title></head>
<body>
<script>
(function () {
  var result = ${resultJson};
  try {
    if (window.opener && typeof window.opener.jusoCallBack === "function") {
      window.opener.jusoCallBack(result);
    }
  } catch (e) {
    // opener 접근 실패는 무시 (창은 닫는다)
  }
  window.close();
})();
</script>
<p>주소를 적용하는 중입니다. 창이 자동으로 닫힙니다.</p>
</body>
</html>`
}

export async function POST(request: NextRequest) {
    const formData = await request.formData()
    const params = new URLSearchParams()
    formData.forEach((value, key) => {
        if (typeof value === "string") {
            params.append(key, value)
        }
    })

    return new NextResponse(buildHtml(params), {
        status: 200,
        headers: { "Content-Type": "text/html; charset=utf-8" },
    })
}

// 직접 접근(GET) 시에도 깨지지 않도록 빈 콜백 페이지 반환.
export async function GET(request: NextRequest) {
    return new NextResponse(buildHtml(request.nextUrl.searchParams), {
        status: 200,
        headers: { "Content-Type": "text/html; charset=utf-8" },
    })
}
