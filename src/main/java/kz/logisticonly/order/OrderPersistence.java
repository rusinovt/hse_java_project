package kz.logisticonly.order;

import java.util.Optional;
import java.util.List;
import kz.logisticonly.order.Delegations.Access;
import java.math.BigDecimal;
import java.util.Objects;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;

import static kz.logisticonly.order.Orders.*;
import org.springframework.stereotype.Repository;

@Repository
class OrderPersistence {
    private static final String ORDER_COLUMNS = "id, company_id, created_by, client, origin, destination, cargo, load_date, delivery_date, income, status, cancellation_reason, currency, vat_included, status_before_cancel, pending_cancellation, client_id, client_tax_id, documents_issued, replaces_order_id, domestic, vat_percent";
    private static final String TRIP_COLUMNS = "id, origin, destination, carrier, driver, vehicle, cost, currency, vat_included, route_details, carrier_phone, driver_phone, carrier_id, carrier_tax_id";

    private final JdbcClient db;

    OrderPersistence(JdbcClient db) {
        this.db = db;
    }

    int restorePreviousStatus(String previousStatus, long companyId, long orderId) {
        return db.sql("UPDATE transport_orders SET status = ?, status_before_cancel = NULL, cancellation_reason = NULL WHERE company_id = ? AND id = ?")
                .params(previousStatus, companyId, orderId)
                .update();
    }

    long countActiveReplacements(long companyId, long orderId) {
        return db.sql("SELECT COUNT(*) FROM transport_orders WHERE company_id = ? AND replaces_order_id = ? AND status <> 'CANCELLED'")
                .params(companyId, orderId).query(Long.class).single();
    }

    int clearCancellationRequest(long companyId, long orderId) {
        return db.sql("UPDATE transport_orders SET pending_cancellation = NULL WHERE company_id = ? AND id = ?")
                .params(companyId, orderId)
                .update();
    }

    int confirmCancellation(String previousStatus, String reason, long companyId, long orderId) {
        return db.sql("""
                    UPDATE transport_orders SET status = 'CANCELLED', status_before_cancel = ?,
                    cancellation_reason = ?, pending_cancellation = NULL WHERE company_id = ? AND id = ?
                    """)
                .params(previousStatus, reason, companyId, orderId)
                .update();
    }

    void updateStatus(String status, long companyId, long orderId) {
        db.sql("UPDATE transport_orders SET status = ? WHERE company_id = ? AND id = ?")
                .params(status, companyId, orderId).update();
    }

    long countTripsWithoutDocuments(long companyId, long orderId) {
        return db.sql("""
                SELECT COUNT(*) FROM trips WHERE company_id = ? AND order_id = ? AND (documents_received IS NULL OR documents_sent IS NULL)
                """)
                .params(companyId, orderId).query(Long.class).single();
    }

    long countTrips(long companyId, long orderId) {
        return db.sql("SELECT COUNT(*) FROM trips WHERE company_id = ? AND order_id = ?")
                .params(companyId, orderId).query(Long.class).single();
    }

    void requestCancellation(String reason, long companyId, long orderId) {
        db.sql("UPDATE transport_orders SET pending_cancellation = ? WHERE company_id = ? AND id = ?")
                .params(reason, companyId, orderId).update();
    }

    int deleteDelegation(long companyId, long orderId, long accountId) {
        return db.sql("DELETE FROM order_delegations WHERE company_id = ? AND order_id = ? AND account_id = ?")
                .params(companyId, orderId, accountId)
                .update();
    }

    int insertDelegation(long companyId, long orderId, long accountId, java.sql.Timestamp expiresAt) {
        return db.sql("INSERT INTO order_delegations (company_id, order_id, account_id, expires_at) VALUES (?, ?, ?, ?)")
                .params(companyId, orderId, accountId, expiresAt)
                .update();
    }

    List<Access> listDelegations(long companyId, long orderId) {
        return db.sql("""
                SELECT a.id, a.email, d.expires_at FROM order_delegations d JOIN accounts a ON a.id = d.account_id
                WHERE d.company_id = ? AND d.order_id = ? AND a.active = TRUE AND d.expires_at > CURRENT_TIMESTAMP ORDER BY d.expires_at
                """)
                .params(companyId, orderId)
                .query((r, n) -> new Access(r.getLong(1), r.getString(2), r.getTimestamp(3).toInstant()))
                .list();
    }

