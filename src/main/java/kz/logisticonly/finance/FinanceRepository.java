package kz.logisticonly.finance;

import kz.logisticonly.finance.Settlements.Payment;
import kz.logisticonly.finance.Settlements.Adjustment;
import kz.logisticonly.finance.FinanceRegister.Row;
import kz.logisticonly.order.Orders;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import kz.logisticonly.finance.FinanceRegister.PaymentRow;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class FinanceRepository {

    private final JdbcClient db;

    FinanceRepository(JdbcClient db) {
        this.db = db;
    }

    List<PaymentRow> paymentRows(long companyId, List<Long> payerIds) {
        String selection = payerIds.isEmpty() ? "" : " AND t.payer_id IN (:payers)";
        var query = selectPaymentRows(selection).param("company", companyId);
        if (!payerIds.isEmpty()) {
            query.param("payers", payerIds);
        }
        return query.query((r, n) -> new PaymentRow(r.getLong(1), r.getLong(2), r.getString(3), r.getString(4),
                r.getString(5), r.getString(6), r.getString(7), r.getBigDecimal(8), r.getObject(9, LocalDate.class),
                r.getBoolean(10), r.getString(11), r.getObject(12, LocalDate.class), r.getBigDecimal(13))).list();
    }

    private JdbcClient.StatementSpec selectPaymentRows(String selection) {
        return db.sql("""
                SELECT o.id, t.id, t.carrier, p.name, t.carrier_tax_id, t.carrier_account, t.carrier_swift,
                    COALESCE(t.payment_plan_kzt, CASE WHEN t.currency = 'KZT' THEN t.cost + COALESCE(
                        (SELECT SUM(a.carrier_amount) FROM trip_adjustments a WHERE a.trip_id = t.id), 0) END) AS amount_kzt,
                    t.carrier_due_date, t.carrier_paid, o.client, t.documents_sent,
                    COALESCE((SELECT SUM(p.amount_kzt) FROM trip_payments p WHERE p.trip_id = t.id AND p.direction = 'CARRIER'),0) AS actual
                FROM trips t JOIN transport_orders o ON o.company_id = t.company_id AND o.id = t.order_id
                LEFT JOIN legal_entities p ON p.company_id = t.company_id AND p.id = t.payer_id
                WHERE t.company_id = :company AND o.status = 'CLOSED' AND o.pending_cancellation IS NULL
                    AND t.documents_received IS NOT NULL AND t.documents_sent IS NOT NULL
                """ + selection + " ORDER BY t.carrier_due_date, o.id, t.id");
    }

    List<Row> listRegister(long companyId) {
        return db.sql("""
                SELECT t.id, o.id, o.created_at, o.client, t.carrier, o.status,
                       t.documents_received, t.documents_sent, t.carrier_due_date, t.customer_due_date,
                       t.carrier_paid, t.customer_paid
                FROM trips t JOIN transport_orders o ON o.company_id = t.company_id AND o.id = t.order_id
                WHERE t.company_id = ? ORDER BY o.id DESC, t.id DESC
                """)
                .param(companyId)
                .query((r, n) -> new Row(r.getLong(1), r.getLong(2), r.getTimestamp(3).toInstant(),
                r.getString(4), r.getString(5), Orders.Status.valueOf(r.getString(6)), r.getObject(7, LocalDate.class),
                r.getObject(8, LocalDate.class), r.getObject(9, LocalDate.class), r.getObject(10, LocalDate.class),
                r.getBoolean(11), r.getBoolean(12)))
                .list();
    }

    record PeriodTrip(
            long actorId,
            String name,
            String orderCurrency,
            String tripCurrency,
            BigDecimal income,
            BigDecimal cost,
            BigDecimal exchangeRate,
            BigDecimal vatPercent,
            BigDecimal incomeTaxPercent,
            BigDecimal customerExtra,
            BigDecimal carrierExtra,
            BigDecimal carrierPaidKzt,
            BigDecimal customerPaidKzt,
            boolean exchangeLocked,
            boolean customerVat,
            boolean carrierVat,
            String exchangeFrom,
            String exchangeTo,
            Boolean domestic,
            int tripCount) {}

    List<PeriodTrip> selectPeriodTrips(long companyId, java.time.LocalDateTime from, java.time.LocalDateTime until) {
        return db.sql("""
                SELECT a.id, a.full_name, o.currency AS order_currency, t.currency AS trip_currency, o.income, t.cost,
                    o.vat_included AS customer_vat, t.vat_included AS carrier_vat, t.domestic, t.vat_percent, t.income_tax_percent,
                    t.exchange_rate, t.exchange_locked, t.exchange_from, t.exchange_to,
                    (SELECT COUNT(*) FROM trips all_trips WHERE all_trips.company_id = o.company_id AND all_trips.order_id = o.id) AS trip_count,
                    COALESCE((SELECT SUM(x.customer_amount) FROM trip_adjustments x WHERE x.trip_id = t.id), 0) AS customer_extra,
                    COALESCE((SELECT SUM(x.carrier_amount) FROM trip_adjustments x WHERE x.trip_id = t.id), 0) AS carrier_extra,
                    COALESCE((SELECT SUM(p.amount_kzt) FROM trip_payments p WHERE p.trip_id = t.id AND p.direction = 'CARRIER'), 0) AS carrier_paid_kzt,
                    COALESCE((SELECT SUM(p.amount_kzt) FROM trip_payments p WHERE p.trip_id = t.id AND p.direction = 'CUSTOMER'), 0) AS customer_paid_kzt
                FROM trips t JOIN transport_orders o ON o.company_id = t.company_id AND o.id = t.order_id
                JOIN accounts a ON a.id = o.created_by
                WHERE o.company_id = ? AND o.status = 'CLOSED' AND o.created_at >= ? AND o.created_at < ?
                ORDER BY a.full_name, a.id, o.currency
                """)
                .params(companyId, from, until)
                .query((row, index) -> new PeriodTrip(
                        row.getLong("id"),
                        row.getString("full_name"),
                        row.getString("order_currency"),
                        row.getString("trip_currency"),
                        row.getBigDecimal("income"),
                        row.getBigDecimal("cost"),
                        row.getBigDecimal("exchange_rate"),
                        row.getBigDecimal("vat_percent"),
                        row.getBigDecimal("income_tax_percent"),
                        row.getBigDecimal("customer_extra"),
                        row.getBigDecimal("carrier_extra"),
                        row.getBigDecimal("carrier_paid_kzt"),
                        row.getBigDecimal("customer_paid_kzt"),
                        row.getBoolean("exchange_locked"),
                        row.getBoolean("customer_vat"),
                        row.getBoolean("carrier_vat"),
                        row.getString("exchange_from"),
                        row.getString("exchange_to"),
                        row.getObject("domestic", Boolean.class),
                        row.getInt("trip_count")))
                .list();
    }

    int insertPayment(long tripId, String direction, BigDecimal amount) {
        return db.sql("INSERT INTO trip_payments (trip_id, direction, amount_kzt) VALUES (?, ?, ?)")
                .params(tripId, direction, amount)
                .update();
    }

    int insertAdjustment(long tripId, String category, BigDecimal customerAmount, BigDecimal carrierAmount, String explanation) {
        return db.sql("INSERT INTO trip_adjustments (trip_id, category, customer_amount, carrier_amount, explanation) VALUES (?, ?, ?, ?, ?)")
                .params(tripId, category, customerAmount, carrierAmount, explanation)
                .update();
    }

    List<Payment> listPayments(long tripId) {
        return db.sql("SELECT id, direction, amount_kzt FROM trip_payments WHERE trip_id = ? ORDER BY id")
                .param(tripId)
                .query(Payment.class)
                .list();
    }

    List<Adjustment> listAdjustments(long tripId) {
        return db.sql("SELECT id, category, customer_amount, carrier_amount, explanation FROM trip_adjustments WHERE trip_id = ? ORDER BY id")
                .param(tripId)
                .query(Adjustment.class)
                .list();
    }
}
