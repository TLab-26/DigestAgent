package com.digest.agent.web.api;

import org.springframework.http.HttpStatus;

import java.util.List;

public class ApiException extends RuntimeException {

    private final HttpStatus status;
    private final String code;
    private final boolean retryable;
    private final List<ApiDtos.ApiErrorDetail> details;

    public ApiException(HttpStatus status, String code, String message, boolean retryable,
                        List<ApiDtos.ApiErrorDetail> details) {
        super(message);
        this.status = status;
        this.code = code;
        this.retryable = retryable;
        this.details = details == null ? List.of() : List.copyOf(details);
    }

    public static ApiException validation(String field, String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR",
                "Запрос содержит некорректные данные.", false,
                List.of(new ApiDtos.ApiErrorDetail(field, message)));
    }

    public static ApiException notFound(String code, String message) {
        return new ApiException(HttpStatus.NOT_FOUND, code, message, false, List.of());
    }

    public static ApiException conflict(String code, String message, boolean retryable) {
        return new ApiException(HttpStatus.CONFLICT, code, message, retryable, List.of());
    }

    public HttpStatus getStatus() {
        return status;
    }

    public String getCode() {
        return code;
    }

    public boolean isRetryable() {
        return retryable;
    }

    public List<ApiDtos.ApiErrorDetail> getDetails() {
        return details;
    }
}
