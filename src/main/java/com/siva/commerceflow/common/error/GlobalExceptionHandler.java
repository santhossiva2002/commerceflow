package com.siva.commerceflow.common.error;
import java.util.*;
import org.slf4j.LoggerFactory;
import org.springframework.dao.*;
import org.springframework.http.*;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.server.ResponseStatusException;

@RestControllerAdvice
public class GlobalExceptionHandler {
    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<ApiError> status(ResponseStatusException e) {
        return error(e.getStatusCode().value(), e.getReason() == null ? "Request failed" : e.getReason());
    }
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiError> validation(MethodArgumentNotValidException e) {
        Map<String, String> fields = new TreeMap<>();
        e.getBindingResult().getFieldErrors().forEach(f -> fields.putIfAbsent(f.getField(),
                f.getDefaultMessage() == null ? "Invalid value" : f.getDefaultMessage()));
        return ResponseEntity.badRequest().body(new ApiError(400, "Validation failed", fields));
    }
    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class,
            MissingServletRequestParameterException.class, MissingRequestHeaderException.class,
            HandlerMethodValidationException.class, jakarta.validation.ConstraintViolationException.class})
    public ResponseEntity<ApiError> malformed(Exception e) { return error(400, "Malformed request or invalid parameter"); }
    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ApiError> constraint(DataIntegrityViolationException e) {
        String details = String.valueOf(e.getMostSpecificCause().getMessage());
        if (details.contains("uk_products_sku")) return error(409, "SKU already exists");
        if (details.contains("categories_slug")) return error(409, "Category slug already exists");
        if (details.contains("accounts_email")) return error(409, "Email already registered");
        return error(409, "Data conflicts with an existing resource or constraint");
    }
    @ExceptionHandler({PessimisticLockingFailureException.class, QueryTimeoutException.class, OptimisticLockingFailureException.class})
    public ResponseEntity<ApiError> busy(Exception e) {
        return ResponseEntity.status(409).header("Retry-After", "2")
                .body(new ApiError(409, "Operation in progress or resource changed; retry", Map.of()));
    }
    @ExceptionHandler(org.springframework.security.access.AccessDeniedException.class)
    public ResponseEntity<ApiError> forbidden(Exception e) { return error(403, "Access denied"); }
    @ExceptionHandler(org.springframework.web.ErrorResponseException.class)
    public ResponseEntity<ApiError> framework(org.springframework.web.ErrorResponseException e) {
        return error(e.getStatusCode().value(), "Request could not be handled");
    }
    @ExceptionHandler({org.springframework.web.HttpRequestMethodNotSupportedException.class,
            org.springframework.web.HttpMediaTypeNotSupportedException.class,
            org.springframework.web.servlet.resource.NoResourceFoundException.class,
            org.springframework.web.servlet.NoHandlerFoundException.class})
    public ResponseEntity<ApiError> routing(Exception e) {
        return error(((org.springframework.web.ErrorResponse) e).getStatusCode().value(), "Request could not be handled");
    }
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiError> unexpected(Exception e) {
        LoggerFactory.getLogger(getClass()).error("Request failed: {}", e.getClass().getSimpleName());
        return error(500, "Unexpected server error");
    }
    private ResponseEntity<ApiError> error(int status, String message) {
        return ResponseEntity.status(status).body(new ApiError(status, message, Map.of()));
    }
}
