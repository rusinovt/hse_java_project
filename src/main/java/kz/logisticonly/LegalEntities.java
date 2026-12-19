package kz.logisticonly;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/companies/{companyId}/legal-entities")
class LegalEntities {
    record Entity(long id, String name, String taxId, String legalAddress, String bankDetails) {}
    record Input(@NotBlank @Size(max = 150) String name, @Size(max = 24) String taxId,
                 @Size(max = 300) String legalAddress, @Size(max = 500) String bankDetails) {}

    private final Accounts accounts;
    private final Companies companies;
    private final JdbcClient db;

    LegalEntities(Accounts accounts, Companies companies, JdbcClient db) {
        this.accounts = accounts;
        this.companies = companies;
        this.db = db;
    }

    @GetMapping
    List<Entity> list(Authentication auth, @PathVariable long companyId) {
        var access = companies.access(accounts.actor(auth, false), companyId);
        if (!access.permissions().contains(Companies.Permission.FINANCE)) throw ApiException.denied();
        return db.sql("SELECT id, name, tax_id, legal_address, bank_details FROM legal_entities WHERE company_id = ? ORDER BY name")
                .param(companyId).query(Entity.class).list();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    void create(Authentication auth, @PathVariable long companyId, @Valid @RequestBody Input input) {
        save(auth, companyId, null, input);
    }

    @PutMapping("/{entityId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void update(Authentication auth, @PathVariable long companyId, @PathVariable long entityId, @Valid @RequestBody Input input) {
        save(auth, companyId, entityId, input);
    }

    private void save(Authentication auth, long companyId, Long entityId, Input input) {
        if (!companies.access(accounts.actor(auth, false), companyId).manages()) throw ApiException.denied();
        try {
            if (entityId == null) {
                db.sql("INSERT INTO legal_entities (company_id, name, tax_id, legal_address, bank_details) VALUES (?, ?, ?, ?, ?)")
                        .params(companyId, input.name().strip(), clean(input.taxId()), clean(input.legalAddress()), clean(input.bankDetails())).update();
            } else if (db.sql("UPDATE legal_entities SET name = ?, tax_id = ?, legal_address = ?, bank_details = ? WHERE company_id = ? AND id = ?")
                    .params(input.name().strip(), clean(input.taxId()), clean(input.legalAddress()), clean(input.bankDetails()), companyId, entityId).update() == 0) {
                throw ApiException.missing();
            }
        } catch (DuplicateKeyException duplicate) {
            throw ApiException.conflict("Юрлицо с таким названием уже есть");
        }
    }

    private static String clean(String value) { return value == null ? "" : value.strip(); }
}
