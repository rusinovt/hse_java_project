package kz.logisticonly.account;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import kz.logisticonly.common.ApiException;
import org.springframework.stereotype.Service;

@Service
public class Invitations {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Duration LIFETIME = Duration.ofHours(48);

    public record Issued(String email,
            AccountApi.AccountType type,
            String code,
            Instant expiresAt) {}
    public record Recipient(String email, Long companyId, Long roleId, long issuedBy) {}

    private final AccountRepository data;

    Invitations(AccountRepository data) {
        this.data = data;
    }

    public Issued issue(Accounts.Account actor, String email, AccountApi.AccountType type) {
        Accounts.requireAdmin(actor);
        return issue(actor, email, type, null, null);
    }

    public Issued issueForCompany(Accounts.Account actor,
            long companyId,
            long roleId,
            String email) {
        requireOwner(companyId, actor.id(), false);
        if (data.findRole(companyId, roleId).isEmpty()) throw ApiException.missing();
        return issue(actor, email, AccountApi.AccountType.EMPLOYEE, companyId, roleId);
    }

    // Создаём одноразовый код и сохраняем в базе его хеш.
    private Issued issue(Accounts.Account actor,
            String email,
            AccountApi.AccountType type,
            Long companyId,
            Long roleId) {
        String normalized = Accounts.normalizeEmail(email);
        if (data.countAccountsByEmail(normalized) != 0) {
            throw ApiException.conflict("Этот email уже используется");
        }
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String code = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        Instant expiry = Instant.now().plus(LIFETIME).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        data.insertInvitation(hash(code), normalized, type.name(), Timestamp.from(expiry), actor.id(), companyId, roleId);
        return new Issued(normalized, type, code, expiry);
    }

    // Проверяем, кому выдан код и не истёк ли срок. Повторно использовать код нельзя.
    public Recipient consume(String code, String email, AccountApi.AccountType type) {
        String hash = hash(code);
        var recipient = data.findRecipient(hash).orElseThrow(Invitations::invalidInvitation);
        if (!recipient.email().equals(Accounts.normalizeEmail(email))) {
            throw invalidInvitation();
        }
        if (recipient.companyId() != null) requireOwner(recipient.companyId(), recipient.issuedBy(), true);
        int updated = data.redeemInvitation(hash, type.name());
        if (updated != 1) {
            throw invalidInvitation();
        }
        return recipient;
    }

    public void enroll(Recipient recipient, long accountId) {
        if (recipient.companyId() == null) return;
        data.insertMember(recipient.companyId(), accountId, recipient.roleId());
    }

    private void requireOwner(long companyId, long issuer, boolean redeeming) {
        var owner = data.findOwner(redeeming, companyId);
        if (owner.isEmpty() || owner.get() != issuer) {
            throw redeeming ? invalidInvitation() : ApiException.denied();
        }
    }

    private static ApiException invalidInvitation() {
        return ApiException.invalid("Приглашение недействительно. Проверьте код, email и тип аккаунта.");
    }

    private static String hash(String code) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(code.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException("SHA-256 недоступен", error);
        }
    }
}
