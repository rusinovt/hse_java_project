package kz.logisticonly;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/companies/{companyId}/orders/{orderId}/delegations")
class Delegations {
    record Input(@NotBlank @Email @Size(max=190) String email, @Min(1) @Max(168) int hours) {}
    record Access(long accountId, String email, Instant expiresAt) {}
    private final Accounts accounts;
    private final Companies companies;
    private final Orders orders;
    private final JdbcClient db;

    Delegations(Accounts accounts, Companies companies, Orders orders, JdbcClient db) {
        this.accounts = accounts; this.companies = companies; this.orders = orders; this.db = db;
    }

    @GetMapping
    @Transactional
    List<Access> list(Authentication auth, @PathVariable long companyId, @PathVariable long orderId) {
        orders.requireDelegationManager(accounts.actor(auth, false), companyId, orderId);
        return db.sql("""
                SELECT a.id, a.email, d.expires_at FROM order_delegations d JOIN accounts a ON a.id = d.account_id
                WHERE d.company_id = ? AND d.order_id = ? AND a.active = TRUE AND d.expires_at > CURRENT_TIMESTAMP ORDER BY d.expires_at
                """).params(companyId, orderId).query((r, n) -> new Access(r.getLong(1), r.getString(2), r.getTimestamp(3).toInstant())).list();
    }

    @PutMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    void grant(Authentication auth, @PathVariable long companyId, @PathVariable long orderId, @Valid @RequestBody Input input) {
        var actor = accounts.actor(auth, false);
        orders.requireDelegationManager(actor, companyId, orderId);
        var substitute = accounts.byEmail(input.email());
        var permissions = companies.access(substitute, companyId).permissions();
        if (!substitute.active() || substitute.id() == actor.id() || !permissions.contains(Companies.Permission.ORDERS_READ)) {
            throw ApiException.invalid("Выберите другого действующего сотрудника компании с доступом к заказам");
        }
        var limit = Timestamp.from(Instant.now().plus(input.hours(), ChronoUnit.HOURS));
        db.sql("DELETE FROM order_delegations WHERE company_id = ? AND order_id = ? AND account_id = ?")
                .params(companyId, orderId, substitute.id()).update();
        db.sql("INSERT INTO order_delegations (company_id, order_id, account_id, expires_at) VALUES (?, ?, ?, ?)")
                .params(companyId, orderId, substitute.id(), limit).update();
        orders.addEvent(actor, companyId, orderId, "DELEGATION", "Временный доступ выдан: " + substitute.email());
    }

    @DeleteMapping("/{accountId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    void revoke(Authentication auth, @PathVariable long companyId, @PathVariable long orderId, @PathVariable long accountId) {
        var actor = accounts.actor(auth, false);
        orders.requireDelegationManager(actor, companyId, orderId);
        if (db.sql("DELETE FROM order_delegations WHERE company_id = ? AND order_id = ? AND account_id = ?")
                .params(companyId, orderId, accountId).update() == 0) throw ApiException.missing();
        orders.addEvent(actor, companyId, orderId, "DELEGATION", "Временный доступ отозван");
    }
}
