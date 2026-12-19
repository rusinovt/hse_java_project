package kz.logisticonly;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class Companies {
    enum Permission { ORDERS_READ, ORDERS_EDIT, ORDERS_ALL, FINANCE, APPROVE_REPLACEMENT }

    record Company(long id, String name, long ownerId) {}
    record Workspace(long id, String name, boolean manages, Set<Permission> permissions, boolean owned, String bic, boolean testCompany) {}
    record Archived(long id, String name, String bic, boolean testCompany) {}
    private record TestTarget(String name, boolean testCompany) {}
    record Role(long id, String name, Set<Permission> permissions) {}
    record Member(long id, String fullName, String email, boolean owner, Long roleId, String roleName) {}
    record Assignment(long companyId, String companyName, boolean owner, Long roleId, String roleName) {}

    private final JdbcClient db;
    private final Accounts accounts;

    Companies(JdbcClient db, Accounts accounts) {
        this.db = db;
        this.accounts = accounts;
    }

    List<Workspace> list(Accounts.Account actor) {
        return db.sql("""
                SELECT c.id, c.name, c.owner_id, r.permissions, c.bic, c.test_company
                FROM companies c
                LEFT JOIN company_members m ON c.id = m.company_id AND m.account_id = :user
                LEFT JOIN company_roles r ON r.company_id = c.id AND r.id = m.role_id
                WHERE c.archived = FALSE AND (:admin = TRUE OR c.owner_id = :user OR m.account_id IS NOT NULL)
                ORDER BY c.name, c.id
                """).param("user", actor.id()).param("admin", actor.globalAdmin())
                .query((rs, row) -> workspace(new Company(rs.getLong("id"), rs.getString("name"), rs.getLong("owner_id")),
                        actor, rs.getString("permissions"), rs.getString("bic"), rs.getBoolean("test_company"))).list();
    }

    Workspace access(Accounts.Account actor, long companyId) {
        Company company = db.sql("SELECT id, name, owner_id FROM companies WHERE id = ? AND archived = FALSE")
                .param(companyId).query(Company.class).optional().orElseThrow(ApiException::missing);
        if (actor.globalAdmin() || company.ownerId() == actor.id()) return workspace(company, actor, null, "", false);
        String permissions = db.sql("""
                SELECT r.permissions FROM company_members m
                JOIN company_roles r ON r.company_id = m.company_id AND r.id = m.role_id
                WHERE m.company_id = ? AND m.account_id = ?
                """).params(companyId, actor.id()).query(String.class).optional().orElseThrow(ApiException::missing);
        return workspace(company, actor, permissions, "", false);
    }

    private Workspace workspace(Company company, Accounts.Account actor, String permissions, String bic, boolean testCompany) {
        boolean manages = actor.globalAdmin() || company.ownerId() == actor.id();
        return new Workspace(company.id(), company.name(), manages,
                manages ? EnumSet.allOf(Permission.class) : decode(permissions), company.ownerId() == actor.id(), bic, testCompany);
    }

    private static Set<Permission> decode(String permissions) {
        if (permissions == null || permissions.isEmpty()) return Set.of();
        return Arrays.stream(permissions.split(",")).map(Permission::valueOf).collect(Collectors.toSet());
    }

    private void requireManager(Accounts.Account actor, long companyId) {
        if (!access(actor, companyId).manages()) throw ApiException.denied();
    }

    boolean canCreate(Accounts.Account actor) {
        return actor.globalAdmin() || db.sql("""
                SELECT can_own_company AND company_limit > (SELECT COUNT(*) FROM companies WHERE owner_id = a.id)
                FROM accounts a WHERE id = ?
                """).param(actor.id()).query(Boolean.class).single();
    }

    boolean ownerAccount(Accounts.Account actor) {
        return db.sql("SELECT can_own_company FROM accounts WHERE id = ?").param(actor.id()).query(Boolean.class).single();
    }

    @Transactional
    void create(Accounts.Account actor, String name, String ownerEmail) {
        if (!actor.globalAdmin() && (ownerEmail != null || !ownerAccount(actor))) throw ApiException.denied();
        if (actor.globalAdmin() && (ownerEmail == null || ownerEmail.isBlank())) throw ApiException.invalid("Введите email владельца");
        var owner = actor.globalAdmin() ? accounts.byEmail(ownerEmail) : actor;
        accounts.lockActiveAccount(owner.id());
        requireOwnerCapacity(owner.id());
        var key = new org.springframework.jdbc.support.GeneratedKeyHolder();
        db.sql("INSERT INTO companies (name, owner_id) VALUES (?, ?)").params(name.strip(), owner.id()).update(key, "id");
        db.sql("UPDATE accounts SET can_own_company = TRUE WHERE id = ?").param(owner.id()).update();
        createDefaultRoles(db, key.getKey().longValue());
    }

    static void createDefaultRoles(JdbcClient db, long companyId) {
        for (String name : List.of("Менеджер", "Руководитель", "Финансовый директор")) {
            String rights = "ORDERS_READ,ORDERS_EDIT,FINANCE";
            if (!name.equals("Менеджер")) rights += ",ORDERS_ALL,APPROVE_REPLACEMENT";
            db.sql("INSERT INTO company_roles (company_id, name, permissions) VALUES (?, ?, ?)")
                    .params(companyId, name, rights).update();
        }
    }

    @Transactional
    void archive(Accounts.Account actor, long companyId) {
        requireManager(actor, companyId);
        var company = lockCompany(companyId);
        if (company.ownerId() != actor.id()) throw ApiException.denied();
        db.sql("UPDATE companies SET archived = TRUE, archived_owner_id = ?, owner_id = NULL WHERE id = ?")
                .params(company.ownerId(), companyId).update();
    }

    List<Archived> archived(Accounts.Account actor) {
        requireSystemAdmin(actor);
        return db.sql("SELECT id, name, bic, test_company FROM companies WHERE archived = TRUE ORDER BY name, id").query(Archived.class).list();
    }

    void setTestCompany(Accounts.Account actor, long companyId, boolean testCompany) {
        requireSystemAdmin(actor);
        if (db.sql("UPDATE companies SET test_company = ? WHERE id = ?").params(testCompany, companyId).update() == 0) {
            throw ApiException.missing();
        }
    }

    @Transactional
    void purgeTestCompany(Accounts.Account actor, long companyId, String confirmation) {
        requireSystemAdmin(actor);
        var target = db.sql("SELECT name, test_company FROM companies WHERE id = ? FOR UPDATE")
                .param(companyId).query(TestTarget.class).optional().orElseThrow(ApiException::missing);
        if (!target.testCompany()) throw ApiException.conflict("Сначала пометьте компанию как тестовую");
        if (!target.name().equals(confirmation)) throw ApiException.invalid("Введите точное название компании");

        db.sql("SELECT id FROM transport_orders WHERE company_id = ? ORDER BY id FOR UPDATE").param(companyId).query(Long.class).list();
        db.sql("DELETE FROM signed_order_documents WHERE company_id = ?").param(companyId).update();
        db.sql("DELETE FROM order_delegations WHERE company_id = ?").param(companyId).update();
        db.sql("DELETE FROM order_history WHERE company_id = ?").param(companyId).update();
        db.sql("DELETE FROM trips WHERE company_id = ?").param(companyId).update();
        db.sql("UPDATE transport_orders SET replaces_order_id = NULL WHERE company_id = ?").param(companyId).update();
        db.sql("DELETE FROM transport_orders WHERE company_id = ?").param(companyId).update();
        db.sql("DELETE FROM counterparties WHERE company_id = ?").param(companyId).update();
        db.sql("DELETE FROM legal_entities WHERE company_id = ?").param(companyId).update();
        db.sql("DELETE FROM company_members WHERE company_id = ?").param(companyId).update();
        db.sql("DELETE FROM company_roles WHERE company_id = ?").param(companyId).update();
        db.sql("DELETE FROM companies WHERE id = ?").param(companyId).update();
    }

    @Transactional
    void restore(Accounts.Account actor, long companyId) {
        requireSystemAdmin(actor);
        long owner = db.sql("SELECT archived_owner_id FROM companies WHERE id = ? AND archived = TRUE AND archived_owner_id IS NOT NULL")
                .param(companyId).query(Long.class).optional().orElseThrow(ApiException::missing);
        accounts.lockActiveAccount(owner);
        requireOwnerCapacity(owner);
        if (db.sql("UPDATE companies SET owner_id = ?, archived = FALSE, archived_owner_id = NULL WHERE id = ? AND archived = TRUE AND archived_owner_id = ?")
                .params(owner, companyId, owner).update() == 0) throw ApiException.missing();
    }

    @Transactional
    void setOwnerLimit(Accounts.Account actor, long owner, int limit) {
        requireSystemAdmin(actor);
        accounts.lockActiveAccount(owner);
        db.sql("UPDATE accounts SET company_limit = ? WHERE id = ?").params(limit, owner).update();
    }

    int ownerLimit(Accounts.Account actor, long owner) {
        requireSystemAdmin(actor);
        return db.sql("SELECT company_limit FROM accounts WHERE id = ?").param(owner).query(Integer.class).optional().orElseThrow(ApiException::missing);
    }

    void saveBic(Accounts.Account actor, long companyId, String bic) {
        requireManager(actor, companyId);
        if (db.sql("UPDATE companies SET bic = ? WHERE id = ? AND archived = FALSE").params(bic, companyId).update() == 0) throw ApiException.missing();
    }

    private static void requireSystemAdmin(Accounts.Account actor) {
        if (!actor.globalAdmin()) throw ApiException.denied();
    }

    private void requireOwnerCapacity(long owner) {
        int limit = db.sql("SELECT company_limit FROM accounts WHERE id = ?").param(owner).query(Integer.class).single();
        long count = db.sql("SELECT COUNT(*) FROM companies WHERE owner_id = ?").param(owner).query(Long.class).single();
        if (count >= limit) throw ApiException.conflict("Достигнут лимит компаний владельца");
    }

    @Transactional
    void deleteRole(Accounts.Account actor, long companyId, long roleId) {
        requireManager(actor, companyId);
        lockCompany(companyId);
        requireManager(actor, companyId);
        if (db.sql("SELECT COUNT(*) FROM company_members WHERE company_id = ? AND role_id = ?")
                .params(companyId, roleId).query(Long.class).single() != 0) {
            throw ApiException.conflict("Сначала назначьте сотрудникам другую роль");
        }
        if (db.sql("DELETE FROM company_roles WHERE company_id = ? AND id = ?").params(companyId, roleId).update() == 0) throw ApiException.missing();
    }

    List<Assignment> assignments(Accounts.Account actor, long accountId) {
        accounts.adminProfile(actor, accountId);
        return db.sql("""
                SELECT c.id AS company_id, c.name AS company_name, TRUE AS owner, NULL AS role_id, 'Владелец' AS role_name
                FROM companies c WHERE c.owner_id = :account AND c.archived = FALSE
                UNION ALL
                SELECT c.id, c.name, FALSE, r.id, r.name FROM company_members m
                JOIN companies c ON c.id = m.company_id
                JOIN company_roles r ON r.company_id = m.company_id AND r.id = m.role_id
                WHERE m.account_id = :account AND c.archived = FALSE
                ORDER BY company_name
                """).param("account", accountId).query(Assignment.class).list();
    }

    void rename(Accounts.Account actor, long companyId, String name) {
        requireManager(actor, companyId);
        db.sql("UPDATE companies SET name = ? WHERE id = ?").params(name.strip(), companyId).update();
    }

    List<Role> roles(Accounts.Account actor, long companyId) {
        requireManager(actor, companyId);
        return db.sql("SELECT id, name, permissions FROM company_roles WHERE company_id = ? ORDER BY name")
                .param(companyId).query((rs, row) -> new Role(rs.getLong(1), rs.getString(2), decode(rs.getString(3)))).list();
    }

    void saveRole(Accounts.Account actor, long companyId, Long roleId, String name, Set<Permission> permissions) {
        requireManager(actor, companyId);
        if ((permissions.contains(Permission.ORDERS_EDIT) || permissions.contains(Permission.FINANCE) || permissions.contains(Permission.ORDERS_ALL))
                && !permissions.contains(Permission.ORDERS_READ)) {
            throw ApiException.invalid("Для прав на работу с заказами включите просмотр заказов");
        }
        String encoded = permissions.stream().sorted().map(Enum::name).collect(Collectors.joining(","));
        try {
            if (roleId == null) {
                db.sql("INSERT INTO company_roles (company_id, name, permissions) VALUES (?, ?, ?)")
                        .params(companyId, name.strip(), encoded).update();
            } else {
                requireRole(companyId, roleId);
                db.sql("UPDATE company_roles SET name = ?, permissions = ? WHERE company_id = ? AND id = ?")
                        .params(name.strip(), encoded, companyId, roleId).update();
            }
        } catch (DuplicateKeyException duplicate) {
            throw ApiException.conflict("Роль с таким названием уже есть");
        }
    }

    private void requireRole(long companyId, long roleId) {
        if (db.sql("SELECT id FROM company_roles WHERE company_id = ? AND id = ?")
                .params(companyId, roleId).query(Long.class).optional().isEmpty()) throw ApiException.missing();
    }

    List<Member> members(Accounts.Account actor, long companyId) {
        requireManager(actor, companyId);
        return db.sql("""
                SELECT a.id, a.full_name, a.email, TRUE AS owner, NULL AS role_id, 'Владелец' AS role_name
                FROM companies c JOIN accounts a ON c.owner_id = a.id WHERE c.id = :company
                UNION ALL
                SELECT a.id, a.full_name, a.email, FALSE AS owner, r.id, r.name
                FROM company_members m JOIN accounts a ON m.account_id = a.id
                JOIN company_roles r ON r.company_id = m.company_id AND r.id = m.role_id
                WHERE m.company_id = :company AND a.active = TRUE
                ORDER BY owner DESC, full_name
                """).param("company", companyId).query(Member.class).list();
    }

    @Transactional
    void assign(Accounts.Account actor, long companyId, String email, long roleId) {
        requireManager(actor, companyId);
        var target = accounts.byEmail(email);
        accounts.lockActiveAccount(target.id());
        Company company = lockCompany(companyId);
        requireManager(actor, companyId);
        requireRole(companyId, roleId);
        if (company.ownerId() == target.id() || target.globalAdmin()) {
            throw ApiException.conflict("У этой учётной записи уже полный доступ");
        }
        var existing = db.sql("SELECT role_id FROM company_members WHERE company_id = ? AND account_id = ?")
                .params(companyId, target.id()).query(Long.class).optional();
        if (existing.isEmpty()) {
            db.sql("INSERT INTO company_members (company_id, account_id, role_id) VALUES (?, ?, ?)")
                    .params(companyId, target.id(), roleId).update();
        } else {
            db.sql("UPDATE company_members SET role_id = ? WHERE company_id = ? AND account_id = ?")
                    .params(roleId, companyId, target.id()).update();
        }
    }

    @Transactional
    void removeMember(Accounts.Account actor, long companyId, long accountId) {
        lockCompany(companyId);
        requireManager(actor, companyId);
        if (db.sql("DELETE FROM company_members WHERE company_id = ? AND account_id = ?")
                .params(companyId, accountId).update() == 0) throw ApiException.missing();
    }

    @Transactional
    void transfer(Accounts.Account actor, long companyId, long newOwnerId) {
        accounts.lockActiveAccount(newOwnerId);
        lockCompany(companyId);
        requireManager(actor, companyId);
        requireOwnerCapacity(newOwnerId);
        if (db.sql("DELETE FROM company_members WHERE company_id = ? AND account_id = ?")
                .params(companyId, newOwnerId).update() == 0) throw ApiException.invalid("Выберите сотрудника компании");
        try {
            db.sql("UPDATE companies SET owner_id = ? WHERE id = ?").params(newOwnerId, companyId).update();
            db.sql("UPDATE accounts SET can_own_company = TRUE WHERE id = ?").param(newOwnerId).update();
        } catch (DuplicateKeyException duplicate) {
            throw ApiException.conflict("Этот сотрудник уже владеет другой компанией");
        }
    }

    private Company lockCompany(long companyId) {
        return db.sql("SELECT id, name, owner_id FROM companies WHERE id = ? AND archived = FALSE FOR UPDATE")
                .param(companyId).query(Company.class).optional().orElseThrow(ApiException::missing);
    }
}
