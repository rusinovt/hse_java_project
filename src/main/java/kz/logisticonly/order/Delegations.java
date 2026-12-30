package kz.logisticonly.order;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import kz.logisticonly.account.Accounts;
import kz.logisticonly.common.ApiException;
import kz.logisticonly.company.Companies;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/companies/{companyId}/orders/{orderId}/delegations")
public class Delegations {
    public record Input(@NotBlank @Email @Size(max=190) String email,
            @Min(1) @Max(168) int hours) {}
    public record Access(long accountId, String email, Instant expiresAt) {}
    private final Accounts accounts;
    private final Companies companies;
    private final Orders orders;
    private final OrderPersistence data;

    Delegations(Accounts accounts, Companies companies, Orders orders, OrderPersistence data) {
        this.accounts = accounts; this.companies = companies; this.orders = orders; this.data = data;
    }

    @GetMapping
    @Transactional
    List<Access> list(Authentication auth,
            @PathVariable long companyId,
            @PathVariable long orderId) {
        orders.requireDelegationManager(accounts.actor(auth, false), companyId, orderId);
        return data.listDelegations(companyId, orderId);
    }

    // Даём коллеге доступ к одному заказу на указанный срок.
    @PutMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    void grant(Authentication auth,
            @PathVariable long companyId,
            @PathVariable long orderId,
            @Valid @RequestBody Input input) {
        var actor = accounts.actor(auth, false);
        orders.requireDelegationManager(actor, companyId, orderId);
        var substitute = accounts.byEmail(input.email());
        var permissions = companies.access(substitute, companyId).permissions();
        if (!substitute.active() || substitute.id() == actor.id() || !permissions.contains(Companies.Permission.ORDERS_READ)) {
            throw ApiException.invalid("Выберите другого действующего сотрудника компании с доступом к заказам");
        }
        var limit = Timestamp.from(Instant.now().plus(input.hours(), ChronoUnit.HOURS));
        data.deleteDelegation(companyId, orderId, substitute.id());
        data.insertDelegation(companyId, orderId, substitute.id(), limit);
        orders.addEvent(actor, companyId, orderId, "DELEGATION", "Временный доступ выдан: " + substitute.email());
    }

    @DeleteMapping("/{accountId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    void revoke(Authentication auth,
            @PathVariable long companyId,
            @PathVariable long orderId,
            @PathVariable long accountId) {
        var actor = accounts.actor(auth, false);
        orders.requireDelegationManager(actor, companyId, orderId);
        if (data.deleteDelegation(companyId, orderId, accountId) == 0) throw ApiException.missing();
        orders.addEvent(actor, companyId, orderId, "DELEGATION", "Временный доступ отозван");
    }
}
