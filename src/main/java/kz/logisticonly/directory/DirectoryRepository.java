package kz.logisticonly.directory;

import java.util.Optional;
import java.util.List;
import kz.logisticonly.directory.LegalEntities.Entity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class DirectoryRepository {
    private static final String COLUMNS = "id, kind, legal_name, tax_id, phone";

    private final JdbcClient db;

    DirectoryRepository(JdbcClient db) {
        this.db = db;
    }

    int updateCounterparty(String legalName, String taxId, String phone, long companyId, long id) {
        return db.sql("UPDATE counterparties SET legal_name = ?, tax_id = ?, phone = ? WHERE company_id = ? AND id = ?")
                .params(legalName, taxId, phone, companyId, id)
                .update();
    }

    int insertCounterparty(long companyId, String kind, String legalName, String taxId, String phone) {
        return db.sql("INSERT INTO counterparties (company_id, kind, legal_name, tax_id, phone) VALUES (?, ?, ?, ?, ?)")
                .params(companyId, kind, legalName, taxId, phone)
                .update();
    }

    Optional<DirectoryApi.Counterparty> findCounterparty(long companyId, long id, String kind) {
        return db.sql("SELECT " + COLUMNS + " FROM counterparties WHERE company_id = ? AND id = ? AND kind = ?")
                .params(companyId, id, kind)
                .query(DirectoryApi.Counterparty.class)
                .optional();
    }

    List<DirectoryApi.Counterparty> listByKind(long companyId, String kind) {
        return db.sql("SELECT " + COLUMNS + " FROM counterparties WHERE company_id = ? AND kind = ? ORDER BY legal_name")
                .params(companyId, kind)
                .query(DirectoryApi.Counterparty.class)
                .list();
    }

    List<DirectoryApi.Counterparty> listAll(long companyId) {
        return db.sql("SELECT " + COLUMNS + " FROM counterparties WHERE company_id = ? ORDER BY legal_name")
                .param(companyId)
                .query(DirectoryApi.Counterparty.class)
                .list();
    }

    int updateEntity(String name, String taxId, String address, String bankDetails, long companyId, long id) {
        return db.sql("UPDATE legal_entities SET name = ?, tax_id = ?, legal_address = ?, bank_details = ? WHERE company_id = ? AND id = ?")
                .params(name, taxId, address, bankDetails, companyId, id)
                .update();
    }

    int insertEntity(long companyId, String name, String taxId, String address, String bankDetails) {
        return db.sql("INSERT INTO legal_entities (company_id, name, tax_id, legal_address, bank_details) VALUES (?, ?, ?, ?, ?)")
                .params(companyId, name, taxId, address, bankDetails)
                .update();
    }

    List<Entity> listEntities(long companyId) {
        return db.sql("SELECT id, name, tax_id, legal_address, bank_details FROM legal_entities WHERE company_id = ? ORDER BY name")
                .param(companyId)
                .query(Entity.class)
                .list();
    }
}
