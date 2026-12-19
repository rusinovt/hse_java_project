package kz.logisticonly;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Set;
import kz.logisticonly.Companies.Permission;
import org.springframework.http.HttpStatus;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/companies")
class CompanyApi {
    record Name(@NotBlank @Size(max = 150) String name) {}
    record Create(@NotBlank @Size(max = 150) String name, @Email @Size(max = 190) String ownerEmail) {}
    record RoleInput(@NotBlank @Size(max = 80) String name, @NotNull Set<@NotNull Permission> permissions) {}
    record Assignment(@NotBlank @Email @Size(max = 190) String email, @Positive long roleId) {}
    record Transfer(@Positive long accountId) {}
    record TestClassification(@NotNull Boolean testCompany) {}
    record Bic(@NotNull @jakarta.validation.constraints.Pattern(regexp = "(?:[A-Z]{4}[A-Z]{2}[A-Z0-9]{2}(?:[A-Z0-9]{3})?)?") String bic) {}

    private final Companies companies;
    private final Accounts accounts;
    private final Invitations invitations;

    CompanyApi(Companies companies, Accounts accounts, Invitations invitations) {
        this.companies = companies;
        this.accounts = accounts;
        this.invitations = invitations;
    }

    @PostMapping("/{companyId}/invitations")
    ResponseEntity<Invitations.Issued> invite(Authentication auth, @PathVariable long companyId, @Valid @RequestBody Assignment input) {
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore())
                .body(invitations.issueForCompany(accounts.actor(auth, false), companyId, input.roleId(), input.email()));
    }

    @GetMapping
    List<Companies.Workspace> list(Authentication auth) { return companies.list(accounts.actor(auth, false)); }

    @GetMapping("/archived")
    List<Companies.Archived> archived(Authentication auth) { return companies.archived(accounts.actor(auth, false)); }

    @PostMapping("/{companyId}/restore")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void restore(Authentication auth, @PathVariable long companyId) { companies.restore(accounts.actor(auth, false), companyId); }

    @PutMapping("/{companyId}/test-classification")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void classifyTestCompany(Authentication auth, @PathVariable long companyId, @Valid @RequestBody TestClassification input) {
        companies.setTestCompany(accounts.actor(auth, false), companyId, input.testCompany());
    }

    @PostMapping("/{companyId}/purge-test")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void purgeTestCompany(Authentication auth, @PathVariable long companyId, @Valid @RequestBody Name input) {
        companies.purgeTestCompany(accounts.actor(auth, false), companyId, input.name());
    }

    @PutMapping("/{companyId}/bic")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void bic(Authentication auth, @PathVariable long companyId, @Valid @RequestBody Bic input) {
        companies.saveBic(accounts.actor(auth, false), companyId, input.bic());
    }

    @GetMapping("/can-create")
    boolean canCreate(Authentication auth) { return companies.canCreate(accounts.actor(auth, false)); }

    @GetMapping("/owner-account")
    boolean ownerAccount(Authentication auth) { return companies.ownerAccount(accounts.actor(auth, false)); }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    void create(Authentication auth, @Valid @RequestBody Create input) {
        companies.create(accounts.actor(auth, false), input.name(), input.ownerEmail());
    }

    @DeleteMapping("/{companyId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void archive(Authentication auth, @PathVariable long companyId) {
        companies.archive(accounts.actor(auth, false), companyId);
    }

    @PatchMapping("/{companyId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void rename(Authentication auth, @PathVariable long companyId, @Valid @RequestBody Name input) {
        companies.rename(accounts.actor(auth, false), companyId, input.name());
    }

    @GetMapping("/{companyId}/roles")
    List<Companies.Role> roles(Authentication auth, @PathVariable long companyId) {
        return companies.roles(accounts.actor(auth, false), companyId);
    }

    @PostMapping("/{companyId}/roles")
    @ResponseStatus(HttpStatus.CREATED)
    void role(Authentication auth, @PathVariable long companyId, @Valid @RequestBody RoleInput input) {
        companies.saveRole(accounts.actor(auth, false), companyId, null, input.name(), input.permissions());
    }

    @PutMapping("/{companyId}/roles/{roleId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void updateRole(Authentication auth, @PathVariable long companyId, @PathVariable long roleId,
                    @Valid @RequestBody RoleInput input) {
        companies.saveRole(accounts.actor(auth, false), companyId, roleId, input.name(), input.permissions());
    }

    @DeleteMapping("/{companyId}/roles/{roleId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deleteRole(Authentication auth, @PathVariable long companyId, @PathVariable long roleId) {
        companies.deleteRole(accounts.actor(auth, false), companyId, roleId);
    }

    @GetMapping("/{companyId}/members")
    List<Companies.Member> members(Authentication auth, @PathVariable long companyId) {
        return companies.members(accounts.actor(auth, false), companyId);
    }

    @PutMapping("/{companyId}/members")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void assign(Authentication auth, @PathVariable long companyId, @Valid @RequestBody Assignment input) {
        companies.assign(accounts.actor(auth, false), companyId, input.email(), input.roleId());
    }

    @DeleteMapping("/{companyId}/members/{accountId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void remove(Authentication auth, @PathVariable long companyId, @PathVariable long accountId) {
        companies.removeMember(accounts.actor(auth, false), companyId, accountId);
    }

    @PostMapping("/{companyId}/transfer")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void transfer(Authentication auth, @PathVariable long companyId, @Valid @RequestBody Transfer input) {
        companies.transfer(accounts.actor(auth, false), companyId, input.accountId());
    }
}
