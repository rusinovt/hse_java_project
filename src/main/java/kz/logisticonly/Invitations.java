package kz.logisticonly;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

@Service
class Invitations {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Duration LIFETIME = Duration.ofHours(48);

    record Issued(String email, AccountApi.AccountType type, String code, Instant expiresAt) {}
    record Recipient(String email, Long companyId, Long roleId, long issuedBy) {}

    private final JdbcClient db;

    Invitations(JdbcClient db) {
        this.db = db;
    }

    Issued issue(Accounts.Account actor, String email, AccountApi.AccountType type) {
        Accounts.requireAdmin(actor);
        return issue(actor, email, type, null, null);
    }

    Issued issueForCompany(Accounts.Account actor, long companyId, long roleId, String email) {
        requireOwner(companyId, actor.id(), false);
        if (db.sql("SELECT id FROM company_roles WHERE company_id = ? AND id = ?")
                .params(companyId, roleId).query(Long.class).optional().isEmpty()) throw ApiException.missing();
        return issue(actor, email, AccountApi.AccountType.EMPLOYEE, companyId, roleId);
    }

    private Issued issue(Accounts.Account actor, String email, AccountApi.AccountType type, Long companyId, Long roleId) {
        String normalized = Accounts.normalizeEmail(email);
        if (db.sql("SELECT COUNT(*) FROM accounts WHERE email = ?").param(normalized).query(Long.class).single() != 0) {
            throw ApiException.conflict("Этот email уже используется");
        }
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String code = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        Instant expiry = Instant.now().plus(LIFETIME).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        db.sql("""
                INSERT INTO registration_invitations (token_hash, email, account_type, expires_at, issued_by, company_id, role_id)
                VALUES (:hash, :email, :type, :expiry, :issuer, :company, :role)
                """).param("hash", hash(code)).param("email", normalized).param("type", type.name()).param("expiry", Timestamp.from(expiry))
                .param("issuer", actor.id()).param("company", companyId, java.sql.Types.BIGINT).param("role", roleId, java.sql.Types.BIGINT).update();
        return new Issued(normalized, type, code, expiry);
    }

    Recipient consume(String code, String email, AccountApi.AccountType type) {
        String hash = hash(code);
        var recipient = db.sql("SELECT email, company_id, role_id, issued_by FROM registration_invitations WHERE token_hash = ?")
                .param(hash).query(Recipient.class).optional().orElseThrow(Invitations::invalidInvitation);
        if (!recipient.email().equals(Accounts.normalizeEmail(email))) throw invalidInvitation();
        if (recipient.companyId() != null) requireOwner(recipient.companyId(), recipient.issuedBy(), true);
        int updated = db.sql("""
                UPDATE registration_invitations SET used_at = CURRENT_TIMESTAMP
                WHERE token_hash = ? AND account_type = ?
                    AND used_at IS NULL AND expires_at > CURRENT_TIMESTAMP
                """).params(hash, type.name()).update();
        if (updated != 1) throw invalidInvitation();
        return recipient;
    }

    void enroll(Recipient recipient, long accountId) {
        if (recipient.companyId() == null) return;
        db.sql("INSERT INTO company_members (company_id, account_id, role_id) VALUES (?, ?, ?)")
                .params(recipient.companyId(), accountId, recipient.roleId()).update();
    }

    private void requireOwner(long companyId, long issuer, boolean redeeming) {
        var owner = db.sql("SELECT owner_id FROM companies WHERE id = ? AND archived = FALSE" + (redeeming ? " FOR UPDATE" : ""))
                .param(companyId).query(Long.class).optional();
        if (owner.isEmpty() || owner.get() != issuer) throw redeeming ? invalidInvitation() : ApiException.denied();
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
