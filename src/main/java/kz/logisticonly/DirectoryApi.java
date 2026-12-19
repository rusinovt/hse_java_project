package kz.logisticonly;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/companies/{companyId}/directory")
class DirectoryApi {
    enum Kind { CLIENT, CARRIER }
    record Counterparty(long id, Kind kind, String legalName, String taxId, String phone) {}
    record Input(@NotNull Kind kind, @NotBlank @Size(max = 150) String legalName,
                 @NotBlank @Pattern(regexp = "[0-9]{10,12}", message = "Укажите от 10 до 12 цифр") String taxId,
                 @Size(max = 40) String phone) {}

    private final Accounts accounts;
    private final Companies companies;
    private final Directory directory;

    DirectoryApi(Accounts accounts, Companies companies, Directory directory) {
        this.accounts = accounts;
        this.companies = companies;
        this.directory = directory;
    }

    @GetMapping
    List<Counterparty> list(Authentication auth, @PathVariable long companyId, @RequestParam(required = false) Kind kind) {
        check(auth, companyId, Companies.Permission.ORDERS_READ);
        return directory.list(companyId, kind);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    void create(Authentication auth, @PathVariable long companyId, @Valid @RequestBody Input input) {
        check(auth, companyId, Companies.Permission.ORDERS_EDIT);
        directory.save(companyId, null, input);
    }

    @PutMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void edit(Authentication auth, @PathVariable long companyId, @PathVariable long id, @Valid @RequestBody Input input) {
        check(auth, companyId, Companies.Permission.ORDERS_EDIT);
        directory.save(companyId, id, input);
    }

    private void check(Authentication auth, long companyId, Companies.Permission permission) {
        if (!companies.access(accounts.actor(auth, false), companyId).permissions().contains(permission)) throw ApiException.denied();
    }
}

@Service
class Directory {
    private static final String COLUMNS = "id, kind, legal_name, tax_id, phone";
    private final JdbcClient db;

    Directory(JdbcClient db) { this.db = db; }

    List<DirectoryApi.Counterparty> list(long companyId, DirectoryApi.Kind kind) {
        if (kind == null) return db.sql("SELECT " + COLUMNS + " FROM counterparties WHERE company_id = ? ORDER BY legal_name")
                .param(companyId).query(DirectoryApi.Counterparty.class).list();
        return db.sql("SELECT " + COLUMNS + " FROM counterparties WHERE company_id = ? AND kind = ? ORDER BY legal_name")
                .params(companyId, kind.name()).query(DirectoryApi.Counterparty.class).list();
    }

    DirectoryApi.Counterparty find(long companyId, long id, DirectoryApi.Kind kind) {
        return db.sql("SELECT " + COLUMNS + " FROM counterparties WHERE company_id = ? AND id = ? AND kind = ?")
                .params(companyId, id, kind.name()).query(DirectoryApi.Counterparty.class).optional().orElseThrow(ApiException::missing);
    }

    void save(long companyId, Long id, DirectoryApi.Input input) {
        String phone = input.phone() == null ? "" : input.phone().strip();
        try {
            if (id == null) {
                db.sql("INSERT INTO counterparties (company_id, kind, legal_name, tax_id, phone) VALUES (?, ?, ?, ?, ?)")
                        .params(companyId, input.kind().name(), input.legalName().strip(), input.taxId(), phone).update();
            } else {
                find(companyId, id, input.kind());
                db.sql("UPDATE counterparties SET legal_name = ?, tax_id = ?, phone = ? WHERE company_id = ? AND id = ?")
                        .params(input.legalName().strip(), input.taxId(), phone, companyId, id).update();
            }
        } catch (DuplicateKeyException duplicate) {
            throw ApiException.conflict("Контрагент с таким ИИН, БИН или ИНН уже есть");
        }
    }
}
