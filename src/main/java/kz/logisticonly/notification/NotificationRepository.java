package kz.logisticonly.notification;

import java.util.List;
import kz.logisticonly.account.Accounts;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.web.bind.annotation.*;

import static kz.logisticonly.notification.Notifications.*;

@org.springframework.stereotype.Repository
class NotificationRepository {
    private final JdbcClient db;

    NotificationRepository(JdbcClient db) {
        this.db = db;
    }

    int deliver(Accounts.Account actor, Send input) {
        var key = new GeneratedKeyHolder();
        db.sql("INSERT INTO notifications (title, message, sent_by) VALUES (?, ?, ?)")
                .params(input.title().strip(), input.message().strip(), actor.id()).update(key, "id");
        long id = key.getKey().longValue();
        String insert = """
                INSERT INTO notification_recipients (notification_id, account_id)
                SELECT :id, a.id FROM accounts a WHERE a.active = TRUE
                """;
        return switch (input.audience()) {
            case ALL -> db.sql(insert).param("id", id).update();
            case USER -> db.sql(insert + " AND a.email = :email")
                    .param("id", id).param("email", Accounts.normalizeEmail(input.email())).update();
            case COMPANY -> db.sql(insert + """
                    AND EXISTS (SELECT 1 FROM companies c WHERE c.id = :company AND c.archived = FALSE
                        AND (c.owner_id = a.id OR EXISTS (SELECT 1 FROM company_members m
                            WHERE m.company_id = c.id AND m.account_id = a.id)))
                    """).param("id", id).param("company", input.companyId()).update();
        };
    }

    boolean unread(long accountId) {
        return db.sql("SELECT 1 FROM notification_recipients WHERE account_id = ? AND was_read = FALSE LIMIT 1")
                .param(accountId).query(Integer.class).optional().isPresent();
    }

    List<Item> open(long accountId) {
        var items = db.sql("""
                SELECT n.id, n.title, n.message, n.created_at, r.was_read
                FROM notification_recipients r JOIN notifications n ON n.id = r.notification_id
                WHERE r.account_id = ? ORDER BY n.id DESC
                """)
                .param(accountId)
                .query((row, index) -> new Item(row.getLong("id"), row.getString("title"),
                row.getString("message"), row.getTimestamp("created_at").toInstant(), row.getBoolean("was_read"))).list();
        var unreadIds = items.stream().filter(item -> !item.wasRead()).map(Item::id).toList();
        if (unreadIds.isEmpty()) {
            return items;
        }
        db.sql("""
                UPDATE notification_recipients SET was_read = TRUE
                WHERE account_id = :account AND notification_id IN (:ids) AND was_read = FALSE
                """).param("account", accountId).param("ids", unreadIds).update();
        return items.stream().map(item -> new Item(item.id(), item.title(), item.message(), item.createdAt(), true)).toList();
    }
}
