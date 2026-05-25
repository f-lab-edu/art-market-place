package com.woobeee.artmarketplace.cart.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.LocalDateTime;
import lombok.Builder;
import org.springframework.http.HttpStatus;

@JsonInclude(JsonInclude.Include.NON_NULL)
@Builder
public record ApiResponse<T>(
        Header header,
        T data
) {
    @Builder
    public record Header(
            boolean isSuccessful,
            String message
    ) {}

    public static <T> ApiResponse<T> success(T data, String message) {
        return new ApiResponse<>(new Header(true, message), data);
    }

    public static <T> ApiResponse<T> createSuccess(T data, String message) {
        return new ApiResponse<>(new Header(true, message), data);
    }

    public static <T> ApiResponse<T> deleteSuccess(T data, String message) {
        return new ApiResponse<>(new Header(true, message), data);
    }

    public static ApiResponse<LocalDateTime> fail(HttpStatus errorCode, String message) {
        return new ApiResponse<>(new Header(false, message), LocalDateTime.now());
    }
}
