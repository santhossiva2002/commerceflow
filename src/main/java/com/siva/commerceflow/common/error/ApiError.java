package com.siva.commerceflow.common.error;

import java.util.Map;

public record ApiError(
        int status,
        String message,
        Map<String, String> fieldErrors
) {
}