package kz.logisticonly;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/notifications")
class Notifications {
    enum Audience { ALL, COMPANY, USER }
    record Send(@NotNull Audience audience, @Positive Long companyId, @Email @Size(max = 190) String email,
                @NotBlank @Size(max = 150) String title, @NotBlank @Size(max = 3000) String message) {}
    record Delivery(int recipients) {}
    record Item(long id, String title, String message, Instant createdAt, @JsonProperty("was_read") boolean wasRead) {}

    private final Accounts accounts;
    private final JdbcClient db;

    Notifications(Accounts accounts, JdbcClient db) {
        this.accounts = accounts;
        this.db = db;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    Delivery send(Authentication auth, @Valid @RequestBody Send input) {
        var actor = accounts.actor(auth, false);
        Accounts.requireAdmin(actor);
        if (input.audience() == Audience.COMPANY && input.companyId() == null) throw ApiException.invalid("Выберите компанию");
        if (input.audience() == Audience.USER && (input.email() == null || input.email().isBlank())) {
            throw ApiException.invalid("Укажите email получателя");
        }
        var key = new GeneratedKeyHolder();
        db.sql("INSERT INTO notifications (title, message, sent_by) VALUES (?, ?, ?)")
                .params(input.title().strip(), input.message().strip(), actor.id()).update(key, "id");
        long id = key.getKey().longValue();
        String insert = """
                INSERT INTO notification_recipients (notification_id, account_id)
                SELECT :id, a.id FROM accounts a WHERE a.active = TRUE
                """;
        int sent = switch (input.audience()) {
            case ALL -> db.sql(insert).param("id", id).update();
            case USER -> db.sql(insert + " AND a.email = :email")
                    .param("id", id).param("email", Accounts.normalizeEmail(input.email())).update();
            case COMPANY -> db.sql(insert + """
                    AND EXISTS (SELECT 1 FROM companies c WHERE c.id = :company AND c.archived = FALSE
                        AND (c.owner_id = a.id OR EXISTS (SELECT 1 FROM company_members m
                            WHERE m.company_id = c.id AND m.account_id = a.id)))
                    """).param("id", id).param("company", input.companyId()).update();
        };
        if (sent == 0) throw ApiException.invalid("Активные получатели не найдены");
        return new Delivery(sent);
    }

    @GetMapping("/unread")
    boolean unread(Authentication auth) {
        long accountId = accounts.actor(auth, false).id();
        return db.sql("SELECT 1 FROM notification_recipients WHERE account_id = ? AND was_read = FALSE LIMIT 1")
                .param(accountId).query(Integer.class).optional().isPresent();
    }

    @PostMapping("/open")
    @Transactional
    List<Item> open(Authentication auth) {
        long accountId = accounts.actor(auth, false).id();
        var items = db.sql("""
                SELECT n.id, n.title, n.message, n.created_at, r.was_read
                FROM notification_recipients r JOIN notifications n ON n.id = r.notification_id
                WHERE r.account_id = ? ORDER BY n.id DESC
                """).param(accountId).query((row, index) -> new Item(row.getLong("id"), row.getString("title"),
                row.getString("message"), row.getTimestamp("created_at").toInstant(), row.getBoolean("was_read"))).list();
        var unreadIds = items.stream().filter(item -> !item.wasRead()).map(Item::id).toList();
        if (unreadIds.isEmpty()) return items;
        db.sql("""
                UPDATE notification_recipients SET was_read = TRUE
                WHERE account_id = :account AND notification_id IN (:ids) AND was_read = FALSE
                """).param("account", accountId).param("ids", unreadIds).update();
        return items.stream().map(item -> new Item(item.id(), item.title(), item.message(), item.createdAt(), true)).toList();
    }
}
