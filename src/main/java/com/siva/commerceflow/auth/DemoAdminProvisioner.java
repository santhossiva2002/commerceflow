package com.siva.commerceflow.auth;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

@Configuration
@Profile("dev")
@ConditionalOnProperty(name = "app.demo-admin.enabled", havingValue = "true")
public class DemoAdminProvisioner {
    @Bean ApplicationRunner provisionAdmin(AuthService auth, AccountRepository accounts,
            @Value("${app.demo-admin.email}") String email,
            @Value("${app.demo-admin.password}") String password) {
        return args -> {
            if (email.isBlank() || password.length() < 10 || password.length() > 72)
                throw new IllegalStateException("Set DEMO_ADMIN_EMAIL and a 10–72 character DEMO_ADMIN_PASSWORD");
            var existing = accounts.findByEmail(AuthService.normalize(email));
            if (existing.isPresent()) {
                if (existing.get().getRole() != Account.Role.ADMIN)
                    throw new IllegalStateException("Demo admin email already belongs to a customer; refusing privilege escalation");
            } else auth.provision(email, password, Account.Role.ADMIN);
        };
    }
}
