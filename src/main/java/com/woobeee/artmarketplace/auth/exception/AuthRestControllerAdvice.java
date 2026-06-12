package com.woobeee.artmarketplace.auth.exception;

import com.woobeee.artmarketplace.auth.api.ApiResponse;
import java.time.LocalDateTime;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

@RestControllerAdvice(basePackages = "com.woobeee.artmarketplace.auth")
@Slf4j
public class AuthRestControllerAdvice {

    /**
     * BAD_REQUEST(400) 처리 메소드
     *
     * @param ex Exception
     * @return ApiResponse<Void>
     */
    @ExceptionHandler({
            MethodArgumentNotValidException.class
    })
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public ApiResponse<LocalDateTime> badRequestExceptionHandler(MethodArgumentNotValidException ex) {
        log.error(ex.getMessage(), ex);

        String message = ex.getBindingResult()
                .getFieldErrors()
                .stream()
                .findFirst()
                .map(error -> error.getDefaultMessage())
                .orElse("Invalid request");

        return ApiResponse.fail(
                HttpStatus.BAD_REQUEST,
                message
        );
    }

    /**
     * 상태 코드를 그대로 매핑하는 처리 메소드 (예: 소유자 불일치/미존재 → 404).
     *
     * @param ex ResponseStatusException
     * @return ResponseEntity<ApiResponse<LocalDateTime>>
     */
    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<ApiResponse<LocalDateTime>> responseStatusExceptionHandler(ResponseStatusException ex) {
        log.error(ex.getMessage(), ex);

        HttpStatus status = HttpStatus.valueOf(ex.getStatusCode().value());
        return ResponseEntity
                .status(status)
                .body(ApiResponse.fail(status, ex.getReason()));
    }
}
