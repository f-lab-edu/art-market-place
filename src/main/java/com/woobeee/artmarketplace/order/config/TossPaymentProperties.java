package com.woobeee.artmarketplace.order.config;

import jakarta.validation.constraints.NotBlank;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.validation.annotation.Validated;

@Getter
@Setter
@Validated
@Component
@ConfigurationProperties(prefix = "payments.toss")
public class TossPaymentProperties {
    @NotBlank
    private String secretKey;

    private String baseUrl = "https://api.tosspayments.com";

    private long connectTimeoutSeconds = 5;

    private long readTimeoutSeconds = 10;
}
