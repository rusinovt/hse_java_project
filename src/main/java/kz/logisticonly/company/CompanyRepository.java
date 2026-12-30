package kz.logisticonly.company;

import org.springframework.jdbc.support.GeneratedKeyHolder;
import java.util.Optional;
import java.util.List;
import static kz.logisticonly.company.Companies.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class CompanyRepository {
    record VisibleCompany(long id, String name, long ownerId, String bic, boolean testCompany, String permissions) {}
    record StoredRole(long id, String name, String permissions) {}

    private final JdbcClient db;

    CompanyRepository(JdbcClient db) {
        this.db = db;
    }

    // Удаляем связанные записи в порядке внешних ключей.
    void purgeCompanyData(long companyId) {
        lockCompanyOrders()
                .param(companyId)
                .query(Long.class)
                .list();
        deleteDocuments().param(companyId).update();
        deleteDelegations().param(companyId).update();
        deleteHistory().param(companyId).update();
        deleteTrips().param(companyId).update();
        clearReplacements()
                .param(companyId)
                .update();
        deleteOrders().param(companyId).update();
        deleteCounterparties().param(companyId).update();
        deleteLegalEntities().param(companyId).update();
        deleteMembers().param(companyId).update();
        deleteRoles().param(companyId).update();
        deleteCompany().param(companyId).update();
    }

    Optional<Company> lockActiveCompany(long companyId) {
        return db.sql("SELECT id, name, owner_id FROM companies WHERE id = ? AND archived = FALSE FOR UPDATE")
                .param(companyId)
                .query(Company.class)
                .optional();
    }

    int enableOwnership(long accountId) {
        return db.sql("UPDATE accounts SET can_own_company = TRUE WHERE id = ?")
                .param(accountId)
                .update();
    }

    int transferOwnership(long ownerId, long companyId) {
        return db.sql("UPDATE companies SET owner_id = ? WHERE id = ?")
                .params(ownerId, companyId)
                .update();
    }

    int removeNewOwnerFromMembers(long companyId, long ownerId) {
        return db.sql("DELETE FROM company_members WHERE company_id = ? AND account_id = ?")
                .params(companyId, ownerId)
                .update();
    }

    int renameCompany(String name, long companyId) {
        return db.sql("UPDATE companies SET name = ? WHERE id = ?")
                .params(name, companyId)
                .update();
    }

    List<Assignment> listAssignments(long accountId) {
        return db.sql("""
                SELECT c.id AS company_id, c.name AS company_name, TRUE AS owner, NULL AS role_id, 'Владелец' AS role_name
                FROM companies c WHERE c.owner_id = :account AND c.archived = FALSE
                UNION ALL
                SELECT c.id, c.name, FALSE, r.id, r.name FROM company_members m
                JOIN companies c ON c.id = m.company_id
                JOIN company_roles r ON r.company_id = m.company_id AND r.id = m.role_id
                WHERE m.account_id = :account AND c.archived = FALSE
                ORDER BY company_name
                """)
                .param("account", accountId)
                .query(Assignment.class)
                .list();
    }

    long countOwnedCompanies(long ownerId) {
        return db.sql("SELECT COUNT(*) FROM companies WHERE owner_id = ?")
                .param(ownerId)
                .query(Long.class)
                .single();
    }

    int requireOwnerLimit(long accountId) {
        return db.sql("SELECT company_limit FROM accounts WHERE id = ?")
                .param(accountId)
                .query(Integer.class)
                .single();
    }

    int updateBic(String bic, long companyId) {
        return db.sql("UPDATE companies SET bic = ? WHERE id = ? AND archived = FALSE")
                .params(bic, companyId)
                .update();
    }

    int setOwnerLimit(int limit, long accountId) {
        return db.sql("UPDATE accounts SET company_limit = ? WHERE id = ?")
                .params(limit, accountId)
                .update();
    }

    int restoreCompany(long ownerId, long companyId, long expectedOwnerId) {
        return db.sql("UPDATE companies SET owner_id = ?, archived = FALSE, archived_owner_id = NULL WHERE id = ? AND archived = TRUE AND archived_owner_id = ?")
                .params(ownerId, companyId, expectedOwnerId)
                .update();
    }

    Optional<Long> findArchivedOwner(long companyId) {
        return db.sql("SELECT archived_owner_id FROM companies WHERE id = ? AND archived = TRUE AND archived_owner_id IS NOT NULL")
                .param(companyId)
                .query(Long.class)
                .optional();
    }

    private JdbcClient.StatementSpec deleteCompany() {
        return db.sql("DELETE FROM companies WHERE id = ?");
    }

    private JdbcClient.StatementSpec deleteRoles() {
        return db.sql("DELETE FROM company_roles WHERE company_id = ?");
    }

    private JdbcClient.StatementSpec deleteMembers() {
        return db.sql("DELETE FROM company_members WHERE company_id = ?");
    }

    private JdbcClient.StatementSpec deleteLegalEntities() {
        return db.sql("DELETE FROM legal_entities WHERE company_id = ?");
    }

    private JdbcClient.StatementSpec deleteCounterparties() {
        return db.sql("DELETE FROM counterparties WHERE company_id = ?");
    }

    private JdbcClient.StatementSpec deleteOrders() {
        return db.sql("DELETE FROM transport_orders WHERE company_id = ?");
    }

    private JdbcClient.StatementSpec clearReplacements() {
        return db.sql("UPDATE transport_orders SET replaces_order_id = NULL WHERE company_id = ?");
    }

    private JdbcClient.StatementSpec deleteTrips() {
        return db.sql("DELETE FROM trips WHERE company_id = ?");
    }

    private JdbcClient.StatementSpec deleteHistory() {
        return db.sql("DELETE FROM order_history WHERE company_id = ?");
    }

    private JdbcClient.StatementSpec deleteDelegations() {
        return db.sql("DELETE FROM order_delegations WHERE company_id = ?");
    }

    private JdbcClient.StatementSpec deleteDocuments() {
        return db.sql("DELETE FROM signed_order_documents WHERE company_id = ?");
    }

    private JdbcClient.StatementSpec lockCompanyOrders() {
        return db.sql("SELECT id FROM transport_orders WHERE company_id = ? ORDER BY id FOR UPDATE");
    }

    Optional<TestTarget> lockPurgeTarget(long companyId) {
        return db.sql("SELECT name, test_company FROM companies WHERE id = ? FOR UPDATE")
                .param(companyId)
                .query(TestTarget.class)
                .optional();
    }

    int markTestCompany(boolean testCompany, long companyId) {
        return db.sql("UPDATE companies SET test_company = ? WHERE id = ?")
                .params(testCompany, companyId)
                .update();
    }

    List<Archived> listArchived() {
        return db.sql("SELECT id, name, bic, test_company FROM companies WHERE archived = TRUE ORDER BY name, id")
                .query(Archived.class)
                .list();
    }

    int archiveCompany(long ownerId, long companyId) {
        return db.sql("UPDATE companies SET archived = TRUE, archived_owner_id = ?, owner_id = NULL WHERE id = ?")
                .params(ownerId, companyId)
                .update();
    }

    int insertDefaultRole(long companyId, String name, String permissions) {
        return db.sql("INSERT INTO company_roles (company_id, name, permissions) VALUES (?, ?, ?)")
                .params(companyId, name, permissions)
                .update();
    }

    long insertCompany(String name, long ownerId) {
        var key = new GeneratedKeyHolder();
        db.sql("INSERT INTO companies (name, owner_id) VALUES (?, ?)")
                .params(name, ownerId)
                .update(key, "id");
        return key.getKey().longValue();
    }

    boolean findOwnershipEligibility(long accountId) {
        return db.sql("SELECT can_own_company FROM accounts WHERE id = ?")
                .param(accountId)
                .query(Boolean.class)
                .single();
    }

    boolean checkCreationEligibility(long accountId) {
        return db.sql("""
                SELECT can_own_company AND company_limit > (SELECT COUNT(*) FROM companies WHERE owner_id = a.id)
                FROM accounts a WHERE id = ?
                """)
                .param(accountId)
                .query(Boolean.class)
                .single();
    }

    Optional<String> findMemberPermissions(long companyId, long accountId) {
        return db.sql("""
                SELECT r.permissions FROM company_members m
                JOIN company_roles r ON r.company_id = m.company_id AND r.id = m.role_id
                WHERE m.company_id = ? AND m.account_id = ?
                """)
                .params(companyId, accountId)
                .query(String.class)
                .optional();
    }

    Optional<Company> findActiveCompany(long companyId) {
        return db.sql("SELECT id, name, owner_id FROM companies WHERE id = ? AND archived = FALSE")
                .param(companyId)
                .query(Company.class)
                .optional();
    }

    List<VisibleCompany> listVisible(long accountId, boolean admin) {
        return db.sql("""
                SELECT c.id, c.name, c.owner_id, r.permissions, c.bic, c.test_company
                FROM companies c
                LEFT JOIN company_members m ON c.id = m.company_id AND m.account_id = :user
                LEFT JOIN company_roles r ON r.company_id = c.id AND r.id = m.role_id
                WHERE c.archived = FALSE AND (:admin = TRUE OR c.owner_id = :user OR m.account_id IS NOT NULL)
                ORDER BY c.name, c.id
                """)
                .param("user", accountId)
                .param("admin", admin)
                .query(VisibleCompany.class)
                .list();
    }

    int deleteMember(long companyId, long accountId) {
        return db.sql("DELETE FROM company_members WHERE company_id = ? AND account_id = ?")
                .params(companyId, accountId)
                .update();
    }

    int updateMemberRole(long roleId, long companyId, long accountId) {
        return db.sql("UPDATE company_members SET role_id = ? WHERE company_id = ? AND account_id = ?")
                .params(roleId, companyId, accountId)
                .update();
    }

    int insertMember(long companyId, long accountId, long roleId) {
        return db.sql("INSERT INTO company_members (company_id, account_id, role_id) VALUES (?, ?, ?)")
                .params(companyId, accountId, roleId)
                .update();
    }

    Optional<Long> findMemberRole(long companyId, long accountId) {
        return db.sql("SELECT role_id FROM company_members WHERE company_id = ? AND account_id = ?")
                .params(companyId, accountId)
                .query(Long.class)
                .optional();
    }

    List<Member> listMembers(long companyId) {
        return db.sql("""
                SELECT a.id, a.full_name, a.email, TRUE AS owner, NULL AS role_id, 'Владелец' AS role_name
                FROM companies c JOIN accounts a ON c.owner_id = a.id WHERE c.id = :company
                UNION ALL
                SELECT a.id, a.full_name, a.email, FALSE AS owner, r.id, r.name
                FROM company_members m JOIN accounts a ON m.account_id = a.id
                JOIN company_roles r ON r.company_id = m.company_id AND r.id = m.role_id
                WHERE m.company_id = :company AND a.active = TRUE
                ORDER BY owner DESC, full_name
                """)
                .param("company", companyId)
                .query(Member.class)
                .list();
    }

    Optional<Long> findRole(long companyId, long roleId) {
        return db.sql("SELECT id FROM company_roles WHERE company_id = ? AND id = ?")
                .params(companyId, roleId)
                .query(Long.class)
                .optional();
    }

    int updateRole(String name, String permissions, long companyId, long roleId) {
        return db.sql("UPDATE company_roles SET name = ?, permissions = ? WHERE company_id = ? AND id = ?")
                .params(name, permissions, companyId, roleId)
                .update();
    }

    int insertRole(long companyId, String name, String permissions) {
        return db.sql("INSERT INTO company_roles (company_id, name, permissions) VALUES (?, ?, ?)")
                .params(companyId, name, permissions)
                .update();
    }

    List<StoredRole> listRoles(long companyId) {
        return db.sql("SELECT id, name, permissions FROM company_roles WHERE company_id = ? ORDER BY name")
                .param(companyId)
                .query(StoredRole.class)
                .list();
    }

    int deleteRole(long companyId, long roleId) {
        return db.sql("DELETE FROM company_roles WHERE company_id = ? AND id = ?")
                .params(companyId, roleId)
                .update();
    }

    long countRoleMembers(long companyId, long roleId) {
        return db.sql("SELECT COUNT(*) FROM company_members WHERE company_id = ? AND role_id = ?")
                .params(companyId, roleId)
                .query(Long.class)
                .single();
    }

    Optional<Integer> findOwnerLimit(long accountId) {
        return db.sql("SELECT company_limit FROM accounts WHERE id = ?")
                .param(accountId)
                .query(Integer.class)
                .optional();
    }
}