    int insertHistory(long companyId, long orderId, long actorId, String type, String detail) {
        return db.sql("INSERT INTO order_history (company_id, order_id, actor_id, event_type, detail) VALUES (?, ?, ?, ?, ?)")
                .params(companyId, orderId, actorId, type, detail)
                .update();
    }

    int updateCounterparty(String table, String column, Long referenceId, String taxId, long companyId, long id) {
        return db.sql("UPDATE " + table + " SET " + column + "_id = :ref, " + column + "_tax_id = :tax WHERE company_id = :company AND id = :id")
                .param("ref", referenceId, java.sql.Types.BIGINT)
                .param("tax", taxId)
                .param("company", companyId)
                .param("id", id)
                .update();
    }

    Optional<Trip> findTrip(long companyId, long orderId, long tripId) {
        return db.sql("SELECT " + TRIP_COLUMNS + " FROM trips WHERE company_id = ? AND order_id = ? AND id = ?")
                .params(companyId, orderId, tripId)
                .query(Trip.class)
                .optional();
    }

    Optional<Long> findActiveDelegation(long companyId, long orderId, long accountId) {
        return db.sql("""
                SELECT account_id FROM order_delegations WHERE company_id = ? AND order_id = ? AND account_id = ? AND expires_at > CURRENT_TIMESTAMP
                """)
                .params(companyId, orderId, accountId)
                .query(Long.class)
                .optional();
    }

    Optional<byte[]> findSignedPdf(long companyId, long orderId) {
        return db.sql("SELECT pdf FROM signed_order_documents WHERE company_id = ? AND order_id = ?")
                .params(companyId, orderId)
                .query((row, index) -> row.getBytes(1))
                .optional();
    }

    boolean hasLockedRate(long companyId, long orderId, Long tripId) {
        var query = selectCountLockedRates(tripId)
           .param("company", companyId)
           .param("order", orderId);
        if (tripId != null) {
            query.param("trip", tripId);
        }
        return query.query(Long.class).single() != 0;
    }

    private JdbcClient.StatementSpec selectCountLockedRates(Long tripId) {
        return db.sql("SELECT COUNT(*) FROM trips WHERE company_id = :company AND order_id = :order AND exchange_locked = TRUE"
                + (tripId == null ? "" : " AND id = :trip"));
    }

    BigDecimal documentAdjustment(long companyId, long orderId, Long tripId) {
        var query = selectSumAdjustments(tripId)
                    .param("company", companyId)
                    .param("order", orderId);
        if (tripId != null) {
            query.param("trip", tripId);
        }
        return query.query(BigDecimal.class).single();
    }

    private JdbcClient.StatementSpec selectSumAdjustments(Long tripId) {
        return db.sql("SELECT COALESCE(SUM(a." + (tripId == null ? "customer_amount" : "carrier_amount")
                + "), 0) FROM trip_adjustments a JOIN trips t ON t.id = a.trip_id WHERE t.company_id = :company AND t.order_id = :order"
                + (tripId == null ? "" : " AND t.id = :trip"));
    }

    int markDocumentsIssued(long companyId, long orderId) {
        return db.sql("UPDATE transport_orders SET documents_issued = TRUE WHERE company_id = ? AND id = ?")
                .params(companyId, orderId)
                .update();
    }

    Optional<Order> findOrder(boolean lock, long companyId, long orderId) {
        return db.sql("SELECT " + ORDER_COLUMNS + " FROM transport_orders WHERE company_id = ? AND id = ?" + (lock ? " FOR UPDATE" : ""))
                .params(companyId, orderId)
                .query(Order.class)
                .optional();
    }

    int deleteTrip(long companyId, long orderId, long tripId) {
        return db.sql("DELETE FROM trips WHERE company_id = ? AND order_id = ? AND id = ?")
                .params(companyId, orderId, tripId)
                .update();
    }

    int copyTrips(long replacementId, long companyId, long orderId) {
        return db.sql("""
                INSERT INTO trips (company_id, order_id, origin, destination, carrier, driver, vehicle, cost, currency, vat_included,
                    route_details, carrier_phone, driver_phone, carrier_id, carrier_tax_id, domestic, vat_percent, income_tax_percent, payer_id, carrier_account, carrier_swift)
                SELECT company_id, ?, origin, destination, carrier, driver, vehicle, cost, currency, vat_included, route_details, carrier_phone,
                    driver_phone, carrier_id, carrier_tax_id, domestic, vat_percent, income_tax_percent, payer_id, carrier_account, carrier_swift
                FROM trips WHERE company_id = ? AND order_id = ?
                """)
                .params(replacementId, companyId, orderId)
                .update();
    }

