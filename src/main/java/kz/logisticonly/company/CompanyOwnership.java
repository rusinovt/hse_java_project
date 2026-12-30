package kz.logisticonly.company;

import kz.logisticonly.account.Accounts;
import kz.logisticonly.common.ApiException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.dao.DuplicateKeyException;

@Service
public class CompanyOwnership {
    private final CompanyRepository data;
    private final Companies companies;
    private final Accounts accounts;
    private final DefaultCompanyRoles defaultRoles;

    CompanyOwnership(CompanyRepository data, Companies companies, Accounts accounts, DefaultCompanyRoles defaultRoles) {
        this.data = data;
        this.companies = companies;
        this.accounts = accounts;
        this.defaultRoles = defaultRoles;
    }

    public boolean canCreate(Accounts.Account actor) {
        return actor.globalAdmin() || data.checkCreationEligibility(actor.id());
    }

    public boolean ownerAccount(Accounts.Account actor) {
        return data.findOwnershipEligibility(actor.id());
    }

    // Перед созданием компании проверяем лимит владельца.
    @Transactional
    public void create(Accounts.Account actor, String name, String ownerEmail) {
        if (!actor.globalAdmin() && (ownerEmail != null || !ownerAccount(actor))) {
            throw ApiException.denied();
        }
        if (actor.globalAdmin() && (ownerEmail == null || ownerEmail.isBlank())) {
            throw ApiException.invalid("Введите email владельца");
        }
        var owner = actor.globalAdmin() ? accounts.byEmail(ownerEmail) : actor;
        accounts.lockActiveAccount(owner.id());
        requireOwnerCapacity(owner.id());
        long companyId = data.insertCompany(name.strip(), owner.id());
        data.enableOwnership(owner.id());
        defaultRoles.create(companyId);
    }

    @Transactional
    public void setOwnerLimit(Accounts.Account actor, long owner, int limit) {
        Accounts.requireAdmin(actor);
        accounts.lockActiveAccount(owner);
        data.setOwnerLimit(limit, owner);
    }

    public int ownerLimit(Accounts.Account actor, long owner) {
        Accounts.requireAdmin(actor);
        return data.findOwnerLimit(owner)
                .orElseThrow(ApiException::missing);
    }

    void requireOwnerCapacity(long owner) {
        int limit = data.requireOwnerLimit(owner);
        long count = data.countOwnedCompanies(owner);
        if (count >= limit) {
            throw ApiException.conflict("Достигнут лимит компаний владельца");
        }
    }

    // Проверяем нового владельца и передаём ему компанию.
    @Transactional
    public void transfer(Accounts.Account actor, long companyId, long newOwnerId) {
        accounts.lockActiveAccount(newOwnerId);
        companies.lockCompany(companyId);
        companies.requireManager(actor, companyId);
        requireOwnerCapacity(newOwnerId);
        if (data.removeNewOwnerFromMembers(companyId, newOwnerId) == 0) throw ApiException.invalid("Выберите сотрудника компании");
        try {
            data.transferOwnership(newOwnerId, companyId);
            data.enableOwnership(newOwnerId);
        } catch (DuplicateKeyException duplicate) {
            throw ApiException.conflict("Этот сотрудник уже владеет другой компанией");
        }
    }
}
