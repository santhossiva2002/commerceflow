package com.siva.commerceflow.auth;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Locale;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class AuthService {
    private final AccountRepository accounts;
    private final PasswordEncoder passwords;
    private final JwtEncoder tokens;
    private final JdbcClient jdbc;
    private final String dummyHash;
    public AuthService(AccountRepository accounts, PasswordEncoder passwords, JwtEncoder tokens, JdbcClient jdbc) {
        this.accounts = accounts; this.passwords = passwords; this.tokens = tokens; this.jdbc = jdbc;
        this.dummyHash = passwords.encode(java.util.UUID.randomUUID().toString());
    }
    public record Session(String accessToken, String tokenType, long expiresIn, Long id, String email, String role) {}

    @Transactional
    public Session register(String email, String password) {
        return session(provision(email, password, Account.Role.CUSTOMER));
    }

    public Session login(String email, String password) {
        if (password.getBytes(StandardCharsets.UTF_8).length > 72)
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid email or password");
        var account = accounts.findByEmail(normalize(email));
        boolean matches = passwords.matches(password, account.map(Account::getPasswordHash).orElse(dummyHash));
        if (!matches || account.isEmpty()) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid email or password");
        return session(account.get());
    }

    @Transactional
    public Account provision(String email, String password, Account.Role role) {
        if (password.getBytes(StandardCharsets.UTF_8).length > 72)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Password must be at most 72 UTF-8 bytes");
        var account = accounts.saveAndFlush(new Account(normalize(email), passwords.encode(password), role));
        jdbc.sql("insert into carts(customer_id) values (?)").param(account.getId()).update();
        return account;
    }

    private Session session(Account account) {
        Instant now = Instant.now();
        var claims = JwtClaimsSet.builder().issuer("commerceflow").subject(account.getId().toString())
                .issuedAt(now).expiresAt(now.plusSeconds(1800))
                .claim("roles", java.util.List.of(account.getRole().name())).build();
        String token = tokens.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims)).getTokenValue();
        return new Session(token, "Bearer", 1800, account.getId(), account.getEmail(), account.getRole().name());
    }
    public static String normalize(String email) { return email.strip().toLowerCase(Locale.ROOT); }
}
