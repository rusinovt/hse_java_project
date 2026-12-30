package kz.logisticonly.account;

import org.springframework.jdbc.support.GeneratedKeyHolder;
import java.util.Optional;
import java.util.List;
import kz.logisticonly.account.Invitations.Recipient;
import kz.logisticonly.account.Accounts.Account;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class AccountRepository {
    private static final String ACCOUNT_COLUMNS = "id, email, full_name, password_hash, global_admin, active, must_change_password, credential_version";

    private final JdbcClient db;

    AccountRepository(JdbcClient db) {
        this.db = db;
    }

    Optional<Long> lockActiveAccount(long accountId) {
        return db.sql("SELECT id FROM accounts WHERE id = ? AND active = TRUE FOR UPDATE")
                .param(accountId)
                .query(Long.class)
                .optional();
    }

    int restore(long accountId) {
        return db.sql("UPDATE accounts SET active = TRUE, credential_version = credential_version + 1 WHERE id = ? AND active = FALSE")
                .param(accountId)
                .update();
    }

    int deactivate(long accountId) {
        return db.sql("UPDATE accounts SET active = FALSE, credential_version = credential_version + 1 WHERE id = ?")
                .param(accountId)
                .update();
    }

    long countOwnedCompanies(long accountId) {
        return db.sql("SELECT COUNT(*) FROM companies WHERE owner_id = ?")
                .param(accountId)
                .query(Long.class)
                .single();
    }

    Optional<Account> lockAccount(long accountId) {
        return db.sql("SELECT " + ACCOUNT_COLUMNS + " FROM accounts WHERE id = ? FOR UPDATE")
                .param(accountId)
                .query(Account.class)
                .optional();
    }

    int resetPassword(String passwordHash, long accountId) {
        return db.sql("""
                UPDATE accounts SET password_hash = ?, must_change_password = TRUE, credential_version = credential_version + 1
                WHERE id = ? AND active = TRUE
                """)
                .params(passwordHash, accountId)
                .update();
    }

    Optional<Account> findById(long accountId) {
        return db.sql("SELECT " + ACCOUNT_COLUMNS + " FROM accounts WHERE id = ?")
                .param(accountId)
                .query(Account.class)
                .optional();
    }

    List<Account> listAccounts() {
        return db.sql("SELECT " + ACCOUNT_COLUMNS + " FROM accounts ORDER BY id")
                .query(Account.class)
                .list();
    }

    Optional<Account> findActiveCredential(long accountId, long credentialVersion) {
        return db.sql("SELECT " + ACCOUNT_COLUMNS + " FROM accounts WHERE id = ? AND active = TRUE AND credential_version = ?")
                .params(accountId, credentialVersion)
                .query(Account.class)
                .optional();
    }

    long countActiveAdmins() {
        return db.sql("SELECT COUNT(*) FROM accounts WHERE global_admin = TRUE AND active = TRUE")
                .query(Long.class)
                .single();
    }

    int insertAccount(String email, String fullName, String passwordHash, boolean admin, boolean temporary) {
        return db.sql("INSERT INTO accounts (email, full_name, password_hash, global_admin, must_change_password) VALUES (?, ?, ?, ?, ?)")
                .params(email, fullName, passwordHash, admin, temporary)
                .update();
    }

    long insertInitialCompany(String companyName, long ownerId) {
        var key = new GeneratedKeyHolder();
        db.sql("INSERT INTO companies (name, owner_id) VALUES (?, ?)")
                .params(companyName, ownerId)
                .update(key, "id");
        return key.getKey().longValue();
    }

    int enableOwnership(long accountId) {
        return db.sql("UPDATE accounts SET can_own_company = TRUE WHERE id = ?")
                .param(accountId)
                .update();
    }

    Optional<Account> findByEmail(String email) {
        return db.sql("SELECT " + ACCOUNT_COLUMNS + " FROM accounts WHERE email = ?")
                .param(email)
                .query(Account.class)
                .optional();
    }

    int changeEmail(long accountId, long credentialVersion, String value) {
        return db.sql("""
                    UPDATE accounts SET email = ?, credential_version = credential_version + 1
                    WHERE id = ? AND credential_version = ? AND active = TRUE
                    """)
                .params(value, accountId, credentialVersion)
                .update();
    }

    int changePassword(long accountId, long credentialVersion, String value) {
        return db.sql("""
                UPDATE accounts SET password_hash = ?, must_change_password = FALSE, credential_version = credential_version + 1
                WHERE id = ? AND credential_version = ? AND active = TRUE
                """)
                .params(value, accountId, credentialVersion)
                .update();
    }

    int renameAccount(long accountId, long credentialVersion, String value) {
        return db.sql("UPDATE accounts SET full_name = ? WHERE id = ? AND credential_version = ? AND active = TRUE")
                .params(value, accountId, credentialVersion)
                .update();
    }

    Optional<Long> findOwner(boolean redeeming, long companyId) {
        return db.sql("SELECT owner_id FROM companies WHERE id = ? AND archived = FALSE" + (redeeming ? " FOR UPDATE" : ""))
                .param(companyId)
                .query(Long.class)
                .optional();
    }

    int insertMember(long companyId, long accountId, long roleId) {
        return db.sql("INSERT INTO company_members (company_id, account_id, role_id) VALUES (?, ?, ?)")
                .params(companyId, accountId, roleId)
                .update();
    }

    int redeemInvitation(String hash, String type) {
        return db.sql("""
                UPDATE registration_invitations SET used_at = CURRENT_TIMESTAMP
                WHERE token_hash = ? AND account_type = ?
                    AND used_at IS NULL AND expires_at > CURRENT_TIMESTAMP
                """)
                .params(hash, type)
                .update();
    }

    Optional<Recipient> findRecipient(String hash) {
        return db.sql("SELECT email, company_id, role_id, issued_by FROM registration_invitations WHERE token_hash = ?")
                .param(hash)
                .query(Recipient.class)
                .optional();
    }

    int insertInvitation(String hash, String email, String type, java.sql.Timestamp expiry, long issuerId, Long companyId, Long roleId) {
        return db.sql("""
                INSERT INTO registration_invitations (token_hash, email, account_type, expires_at, issued_by, company_id, role_id)
                VALUES (:hash, :email, :type, :expiry, :issuer, :company, :role)
                """)
                .param("hash", hash)
                .param("email", email)
                .param("type", type)
                .param("expiry", expiry)
                .param("issuer", issuerId)
                .param("company", companyId, java.sql.Types.BIGINT)
                .param("role", roleId, java.sql.Types.BIGINT)
                .update();
    }

    long countAccountsByEmail(String email) {
        return db.sql("SELECT COUNT(*) FROM accounts WHERE email = ?")
                .param(email)
                .query(Long.class)
                .single();
    }

    Optional<Long> findRole(long companyId, long roleId) {
        return db.sql("SELECT id FROM company_roles WHERE company_id = ? AND id = ?")
                .params(companyId, roleId)
                .query(Long.class)
                .optional();
    }
}
