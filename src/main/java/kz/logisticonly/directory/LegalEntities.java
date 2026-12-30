package kz.logisticonly.directory;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import kz.logisticonly.account.Accounts;
import kz.logisticonly.common.ApiException;
import kz.logisticonly.company.Companies;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/companies/{companyId}/legal-entities")
public class LegalEntities {
    public record Entity(long id,
            String name,
            String taxId,
            String legalAddress,
            String bankDetails) {}
    public record Input(@NotBlank @Size(max = 150) String name, @Size(max = 24) String taxId,
                 @Size(max = 300) String legalAddress, @Size(max = 500) String bankDetails) {}

    private final Accounts accounts;
    private final Companies companies;
    private final DirectoryRepository data;

    LegalEntities(Accounts accounts, Companies companies, DirectoryRepository data) {
        this.accounts = accounts;
        this.companies = companies;
        this.data = data;
    }

    @GetMapping
    List<Entity> list(Authentication auth, @PathVariable long companyId) {
        var access = companies.access(accounts.actor(auth, false), companyId);
        if (!access.permissions().contains(Companies.Permission.FINANCE)) {
            throw ApiException.denied();
        }
        return data.listEntities(companyId);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    void create(Authentication auth,
            @PathVariable long companyId,
            @Valid @RequestBody Input input) {
        save(auth, companyId, null, input);
    }

    @PutMapping("/{entityId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void update(Authentication auth,
            @PathVariable long companyId,
            @PathVariable long entityId,
            @Valid @RequestBody Input input) {
        save(auth, companyId, entityId, input);
    }

    // Сохраняем реквизиты юрлица, которое можно выбрать плательщиком.
    private void save(Authentication auth, long companyId, Long entityId, Input input) {
        if (!companies.access(accounts.actor(auth, false), companyId).manages()) {
            throw ApiException.denied();
        }
        try {
            if (entityId == null) {
                data.insertEntity(companyId, input.name().strip(), clean(input.taxId()), clean(input.legalAddress()), clean(input.bankDetails()));
            } else if (data.updateEntity(input.name().strip(), clean(input.taxId()), clean(input.legalAddress()), clean(input.bankDetails()), companyId, entityId) == 0) {
                throw ApiException.missing();
            }
        } catch (DuplicateKeyException duplicate) {
            throw ApiException.conflict("Юрлицо с таким названием уже есть");
        }
    }

    private static String clean(String value) { return value == null ? "" : value.strip(); }
}
