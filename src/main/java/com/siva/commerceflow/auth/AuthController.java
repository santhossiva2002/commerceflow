package com.siva.commerceflow.auth;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {
    private final AuthService auth;
    public AuthController(AuthService auth) { this.auth = auth; }
    public record Registration(@NotBlank @Email @Size(max = 254) String email,
                               @NotBlank @Size(min = 10, max = 72) String password) {}
    public record Login(@NotBlank @Email @Size(max = 254) String email,
                        @NotBlank @Size(max = 72) String password) {}

    @PostMapping("/register") @ResponseStatus(HttpStatus.CREATED)
    public AuthService.Session register(@Valid @RequestBody Registration request) {
        return auth.register(request.email(), request.password());
    }
    @PostMapping("/login")
    public AuthService.Session login(@Valid @RequestBody Login request) {
        return auth.login(request.email(), request.password());
    }
}
