package com.smartcommerce.identity.access;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.util.Locale;

/** Crea el primer administrador de plataforma si no hay usuarios y se configuraron las variables. */
@Component
public class BootstrapAdminRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(BootstrapAdminRunner.class);

    private final UserAccountRepository users;
    private final PasswordEncoder encoder;
    private final String email;
    private final String password;

    public BootstrapAdminRunner(UserAccountRepository users, PasswordEncoder encoder,
                                @Value("${smartcommerce.bootstrap.admin-email:}") String email,
                                @Value("${smartcommerce.bootstrap.admin-password:}") String password) {
        this.users = users;
        this.encoder = encoder;
        this.email = email;
        this.password = password;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (email.isBlank() || password.isBlank() || users.count() > 0) {
            return;
        }
        if (password.length() < 10) {
            throw new IllegalStateException("BOOTSTRAP_ADMIN_PASSWORD debe tener al menos 10 caracteres");
        }
        UserAccount admin = new UserAccount(
                email.trim().toLowerCase(Locale.ROOT), encoder.encode(password), "Administrador de plataforma");
        admin.setPlatformAdmin(true);
        users.save(admin);
        log.info("Se creó el administrador inicial de la plataforma: {}", admin.getEmail());
    }
}