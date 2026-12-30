package kz.logisticonly.company;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import kz.logisticonly.account.Accounts;
import kz.logisticonly.common.ApiException;
import org.springframework.stereotype.Service;

@Service
public class Companies {
    // Здесь проверяется доступ к компаниям, ролям и разрешениям.
    public enum Permission { ORDERS_READ, ORDERS_EDIT, ORDERS_ALL, FINANCE, APPROVE_REPLACEMENT }

    public record Company(long id, String name, long ownerId) {}
    public record Workspace(long id,
            String name,
            boolean manages,
            Set<Permission> permissions,
            boolean owned,
            String bic,
            boolean testCompany) {}
    public record Archived(long id, String name, String bic, boolean testCompany) {}
    record TestTarget(String name, boolean testCompany) {}
    public record Role(long id, String name, Set<Permission> permissions) {}
    public record Member(long id,
            String fullName,
            String email,
            boolean owner,
            Long roleId,
            String roleName) {}
    public record Assignment(long companyId,
            String companyName,
            boolean owner,
            Long roleId,
            String roleName) {}

    private final CompanyRepository data;
    private final Accounts accounts;

    Companies(CompanyRepository data, Accounts accounts) {
        this.data = data;
        this.accounts = accounts;
    }

    // Выбираем компании, которые пользователь может видеть.
    public List<Workspace> list(Accounts.Account actor) {
        return data.listVisible(actor.id(), actor.globalAdmin()).stream()
                .map(item -> workspace(new Company(item.id(), item.name(), item.ownerId()), actor,
                        item.permissions(), item.bic(), item.testCompany()))
                .toList();
    }

    // Для сотрудника берём права из его роли именно в этой компании.
    public Workspace access(Accounts.Account actor, long companyId) {
        Company company = data.findActiveCompany(companyId).orElseThrow(ApiException::missing);
        if (actor.globalAdmin() || company.ownerId() == actor.id()) {
            return workspace(company, actor, null, "", false);
        }
        String permissions = data.findMemberPermissions(companyId, actor.id())
               .orElseThrow(ApiException::missing);
        return workspace(company, actor, permissions, "", false);
    }

    private Workspace workspace(Company company,
            Accounts.Account actor,
            String permissions,
            String bic,
            boolean testCompany) {
        boolean manages = actor.globalAdmin() || company.ownerId() == actor.id();
        return new Workspace(company.id(), company.name(), manages,
                manages ? EnumSet.allOf(Permission.class) : decode(permissions), company.ownerId() == actor.id(), bic, testCompany);
    }

    static Set<Permission> decode(String permissions) {
        if (permissions == null || permissions.isEmpty()) {
            return Set.of();
        }
        return Arrays.stream(permissions.split(",")).map(Permission::valueOf).collect(Collectors.toSet());
    }

    void requireManager(Accounts.Account actor, long companyId) {
        if (!access(actor, companyId).manages()) {
            throw ApiException.denied();
        }
    }

    public void saveBic(Accounts.Account actor, long companyId, String bic) {
        requireManager(actor, companyId);
        if (data.updateBic(bic, companyId) == 0) {
            throw ApiException.missing();
        }
    }

    // Собираем роли пользователя по компаниям для его профиля.
    public List<Assignment> assignments(Accounts.Account actor, long accountId) {
        accounts.adminProfile(actor, accountId);
        return data.listAssignments(accountId);
    }

    public List<Assignment> ownAssignments(Accounts.Account actor) {
        return data.listAssignments(actor.id());
    }

    public void rename(Accounts.Account actor, long companyId, String name) {
        requireManager(actor, companyId);
        data.renameCompany(name.strip(), companyId);
    }

    Company lockCompany(long companyId) {
        return data.lockActiveCompany(companyId).orElseThrow(ApiException::missing);
    }
}