    long copyOrder(long actorId, long companyId, long orderId) {
        var key = new GeneratedKeyHolder();
        db.sql("""
                INSERT INTO transport_orders (company_id, created_by, client, origin, destination, cargo, load_date, delivery_date,
                    income, status, currency, vat_included, client_id, client_tax_id, replaces_order_id, domestic, vat_percent)
                SELECT company_id, ?, client, origin, destination, cargo, load_date, delivery_date, income, 'NEW', currency,
                    vat_included, client_id, client_tax_id, id, domestic, vat_percent FROM transport_orders WHERE company_id = ? AND id = ?
                """)
                .params(actorId, companyId, orderId)
                .update(key, "id");
        return key.getKey().longValue();
    }

    int updateVat(BigDecimal vat, long companyId, long orderId) {
        return db.sql("UPDATE transport_orders SET vat_percent = ? WHERE company_id = ? AND id = ?")
                .params(vat, companyId, orderId)
                .update();
    }

    int updateTransportType(boolean domestic, long companyId, long orderId) {
        return db.sql("UPDATE transport_orders SET domestic = ? WHERE company_id = ? AND id = ?")
                .params(domestic, companyId, orderId)
                .update();
    }

    void updateOrder(long companyId, long orderId, String clientName, OrderRequests.OrderInput input, BigDecimal income, Order order) {
        db.sql("""
                    UPDATE transport_orders SET client = ?, origin = ?, destination = ?, cargo = ?, load_date = ?, delivery_date = ?, income = ?, currency = ?, vat_included = ?
                    WHERE company_id = ? AND id = ?
                    """)
                .params(clientName, input.origin().strip(), input.destination().strip(), input.cargo().strip(),
                    input.loadDate(), input.deliveryDate(), income, Objects.requireNonNullElse(input.currency(), order.currency()).name(),
                    Objects.requireNonNullElse(input.vatIncluded(), order.vatIncluded()), companyId, orderId).update();
    }

    long insertOrder(long companyId, long actorId, String clientName, OrderRequests.OrderInput input, BigDecimal income) {
        var key = new GeneratedKeyHolder();
        db.sql("""
                    INSERT INTO transport_orders (company_id, created_by, client, origin, destination, cargo, load_date, delivery_date, income, currency, vat_included, status)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'NEW')
                    """)
                .params(companyId, actorId, clientName, input.origin().strip(), input.destination().strip(),
                    input.cargo().strip(), input.loadDate(), input.deliveryDate(), income,
                    Objects.requireNonNullElse(input.currency(), Currency.KZT).name(), Boolean.TRUE.equals(input.vatIncluded())).update(key, "id");
        return key.getKey().longValue();
    }

    int updatePaymentPlan(Long payerId, String account, String swift, BigDecimal amount, BigDecimal customerAmount, long companyId, long orderId, long tripId) {
        return db.sql("""
                UPDATE trips SET payer_id = :payer, carrier_account = :account, carrier_swift = :swift, payment_plan_kzt = :amount, customer_plan_kzt = :customer
                WHERE company_id = :company AND order_id = :order AND id = :id
                """)
                .param("payer", payerId, java.sql.Types.BIGINT)
                .param("account", account)
                .param("swift", swift)
                .param("amount", amount, java.sql.Types.DECIMAL)
                .param("customer", customerAmount, java.sql.Types.DECIMAL)
                .param("company", companyId)
                .param("order", orderId)
                .param("id", tripId)
                .update();
    }

    Optional<Long> findPayer(long companyId, long payerId) {
        return db.sql("SELECT id FROM legal_entities WHERE company_id = ? AND id = ?")
                .params(companyId, payerId)
                .query(Long.class)
                .optional();
    }

