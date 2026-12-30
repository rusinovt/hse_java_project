package db.migration;

import java.sql.Statement;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

public class V8__company_limits_and_documents extends BaseJavaMigration {
    @Override
    public void migrate(Context context) throws Exception {
        // Миграция добавляет новые поля компаний, заказов и таблицу документов.
        var connection = context.getConnection();
        boolean mysql = connection.getMetaData().getDatabaseProductName().equals("MySQL");
        try (Statement sql = connection.createStatement()) {
            sql.execute("CREATE INDEX companies_owner_lookup ON companies (owner_id)");
            if (mysql) {
                sql.execute("ALTER TABLE companies DROP INDEX owner_id");
            } else {
                String constraint;
                try (var rows = sql.executeQuery("""
                        SELECT CONSTRAINT_NAME FROM INFORMATION_SCHEMA.TABLE_CONSTRAINTS
                        WHERE TABLE_NAME = 'COMPANIES' AND CONSTRAINT_TYPE = 'UNIQUE'
                        """)) {
                    if (!rows.next()) throw new IllegalStateException("Не найдено ограничение владельца");
                    constraint = rows.getString(1);
                }
                sql.execute("ALTER TABLE companies DROP CONSTRAINT " + constraint);
            }
            sql.execute("ALTER TABLE accounts ADD COLUMN company_limit INT NOT NULL DEFAULT 1");
            sql.execute("ALTER TABLE companies ADD COLUMN bic VARCHAR(11) NOT NULL DEFAULT ''");
            sql.execute("ALTER TABLE transport_orders ADD COLUMN domestic BOOLEAN");
            sql.execute("ALTER TABLE transport_orders ADD COLUMN vat_percent DECIMAL(7,4)");
            sql.execute("CREATE TABLE signed_order_documents (company_id BIGINT NOT NULL, order_id BIGINT NOT NULL, pdf "
                    + (mysql ? "MEDIUMBLOB" : "BLOB") + " NOT NULL, PRIMARY KEY (company_id, order_id), "
                    + "FOREIGN KEY (company_id, order_id) REFERENCES transport_orders(company_id, id))");
        }
    }
}
