package kz.logisticonly.account;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import kz.logisticonly.common.ApiException;
import kz.logisticonly.company.DefaultCompanyRoles;
import kz.logisticonly.security.SecurityConfig;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class Accounts {
    // Сервис хранит пользователей и выполняет операции с их профилями.
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String ACCOUNT_COLUMNS = "id, email, full_name, password_hash, global_admin, active, must_change_password, credential_version";

    public record Account(long id,
            String email,
            String fullName,
            String passwordHash,
            boolean globalAdmin,
                   boolean active, boolean mustChangePassword, long credentialVersion) {
        Profile profile() { return new Profile(id, email, fullName, globalAdmin, mustChangePassword, active); }
    }

    public record Profile(long id,
            String email,
            String fullName,
            boolean globalAdmin,
            boolean mustChangePassword,
            boolean active) {}
    public record CreatedAdmin(Profile profile, String temporaryPassword) {}

    private final AccountRepository data;
    private final PasswordEncoder passwords;
    private final Invitations invitations;

    private final DefaultCompanyRoles defaultRoles;

    Accounts(AccountRepository data, PasswordEncoder passwords, Invitations invitations, DefaultCompanyRoles defaultRoles) {
        this.defaultRoles = defaultRoles;
        this.data = data;
        this.passwords = passwords;
        this.invitations = invitations;
    }

    public static String normalizeEmail(String email) { return email.strip().toLowerCase(Locale.ROOT); }

    public Account byEmail(String email) {
        return data.findByEmail(normalizeEmail(email))
           .orElseThrow(ApiException::missing);
    }

    @Transactional
    public Profile register(String email,
            String fullName,
            String password,
            String companyName,
            AccountApi.AccountType type,
            String invitationCode) {
        // Регистрируем пользователя по приглашению и при необходимости создаём компанию.
        var recipient = invitations.consume(invitationCode, email, type);
        Account account = create(email, fullName, password, false, false);
        invitations.enroll(recipient, account.id());
        if (companyName != null) {
            data.enableOwnership(account.id());
            long companyId = data.insertInitialCompany(companyName, account.id());
            defaultRoles.create(companyId);
        }
        return account.profile();
    }

    private Account create(String email,
            String fullName,
            String password,
            boolean admin,
            boolean temporary) {
        validatePassword(password);
        try {
            data.insertAccount(normalizeEmail(email), fullName.strip(), passwords.encode(password), admin, temporary);
        } catch (DuplicateKeyException duplicate) {
            throw ApiException.conflict("Этот email уже используется");
        }
        return byEmail(email);
    }

    @Transactional
    public void bootstrap(String email, String password) {
        if (data.countActiveAdmins() != 0) return;
        if (email.isBlank() || password.isEmpty()) {
            throw new IllegalStateException("Для первого администратора укажите ADMIN_EMAIL и ADMIN_PASSWORD");
        }
        create(email, "Администратор", password, true, false);
    }

    public CreatedAdmin createAdministrator(Account actor, String email, String fullName) {
        requireAdmin(actor);
        String temporary = temporaryPassword();
        return new CreatedAdmin(create(email, fullName, temporary, true, true).profile(), temporary);
    }

    // Проверяем, что аккаунт активен и данные для входа с тех пор не менялись.
    public Account actor(Authentication authentication, boolean allowTemporaryPassword) {
        if (authentication == null || !(authentication.getPrincipal() instanceof SecurityConfig.LoginIdentity identity)) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "Войдите в систему");
        }
        Account account = data.findActiveCredential(identity.accountId(), identity.version())
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "Сеанс завершён. Войдите снова"));
        if (account.mustChangePassword() && !allowTemporaryPassword) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Сначала замените временный пароль");
        }
        return account;
    }

    public void rename(Account actor, String name) {
        requireUpdatedCredential(data.renameAccount(actor.id(), actor.credentialVersion(), name.strip()));
    }

    public void changePassword(Account actor, String oldPassword, String newPassword) {
        validatePassword(newPassword);
        if (!passwords.matches(oldPassword, actor.passwordHash())) {
            throw ApiException.invalid("Текущий пароль неверен");
        }
        if (passwords.matches(newPassword, actor.passwordHash())) {
            throw ApiException.invalid("Укажите другой пароль");
        }
        requireUpdatedCredential(data.changePassword(actor.id(), actor.credentialVersion(), passwords.encode(newPassword)));
    }

    // Перед сменой почты проверяем пароль и занятость нового адреса.
    public void changeEmail(Account actor, String email, String password) {
        requireAdmin(actor);
        String normalized = normalizeEmail(email);
        if (actor.email().equals(normalized)) {
            throw ApiException.invalid("Укажите новый email");
        }
        if (!passwords.matches(password, actor.passwordHash())) {
            throw ApiException.invalid("Текущий пароль неверен");
        }
        try {
            requireUpdatedCredential(data.changeEmail(actor.id(), actor.credentialVersion(), normalized));
        } catch (DuplicateKeyException duplicate) {
            throw ApiException.conflict("Этот email уже используется");
        }
    }

    private void requireUpdatedCredential(int changedRows) {
        if (changedRows == 0) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "Сеанс завершён. Войдите снова");
        }
    }

    public List<Profile> list(Account actor) {
        requireAdmin(actor);
        return data.listAccounts()
                .stream().map(Account::profile).toList();
    }

    public Profile adminProfile(Account actor, long target) {
        requireAdmin(actor);
        return data.findById(target).orElseThrow(ApiException::missing).profile();
    }

    // Выдаём временный пароль и закрываем доступ по старым сессиям.
    public Map<String, String> resetPassword(Account actor, long target) {
        requireAdmin(actor);
        if (actor.id() == target) {
            throw ApiException.invalid("Измените свой пароль в профиле");
        }
        String temporary = temporaryPassword();
        int updated = data.resetPassword(passwords.encode(temporary), target);
        if (updated == 0) {
            throw ApiException.missing();
        }
        return Map.of("temporaryPassword", temporary);
    }

    @Transactional
    public void deactivate(Account actor, long target) {
        if (actor.id() != target) requireAdmin(actor);
        var account = data.lockAccount(target).orElseThrow(ApiException::missing);
        if (account.globalAdmin()) {
            throw ApiException.conflict("Нельзя удалить системного администратора");
        }
        if (data.countOwnedCompanies(target) > 0) {
            throw ApiException.conflict("Сначала передайте компанию другому сотруднику");
        }
        data.deactivate(target);
    }

    public void restore(Account actor, long target) {
        requireAdmin(actor);
        if (data.restore(target) == 0) throw ApiException.missing();
    }

    public void lockActiveAccount(long id) {
        if (data.lockActiveAccount(id).isEmpty()) {
            throw ApiException.missing();
        }
    }

    public static void requireAdmin(Account actor) {
        if (!actor.globalAdmin()) {
            throw ApiException.denied();
        }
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
