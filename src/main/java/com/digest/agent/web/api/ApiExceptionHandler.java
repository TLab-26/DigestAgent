package com.digest.agent.web.api;

import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.exc.MismatchedInputException;
import tools.jackson.databind.exc.UnrecognizedPropertyException;

import java.util.List;
import java.util.UUID;

@Slf4j
@RestControllerAdvice(basePackages = "com.digest.agent.web.api")
public class ApiExceptionHandler {

    @ExceptionHandler(ApiException.class)
    public ResponseEntity<ApiDtos.ApiErrorResponse> handleApi(ApiException exception) {
        return ResponseEntity.status(exception.getStatus())
                .body(new ApiDtos.ApiErrorResponse(new ApiDtos.ApiErrorBody(
                        exception.getCode(), exception.getMessage(), exception.isRetryable(),
                        exception.getDetails())));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiDtos.ApiErrorResponse> handleUnreadable(HttpMessageNotReadableException exception) {
        return error(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR",
                "Запрос содержит некорректные данные.", false, details(exception.getCause()));
    }

    private List<ApiDtos.ApiErrorDetail> details(Throwable cause) {
        if (cause instanceof UnrecognizedPropertyException unknown && unknown.getPropertyName() != null) {
            return List.of(new ApiDtos.ApiErrorDetail(unknown.getPropertyName(), "Неизвестное поле."));
        }
        if (!(cause instanceof JacksonException databind)) {
            return List.of();
        }
        String field = null;
        for (var reference : databind.getPath()) {
            if (reference.getPropertyName() != null) {
                field = reference.getPropertyName();
            }
        }
        if (field == null) {
            return List.of();
        }
        boolean textual = cause instanceof MismatchedInputException mismatch
                && mismatch.getTargetType() == String.class;
        return List.of(new ApiDtos.ApiErrorDetail(field,
                textual ? "Ожидается строка или null." : "Некорректное значение поля."));
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<ApiDtos.ApiErrorResponse> handleMediaType(HttpMediaTypeNotSupportedException exception) {
        return error(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "UNSUPPORTED_MEDIA_TYPE",
                "Используйте Content-Type: application/json.", false, List.of());
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ApiDtos.ApiErrorResponse> handleTypeMismatch(MethodArgumentTypeMismatchException exception) {
        String message = "limit".equals(exception.getName())
                ? "Укажите целое число от 1 до 100."
                : exception.getParameter().getParameterType() == UUID.class
                        ? "Ожидается UUID."
                        : "ID должен быть положительным целым числом.";
        return error(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR",
                "Запрос содержит некорректные данные.", false,
                List.of(new ApiDtos.ApiErrorDetail(exception.getName(), message)));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiDtos.ApiErrorResponse> handleUnexpected(Exception exception) {
        log.error("Необработанная ошибка API", exception);
        return error(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR",
                "Внутренняя ошибка сервера.", false, List.of());
    }

    private ResponseEntity<ApiDtos.ApiErrorResponse> error(HttpStatus status, String code, String message,
                                                           boolean retryable,
                                                           List<ApiDtos.ApiErrorDetail> details) {
        return ResponseEntity.status(status).body(new ApiDtos.ApiErrorResponse(
                new ApiDtos.ApiErrorBody(code, message, retryable, details)));
    }
}
