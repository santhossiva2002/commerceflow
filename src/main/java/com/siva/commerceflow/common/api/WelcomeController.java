package com.siva.commerceflow.common.api;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class WelcomeController {

    @GetMapping("/api/v1/health/welcome")
    public WelcomeResponse welcome() {
        return new WelcomeResponse(
                "CommerceFlow",
                "Welcome to CommerceFlow"
        );
    }

    public record WelcomeResponse(String project, String message) {
    }
}