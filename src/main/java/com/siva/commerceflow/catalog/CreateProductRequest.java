package com.siva.commerceflow.catalog;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
public record CreateProductRequest(
    @NotBlank @Size(max = 200) String name,
    @NotBlank @Size(max = 100) @Pattern(regexp = "[ A-Za-z0-9._-]+") String sku,
    @NotNull @DecimalMin("0.01") @Digits(integer = 10, fraction = 2) BigDecimal price,
    @Positive Long categoryId
) {}