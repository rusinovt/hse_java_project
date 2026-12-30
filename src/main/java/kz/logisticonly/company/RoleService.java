package kz.logisticonly.company;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import kz.logisticonly.account.Accounts;
import kz.logisticonly.common.ApiException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import static kz.logisticonly.company.Companies.*;

@Service
class RoleService {
    private final CompanyRepository data;
    private final Accounts accounts;
    private final Companies companies;

    RoleService(CompanyRepository data, Accounts accounts, Companies companies) {
        this.data = data;
        this.accounts = accounts;
        this.companies = companies;
    }

    @Transactional
    public void deleteRole(Accounts.Account actor, long companyId, long roleId) {
        companies.requireManager(actor, companyId);
        companies.lockCompany(companyId);
        companies.requireManager(actor, companyId);
        if (data.countRoleMembers(companyId, roleId) != 0) {
            throw ApiException.conflict("Сначала назначьте сотрудникам другую роль");
        }
        if (data.deleteRole(companyId, roleId) == 0) {
            throw ApiException.missing();
        }
    }

    public List<Role> roles(Accounts.Account actor, long companyId) {
        companies.requireManager(actor, companyId);
        return data.listRoles(companyId).stream()
                .map(role -> new Role(role.id(), role.name(), decode(role.permissions())))
                .toList();
    }

    // Создаём роль или меняем её название и набор прав.
    public void saveRole(Accounts.Account actor,
            long companyId,
            Long roleId,
            String name,
            Set<Permission> permissions) {
        companies.requireManager(actor, companyId);
        if ((permissions.contains(Permission.ORDERS_EDIT) || permissions.contains(Permission.FINANCE) || permissions.contains(Permission.ORDERS_ALL))
                && !permissions.contains(Permission.ORDERS_READ)) {
            throw ApiException.invalid("Для прав на работу с заказами включите просмотр заказов");
        }
        String encoded = permissions.stream().sorted().map(Enum::name).collect(Collectors.joining(","));
        try {
            if (roleId == null) {
                data.insertRole(companyId, name.strip(), encoded);
            } else {
                requireRole(companyId, roleId);
                data.updateRole(name.strip(), encoded, companyId, roleId);
            }
        } catch (DuplicateKeyException duplicate) {
            throw ApiException.conflict("Роль с таким названием уже есть");
        }
    }

    private void requireRole(long companyId, long roleId) {
        if (data.findRole(companyId, roleId).isEmpty()) throw ApiException.missing();
    }

    // Показываем сотрудников компании вместе с их ролями.
    public List<Member> members(Accounts.Account actor, long companyId) {
        companies.requireManager(actor, companyId);
        return data.listMembers(companyId);
    }

    // Находим сотрудника по почте и назначаем ему роль в выбранной компании.
    @Transactional
    public void assign(Accounts.Account actor, long companyId, String email, long roleId) {
        companies.requireManager(actor, companyId);
        var target = accounts.byEmail(email);
        accounts.lockActiveAccount(target.id());
        Company company = companies.lockCompany(companyId);
        companies.requireManager(actor, companyId);
        requireRole(companyId, roleId);
        if (company.ownerId() == target.id() || target.globalAdmin()) {
            throw ApiException.conflict("У этой учётной записи уже полный доступ");
        }
        var existing = data.findMemberRole(companyId, target.id());
        if (existing.isEmpty()) {
            data.insertMember(companyId, target.id(), roleId);
        } else {
            data.updateMemberRole(roleId, companyId, target.id());
        }
    }

    @Transactional
    public void removeMember(Accounts.Account actor, long companyId, long accountId) {
        companies.lockCompany(companyId);
        companies.requireManager(actor, companyId);
        if (data.deleteMember(companyId, accountId) == 0) throw ApiException.missing();
    }

}
