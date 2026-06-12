package com.woobeee.artmarketplace.order.service;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.woobeee.artmarketplace.order.config.TossPaymentProperties;
import com.woobeee.artmarketplace.order.exception.TossPaymentException;
import com.woobeee.artmarketplace.order.service.dto.TossCancelRequest;
import com.woobeee.artmarketplace.order.service.dto.TossCancelResponse;
import com.woobeee.artmarketplace.order.service.dto.TossConfirmRequest;
import com.woobeee.artmarketplace.order.service.dto.TossConfirmResponse;
import com.woobeee.artmarketplace.order.service.dto.TossErrorResponse;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.Base64;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * 토스페이먼츠 결제 API 호출 구현. Spring {@link RestClient} 기반으로
 * {@code GoogleOauthRestClient} 패턴을 따른다.
 *
 * <p>인증: {@code Authorization: Basic Base64(secretKey + ":")}.
 * 토스 4xx/5xx 응답 및 네트워크 오류는 모두 {@link TossPaymentException}으로 매핑해
 * order 도메인 밖으로 토스 타입이 새지 않게 한다.
 */
@Component
@Slf4j
public class TossPaymentRestClient implements TossPaymentClient {
    private final RestClient restClient;
    private final String authorizationHeader;

    public TossPaymentRestClient(TossPaymentProperties properties) {
        this.restClient = RestClient.builder()
                .baseUrl(properties.getBaseUrl())
                .requestFactory(requestFactory(properties))
                .build();
        this.authorizationHeader = basicAuth(properties.getSecretKey());
    }

    @Override
    public TossConfirmResponse confirm(String paymentKey, String orderId, BigDecimal amount) {
        TossConfirmRequest request = new TossConfirmRequest(paymentKey, orderId, amount);

        TossConfirmResponse response;
        try {
            response = restClient.post()
                    .uri("/v1/payments/confirm")
                    .header(HttpHeaders.AUTHORIZATION, authorizationHeader)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(request)
                    .retrieve()
                    .onStatus(status -> status.isError(), (req, res) -> {
                        throw toException(res.getStatusCode().value(), readError(res.getBody()),
                                "Payment confirmation failed");
                    })
                    .body(TossConfirmResponse.class);
        } catch (RestClientException exception) {
            log.error("Toss confirm call failed (paymentKey={}, orderId={})", paymentKey, orderId, exception);
            throw new TossPaymentException(null, "Payment confirmation failed: upstream error", exception);
        }

        if (response == null || !response.isDone()) {
            String status = response == null ? "null" : response.status();
            log.error("Toss confirm not completed (paymentKey={}, status={})", paymentKey, status);
            throw new TossPaymentException(null,
                    "Payment confirmation failed: payment not completed (status=" + status + ")");
        }
        return response;
    }

    @Override
    public TossCancelResponse cancel(String paymentKey, String cancelReason) {
        TossCancelRequest request = new TossCancelRequest(cancelReason);

        try {
            TossCancelResponse response = restClient.post()
                    .uri("/v1/payments/{paymentKey}/cancel", paymentKey)
                    .header(HttpHeaders.AUTHORIZATION, authorizationHeader)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(request)
                    .retrieve()
                    .onStatus(status -> status.isError(), (req, res) -> {
                        throw toException(res.getStatusCode().value(), readError(res.getBody()),
                                "Payment cancellation(refund) failed");
                    })
                    .body(TossCancelResponse.class);

            if (response == null) {
                throw new TossPaymentException(null,
                        "Payment cancellation(refund) failed: empty response");
            }
            return response;
        } catch (RestClientException exception) {
            log.error("Toss cancel call failed (paymentKey={})", paymentKey, exception);
            throw new TossPaymentException(null,
                    "Payment cancellation(refund) failed: upstream error", exception);
        }
    }

    private TossPaymentException toException(int statusCode, TossErrorResponse error, String prefix) {
        String code = error == null ? null : error.code();
        String reason = error == null || error.message() == null ? "unknown error" : error.message();
        log.error("Toss API error (http={}, code={}, message={})", statusCode, code, reason);
        return new TossPaymentException(code, prefix + ": " + reason);
    }

    private TossErrorResponse readError(java.io.InputStream body) {
        try {
            return OBJECT_MAPPER.readValue(body, TossErrorResponse.class);
        } catch (Exception e) {
            return null;
        }
    }

    private static final com.fasterxml.jackson.databind.ObjectMapper OBJECT_MAPPER =
            new com.fasterxml.jackson.databind.ObjectMapper()
                    .configure(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    private static String basicAuth(String secretKey) {
        String token = Base64.getEncoder().encodeToString((secretKey + ":").getBytes(UTF_8));
        return "Basic " + token;
    }

    private SimpleClientHttpRequestFactory requestFactory(TossPaymentProperties properties) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(Duration.ofSeconds(properties.getConnectTimeoutSeconds()));
        requestFactory.setReadTimeout(Duration.ofSeconds(properties.getReadTimeoutSeconds()));
        return requestFactory;
    }
}
