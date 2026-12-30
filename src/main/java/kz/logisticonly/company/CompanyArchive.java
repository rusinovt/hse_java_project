package kz.logisticonly.company;

import kz.logisticonly.account.Accounts;
import kz.logisticonly.common.ApiException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.List;

@Service
class CompanyArchive {
    private final CompanyRepository data;
    private final Companies companies;
    private final CompanyOwnership ownership;
    private final Accounts accounts;

    CompanyArchive(CompanyRepository data, Companies companies, CompanyOwnership ownership, Accounts accounts) {
        this.data = data;
        this.companies = companies;
        this.ownership = ownership;
        this.accounts = accounts;
    }

    @Transactional
    public void archive(Accounts.Account actor, long companyId) {
        companies.requireManager(actor, companyId);
        var company = companies.lockCompany(companyId);
        if (company.ownerId() != actor.id()) {
            throw ApiException.denied();
        }
        data.archiveCompany(company.ownerId(), companyId);
    }

    public List<Companies.Archived> archived(Accounts.Account actor) {
        Accounts.requireAdmin(actor);
        return data.listArchived();
    }

    public void setTestCompany(Accounts.Account actor, long companyId, boolean testCompany) {
        Accounts.requireAdmin(actor);
        if (data.markTestCompany(testCompany, companyId) == 0) {
            throw ApiException.missing();
        }
    }

    // Сначала удаляем связанные записи, потом саму тестовую компанию.
    @Transactional
    public void purgeTestCompany(Accounts.Account actor, long companyId, String confirmation) {
        Accounts.requireAdmin(actor);
        var target = data.lockPurgeTarget(companyId).orElseThrow(ApiException::missing);
        if (!target.testCompany()) {
            throw ApiException.conflict("Сначала пометьте компанию как тестовую");
        }
        if (!target.name().equals(confirmation)) {
            throw ApiException.invalid("Введите точное название компании");
        }

        data.purgeCompanyData(companyId);
    }

    @Transactional
    public void restore(Accounts.Account actor, long companyId) {
        Accounts.requireAdmin(actor);
        long owner = data.findArchivedOwner(companyId).orElseThrow(ApiException::missing);
        accounts.lockActiveAccount(owner);
        ownership.requireOwnerCapacity(owner);
        if (data.restoreCompany(owner, companyId, owner) == 0) throw ApiException.missing();
    }
}
