package kz.logisticonly.account;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import kz.logisticonly.common.ApiException;
import kz.logisticonly.company.Companies;
import kz.logisticonly.company.CompanyOwnership;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class AccountApi {
    // Здесь находятся HTTP-запросы для регистрации, входа и управления профилем.
    public enum AccountType { EMPLOYEE, OWNER }
    public record Registration(@Email @NotBlank @Size(max = 190) String email,
                        @NotBlank @Size(max = 150) String fullName,
                        @NotBlank @Size(max = 72) String password,
                        @NotNull AccountType type, @Size(max = 150) String companyName,
                        @NotBlank @Pattern(regexp = "[A-Za-z0-9_-]{43}") String invitationCode) {}
    public record Invitation(@Email @NotBlank @Size(max = 190) String email,
            @NotNull AccountType type) {}
    public record Administrator(@Email @NotBlank @Size(max = 190) String email,
            @NotBlank @Size(max = 150) String fullName) {}
    public record Name(@NotBlank @Size(max = 150) String fullName) {}
    public record OwnerLimit(@NotNull @jakarta.validation.constraints.Min(0) Integer limit) {}
    public record PasswordChange(@NotBlank @Size(max = 72) String oldPassword,
            @NotBlank @Size(max = 72) String newPassword) {}
    public record EmailChange(@Email @NotBlank @Size(max = 190) String email,
            @NotBlank @Size(max = 72) String password) {}

    private final Accounts accounts;
    private final Companies companies;
    private final CompanyOwnership ownership;
    private final Invitations invitations;

    AccountApi(Accounts accounts, Companies companies, CompanyOwnership ownership, Invitations invitations) {
        this.accounts = accounts;
        this.companies = companies;
        this.ownership = ownership;
        this.invitations = invitations;
    }

    @GetMapping("/auth/csrf")
    Map<String, String> csrf(CsrfToken token) { return Map.of("token", token.getToken(), "header", token.getHeaderName()); }

    @PostMapping("/auth/register")
    @ResponseStatus(HttpStatus.CREATED)
    Accounts.Profile register(@Valid @RequestBody Registration input) {
        // Владелец при регистрации дополнительно создаёт свою компанию.
        String company = null;
        if (input.type() == AccountType.OWNER) {
            if (input.companyName() == null || input.companyName().isBlank()) {
                throw ApiException.invalid("Введите название компании");
            }
            company = input.companyName().strip();
        }
        return accounts.register(input.email(), input.fullName(), input.password(), company, input.type(), input.invitationCode());
    }

    @GetMapping("/account")
    Accounts.Profile profile(Authentication auth) { return accounts.actor(auth, true).profile(); }

    @GetMapping("/account/assignments")
    List<Companies.Assignment> ownAssignments(Authentication auth) {
        return companies.ownAssignments(accounts.actor(auth, false));
    }

    @PatchMapping("/account")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void rename(Authentication auth, @Valid @RequestBody Name input) {
        accounts.rename(accounts.actor(auth, false), input.fullName());
    }

    @PostMapping("/account/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void changePassword(Authentication auth,
            @Valid @RequestBody PasswordChange input,
            HttpServletRequest request) {
        // После смены пароля старую сессию закрываем, чтобы вход нужно было выполнить заново.
        accounts.changePassword(accounts.actor(auth, true), input.oldPassword(), input.newPassword());
        request.getSession(false).invalidate();
    }

    @PostMapping("/account/email")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void changeEmail(Authentication auth,
            @Valid @RequestBody EmailChange input,
            HttpServletRequest request) {
        accounts.changeEmail(accounts.actor(auth, false), input.email(), input.password());
        request.getSession(false).invalidate();
    }

    @DeleteMapping("/account")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(Authentication auth, HttpServletRequest request) {
        var actor = accounts.actor(auth, false);
        accounts.deactivate(actor, actor.id());
        request.getSession(false).invalidate();
    }

    @GetMapping("/admin/accounts")
    List<Accounts.Profile> list(Authentication auth) { return accounts.list(accounts.actor(auth, false)); }

    @PostMapping("/admin/accounts")
    ResponseEntity<Accounts.CreatedAdmin> createAdministrator(Authentication auth,
            @Valid @RequestBody Administrator input) {
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore())
                .body(accounts.createAdministrator(accounts.actor(auth, false), input.email(), input.fullName()));
    }

    @PostMapping("/admin/invitations")
    ResponseEntity<Invitations.Issued> invite(Authentication auth,
            @Valid @RequestBody Invitation input) {
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore())
                .body(invitations.issue(accounts.actor(auth, false), input.email(), input.type()));
    }

    @GetMapping("/admin/accounts/{id}")
    Map<String, Object> adminProfile(Authentication auth, @PathVariable long id) {
        var actor = accounts.actor(auth, false);
        return Map.of("profile", accounts.adminProfile(actor, id), "assignments", companies.assignments(actor, id),
                "companyLimit", ownership.ownerLimit(actor, id));
    }

    @PutMapping("/admin/accounts/{id}/company-limit")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void ownerLimit(Authentication auth,
            @PathVariable long id,
            @Valid @RequestBody OwnerLimit input) {
        ownership.setOwnerLimit(accounts.actor(auth, false), id, input.limit());
    }

    @PostMapping("/admin/accounts/{id}/restore")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void restore(Authentication auth, @PathVariable long id) {
        accounts.restore(accounts.actor(auth, false), id);
    }

    @PostMapping("/admin/accounts/{id}/reset-password")
    ResponseEntity<Map<String, String>> reset(Authentication auth, @PathVariable long id) {
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(accounts.resetPassword(accounts.actor(auth, false), id));
    }

    @DeleteMapping("/admin/accounts/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deactivate(Authentication auth, @PathVariable long id) {
        var actor = accounts.actor(auth, false);
        if (!actor.globalAdmin()) {
            throw ApiException.denied();
        }
        accounts.deactivate(actor, id);
    }
}