    void updateTrip(long companyId, long orderId, long tripId, String carrierName, String vehicle, OrderRequests.TripInput input, BigDecimal cost, Currency currency, Trip trip) {
        db.sql("""
                    UPDATE trips SET origin = ?, destination = ?, carrier = ?, driver = ?, vehicle = ?, cost = ?, currency = ?, vat_included = ?, route_details = ?, carrier_phone = ?, driver_phone = ?
                    WHERE company_id = ? AND order_id = ? AND id = ?
                    """)
                .params(input.origin().strip(), input.destination().strip(), carrierName, input.driver().strip(),
                    vehicle, cost, currency.name(), Objects.requireNonNullElse(input.vatIncluded(), trip.vatIncluded()),
                    optional(input.routeDetails()), optional(input.carrierPhone()), optional(input.driverPhone()), companyId, orderId, tripId).update();
    }

    long insertTrip(long companyId, long orderId, String carrierName, String vehicle, OrderRequests.TripInput input, BigDecimal cost, Currency currency) {
        var key = new GeneratedKeyHolder();
        db.sql("""
                    INSERT INTO trips (company_id, order_id, origin, destination, carrier, driver, vehicle, cost, currency, vat_included, route_details, carrier_phone, driver_phone)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """)
                .params(companyId, orderId, input.origin().strip(), input.destination().strip(), carrierName,
                    input.driver().strip(), vehicle, cost, currency.name(), Boolean.TRUE.equals(input.vatIncluded()),
                    optional(input.routeDetails()), optional(input.carrierPhone()), optional(input.driverPhone())).update(key, "id");
        return key.getKey().longValue();
    }

    int updateTripFinance(BigDecimal rate, String fromCurrency, String toCurrency, String source, java.time.LocalDateTime recordedAt, BigDecimal vat, BigDecimal tax, boolean locked, Boolean domestic, String note, long companyId, long orderId, long tripId) {
        return db.sql("""
                UPDATE trips SET exchange_rate = :rate, exchange_from = :source, exchange_to = :target, exchange_source = :bank,
                    exchange_recorded_at = :time, vat_percent = :vat, income_tax_percent = :tax, finance_note = :note,
                    exchange_locked = :locked, domestic = :domestic
                WHERE company_id = :company AND order_id = :order AND id = :id
                """)
                .param("rate", rate, java.sql.Types.DECIMAL)
                .param("source", fromCurrency)
                .param("target", toCurrency)
                .param("bank", source)
                .param("time", recordedAt, java.sql.Types.TIMESTAMP)
                .param("vat", vat, java.sql.Types.DECIMAL)
                .param("tax", tax, java.sql.Types.DECIMAL)
                .param("locked", locked)
                .param("domestic", domestic, java.sql.Types.BOOLEAN)
                .param("note", note)
                .param("company", companyId)
                .param("order", orderId)
                .param("id", tripId)
                .update();
    }

    TripFinance readTripFinance(long companyId, long tripId) {
        return db.sql("""
                SELECT id AS trip_id, exchange_rate, exchange_from, exchange_to, exchange_source, exchange_recorded_at,
                    vat_percent, income_tax_percent, finance_note, exchange_locked, domestic FROM trips WHERE company_id = ? AND id = ?
                """)
                .params(companyId, tripId)
                .query(TripFinance.class)
                .single();
    }

    int updateTracking(java.time.LocalDate received, java.time.LocalDate sent, java.time.LocalDate carrierDate, java.time.LocalDate customerDate, Integer carrierDays, Integer customerDays, boolean carrierPaid, boolean customerPaid, long companyId, long orderId, long tripId) {
        return db.sql("""
                UPDATE trips SET documents_received = :received, documents_sent = :sent, carrier_due_date = :carrierDate,
                    customer_due_date = :customerDate, carrier_bank_days = :carrierDays, customer_bank_days = :customerDays,
                    carrier_paid = :carrierPaid, customer_paid = :customerPaid
                WHERE company_id = :company AND order_id = :order AND id = :id
                """)
                .param("received", received, java.sql.Types.DATE)
                .param("sent", sent, java.sql.Types.DATE)
                .param("carrierDate", carrierDate, java.sql.Types.DATE)
                .param("customerDate", customerDate, java.sql.Types.DATE)
                .param("carrierDays", carrierDays, java.sql.Types.INTEGER)
                .param("customerDays", customerDays, java.sql.Types.INTEGER)
                .param("carrierPaid", carrierPaid)
                .param("customerPaid", customerPaid)
                .param("company", companyId)
                .param("order", orderId)
                .param("id", tripId)
                .update();
    }
}
