package kz.logisticonly;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class Accounts {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String ACCOUNT_COLUMNS = "id, email, full_name, password_hash, global_admin, active, must_change_password, credential_version";

    record Account(long id, String email, String fullName, String passwordHash, boolean globalAdmin,
                   boolean active, boolean mustChangePassword, long credentialVersion) {
        Profile profile() { return new Profile(id, email, fullName, globalAdmin, mustChangePassword, active); }
    }

    record Profile(long id, String email, String fullName, boolean globalAdmin, boolean mustChangePassword, boolean active) {}
    record CreatedAdmin(Profile profile, String temporaryPassword) {}

    private final JdbcClient db;
    private final PasswordEncoder passwords;
    private final Invitations invitations;

    Accounts(JdbcClient db, PasswordEncoder passwords, Invitations invitations) {
        this.db = db;
        this.passwords = passwords;
        this.invitations = invitations;
    }

    static String normalizeEmail(String email) { return email.strip().toLowerCase(Locale.ROOT); }

    Account byEmail(String email) {
        return db.sql("SELECT " + ACCOUNT_COLUMNS + " FROM accounts WHERE email = ?")
                .param(normalizeEmail(email)).query(Account.class).optional().orElseThrow(ApiException::missing);
    }

    @Transactional
    Profile register(String email, String fullName, String password, String companyName, AccountApi.AccountType type, String invitationCode) {
        var recipient = invitations.consume(invitationCode, email, type);
        Account account = create(email, fullName, password, false, false);
        invitations.enroll(recipient, account.id());
        if (companyName != null) {
            db.sql("UPDATE accounts SET can_own_company = TRUE WHERE id = ?").param(account.id()).update();
            var key = new org.springframework.jdbc.support.GeneratedKeyHolder();
            db.sql("INSERT INTO companies (name, owner_id) VALUES (?, ?)").params(companyName, account.id()).update(key, "id");
            Companies.createDefaultRoles(db, key.getKey().longValue());
        }
        return account.profile();
    }

    private Account create(String email, String fullName, String password, boolean admin, boolean temporary) {
        validatePassword(password);
        try {
            db.sql("INSERT INTO accounts (email, full_name, password_hash, global_admin, must_change_password) VALUES (?, ?, ?, ?, ?)")
                    .params(normalizeEmail(email), fullName.strip(), passwords.encode(password), admin, temporary).update();
        } catch (DuplicateKeyException duplicate) {
            throw ApiException.conflict("Этот email уже используется");
        }
        return byEmail(email);
    }

    @Transactional
    void bootstrap(String email, String password) {
        if (db.sql("SELECT COUNT(*) FROM accounts WHERE global_admin = TRUE AND active = TRUE").query(Long.class).single() != 0) return;
        if (email.isBlank() || password.isEmpty()) throw new IllegalStateException("Для первого администратора укажите ADMIN_EMAIL и ADMIN_PASSWORD");
        create(email, "Администратор", password, true, false);
    }

    CreatedAdmin createAdministrator(Account actor, String email, String fullName) {
        requireAdmin(actor);
        String temporary = temporaryPassword();
        return new CreatedAdmin(create(email, fullName, temporary, true, true).profile(), temporary);
    }

    Account actor(Authentication authentication, boolean allowTemporaryPassword) {
        if (authentication == null || !(authentication.getPrincipal() instanceof SecurityConfig.LoginIdentity identity)) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "Войдите в систему");
        }
        Account account = db.sql("SELECT " + ACCOUNT_COLUMNS + " FROM accounts WHERE id = ? AND active = TRUE AND credential_version = ?")
                .params(identity.accountId(), identity.version()).query(Account.class).optional()
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "Сеанс завершён. Войдите снова"));
        if (account.mustChangePassword() && !allowTemporaryPassword) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Сначала замените временный пароль");
        }
        return account;
    }

    void rename(Account actor, String name) {
        updateCredentialGuarded(actor, "UPDATE accounts SET full_name = ? WHERE id = ? AND credential_version = ? AND active = TRUE", name.strip());
    }

    void changePassword(Account actor, String oldPassword, String newPassword) {
        validatePassword(newPassword);
        if (!passwords.matches(oldPassword, actor.passwordHash())) throw ApiException.invalid("Текущий пароль неверен");
        if (passwords.matches(newPassword, actor.passwordHash())) throw ApiException.invalid("Укажите другой пароль");
        updateCredentialGuarded(actor, """
                UPDATE accounts SET password_hash = ?, must_change_password = FALSE, credential_version = credential_version + 1
                WHERE id = ? AND credential_version = ? AND active = TRUE
                """, passwords.encode(newPassword));
    }

    void changeEmail(Account actor, String email, String password) {
        requireAdmin(actor);
        String normalized = normalizeEmail(email);
        if (actor.email().equals(normalized)) throw ApiException.invalid("Укажите новый email");
        if (!passwords.matches(password, actor.passwordHash())) throw ApiException.invalid("Текущий пароль неверен");
        try {
            updateCredentialGuarded(actor, """
                    UPDATE accounts SET email = ?, credential_version = credential_version + 1
                    WHERE id = ? AND credential_version = ? AND active = TRUE
                    """, normalized);
        } catch (DuplicateKeyException duplicate) {
            throw ApiException.conflict("Этот email уже используется");
        }
    }

    private void updateCredentialGuarded(Account actor, String sql, String value) {
        if (db.sql(sql).params(value, actor.id(), actor.credentialVersion()).update() == 0) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "Сеанс завершён. Войдите снова");
        }
    }

    List<Profile> list(Account actor) {
        requireAdmin(actor);
        return db.sql("SELECT " + ACCOUNT_COLUMNS + " FROM accounts ORDER BY id").query(Account.class).list()
                .stream().map(Account::profile).toList();
    }

    Profile adminProfile(Account actor, long target) {
        requireAdmin(actor);
        return db.sql("SELECT " + ACCOUNT_COLUMNS + " FROM accounts WHERE id = ?").param(target)
                .query(Account.class).optional().orElseThrow(ApiException::missing).profile();
    }

    Map<String, String> resetPassword(Account actor, long target) {
        requireAdmin(actor);
        if (actor.id() == target) throw ApiException.invalid("Измените свой пароль в профиле");
        String temporary = temporaryPassword();
        int updated = db.sql("""
                UPDATE accounts SET password_hash = ?, must_change_password = TRUE, credential_version = credential_version + 1
                WHERE id = ? AND active = TRUE
                """).params(passwords.encode(temporary), target).update();
        if (updated == 0) throw ApiException.missing();
        return Map.of("temporaryPassword", temporary);
    }

    @Transactional
    void deactivate(Account actor, long target) {
        if (actor.id() != target) requireAdmin(actor);
        var account = db.sql("SELECT " + ACCOUNT_COLUMNS + " FROM accounts WHERE id = ? FOR UPDATE")
                .param(target).query(Account.class).optional().orElseThrow(ApiException::missing);
        if (account.globalAdmin()) throw ApiException.conflict("Нельзя удалить системного администратора");
        if (db.sql("SELECT COUNT(*) FROM companies WHERE owner_id = ?").param(target).query(Long.class).single() > 0) {
            throw ApiException.conflict("Сначала передайте компанию другому сотруднику");
        }
        db.sql("UPDATE accounts SET active = FALSE, credential_version = credential_version + 1 WHERE id = ?").param(target).update();
    }

    void restore(Account actor, long target) {
        requireAdmin(actor);
        if (db.sql("UPDATE accounts SET active = TRUE, credential_version = credential_version + 1 WHERE id = ? AND active = FALSE")
                .param(target).update() == 0) throw ApiException.missing();
    }

    void lockActiveAccount(long id) {
        if (db.sql("SELECT id FROM accounts WHERE id = ? AND active = TRUE FOR UPDATE").param(id).query(Long.class).optional().isEmpty()) {
            throw ApiException.missing();
        }
    }

    static void requireAdmin(Account actor) {
        if (!actor.globalAdmin()) throw ApiException.denied();
    }

    private static String temporaryPassword() {
        byte[] bytes = new byte[18];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static void validatePassword(String password) {
        if (password.length() < 12 || password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw ApiException.invalid("Пароль должен содержать минимум 12 символов и занимать не больше 72 байт");
        }
    }
}

@Configuration
class AdminBootstrap {
    @Bean
    ApplicationRunner bootstrapAdmin(Accounts accounts, @Value("${app.admin-email}") String email,
                                     @Value("${app.admin-password}") String password) {
        return args -> accounts.bootstrap(email, password);
    }
}
