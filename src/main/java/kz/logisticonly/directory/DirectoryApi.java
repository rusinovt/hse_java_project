package kz.logisticonly.directory;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import kz.logisticonly.account.Accounts;
import kz.logisticonly.common.ApiException;
import kz.logisticonly.company.Companies;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/companies/{companyId}/directory")
public class DirectoryApi {
    public enum Kind { CLIENT, CARRIER }
    public record Counterparty(long id, Kind kind, String legalName, String taxId, String phone) {}
    public record Input(@NotNull Kind kind, @NotBlank @Size(max = 150) String legalName,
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
    List<Counterparty> list(Authentication auth,
            @PathVariable long companyId,
            @RequestParam(required = false) Kind kind) {
        check(auth, companyId, Companies.Permission.ORDERS_READ);
        return directory.list(companyId, kind);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    void create(Authentication auth,
            @PathVariable long companyId,
            @Valid @RequestBody Input input) {
        check(auth, companyId, Companies.Permission.ORDERS_EDIT);
        directory.save(companyId, null, input);
    }

    @PutMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void edit(Authentication auth,
            @PathVariable long companyId,
            @PathVariable long id,
            @Valid @RequestBody Input input) {
        check(auth, companyId, Companies.Permission.ORDERS_EDIT);
        directory.save(companyId, id, input);
    }

    private void check(Authentication auth, long companyId, Companies.Permission permission) {
        if (!companies.access(accounts.actor(auth, false), companyId).permissions().contains(permission)) {
            throw ApiException.denied();
        }
    }
}
