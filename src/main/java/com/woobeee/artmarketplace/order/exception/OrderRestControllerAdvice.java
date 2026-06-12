package com.woobeee.artmarketplace.order.exception;

import com.woobeee.artmarketplace.order.api.ApiResponse;
import java.time.LocalDateTime;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

@RestControllerAdvice(basePackages = "com.woobeee.artmarketplace.order")
@Slf4j
public class OrderRestControllerAdvice {

    @ExceptionHandler(MethodArgumentNotValidException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public ApiResponse<LocalDateTime> badRequestExceptionHandler(MethodArgumentNotValidException ex) {
        log.error(ex.getMessage(), ex);

        String message = ex.getBindingResult()
                .getFieldErrors()
                .stream()
                .findFirst()
                .map(error -> error.getDefaultMessage())
                .orElse("Invalid request");

        return ApiResponse.fail(HttpStatus.BAD_REQUEST, message);
    }

    @ExceptionHandler(TossPaymentException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public ApiResponse<LocalDateTime> tossPaymentExceptionHandler(TossPaymentException ex) {
        log.error("Toss payment failure (code={}): {}", ex.getTossCode(), ex.getMessage(), ex);
        return ApiResponse.fail(HttpStatus.BAD_REQUEST, ex.getMessage());
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<ApiResponse<LocalDateTime>> responseStatusExceptionHandler(ResponseStatusException ex) {
        log.error(ex.getMessage(), ex);

        HttpStatus status = HttpStatus.valueOf(ex.getStatusCode().value());
        return ResponseEntity
                .status(status)
                .body(ApiResponse.fail(status, ex.getReason()));
    }
}
