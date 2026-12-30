package kz.logisticonly.order;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import kz.logisticonly.account.Accounts;
import kz.logisticonly.company.Companies;
import org.springframework.jdbc.core.simple.JdbcClient;

import static kz.logisticonly.order.Orders.*;
import static kz.logisticonly.order.MarginCalculator.finance;
@org.springframework.stereotype.Repository
class OrderRepository {
    static final String ORDER_ACCESS = """
            (:seeAll = TRUE OR o.created_by = :actor OR EXISTS (SELECT 1 FROM order_delegations d
                WHERE d.company_id = o.company_id AND d.order_id = o.id AND d.account_id = :actor AND d.expires_at > CURRENT_TIMESTAMP))
            """;

    private final JdbcClient db;

    OrderRepository(JdbcClient db) {
        this.db = db;
    }

    private static final String TOTALS = """
            COALESCE((SELECT SUM(ROUND(ROUND(t.cost / CASE WHEN o.domestic = TRUE AND t.vat_included = TRUE
                  THEN 1 + COALESCE(o.vat_percent, 0) / 100.0000 ELSE 1 END, 2)
                  * CASE WHEN t.currency = o.currency THEN 1 ELSE t.exchange_rate END, 2))
              FROM trips t WHERE t.company_id = o.company_id AND t.order_id = o.id), 0) AS expenses,
            EXISTS (SELECT 1 FROM trips t WHERE t.company_id = o.company_id AND t.order_id = o.id AND t.currency <> o.currency
              AND (t.exchange_rate IS NULL OR t.exchange_from IS NULL OR t.exchange_to IS NULL
                   OR t.exchange_from <> t.currency OR t.exchange_to <> o.currency)) AS missing_rate
            """;

    List<OrderView> list(Accounts.Account actor,
            long companyId,
            Companies.Workspace access,
            boolean finance) {
        return db.sql("SELECT o.*, " + TOTALS + "," + """
                (SELECT GROUP_CONCAT(DISTINCT t.carrier ORDER BY t.carrier SEPARATOR ', ') FROM trips t WHERE t.company_id = o.company_id AND t.order_id = o.id) AS carriers
                FROM transport_orders o
                WHERE o.company_id = :company AND
                """ + ORDER_ACCESS + " ORDER BY o.id DESC")
                        .param("company", companyId)
                        .param("actor", actor.id())
                        .param("seeAll", seesAll(access))
                        .query((rs, row) -> {
            var order = new Order(rs.getLong("id"), companyId, rs.getLong("created_by"), rs.getString("client"), rs.getString("origin"),
                    rs.getString("destination"), rs.getString("cargo"), rs.getObject("load_date", LocalDate.class),
                    rs.getObject("delivery_date", LocalDate.class), rs.getBigDecimal("income"),
                    Status.valueOf(rs.getString("status")), rs.getString("cancellation_reason"), Currency.valueOf(rs.getString("currency")),
                    rs.getBoolean("vat_included"), null, rs.getString("pending_cancellation"), rs.getObject("client_id", Long.class), rs.getString("client_tax_id"),
                    rs.getBoolean("documents_issued"), rs.getObject("replaces_order_id", Long.class),
                    rs.getObject("domestic", Boolean.class), rs.getBigDecimal("vat_percent"));
            return view(order, finance ? finance(order, rs.getBoolean("missing_rate") ? null : rs.getBigDecimal("expenses")) : null, rs.getString("carriers"));
        }).list();
    }

    Detail detail(Companies.Workspace access, Order order) {
        boolean showFinance = access.permissions().contains(Companies.Permission.FINANCE);
        var trips = db.sql("SELECT " + TRIP_COLUMNS + " FROM trips WHERE company_id = ? AND order_id = ? ORDER BY id")
                .params(order.companyId(), order.id()).query(Trip.class).list();
        Finance finance = showFinance ? db.sql("SELECT " + TOTALS + " FROM transport_orders o WHERE o.company_id = ? AND o.id = ?")
                .params(order.companyId(), order.id()).query((row, index) -> finance(order,
                        row.getBoolean("missing_rate") ? null : row.getBigDecimal("expenses"))).single() : null;
        if (!showFinance) {
            trips = trips.stream().map(trip -> new Trip(trip.id(), trip.origin(), trip.destination(), trip.carrier(),
                    trip.driver(), trip.vehicle(), null, null, null, trip.routeDetails(), trip.carrierPhone(), trip.driverPhone(),
                    trip.carrierId(), trip.carrierTaxId())).toList();
        }
        var history = db.sql("""
                SELECT a.full_name AS actor, h.event_type, h.detail, h.created_at
                FROM order_history h JOIN accounts a ON h.actor_id = a.id
                WHERE h.company_id = ? AND h.order_id = ? AND (? = TRUE OR h.event_type <> 'FINANCE')
                ORDER BY h.id DESC
                """).params(order.companyId(), order.id(), showFinance).query((rs, row) ->
                new Event(rs.getString(1), rs.getString(2), rs.getString(3), rs.getTimestamp(4).toInstant())).list()
                .stream().filter(event -> !event.eventType().equals("STATUS") || !event.detail().matches("([A-Z_]+) → \\1")).toList();
        var statuses = new ArrayList<Status>();
        if (access.permissions().contains(Companies.Permission.ORDERS_EDIT) && order.status() != Status.CANCELLED && order.pendingCancellation() == null) {
            for (Status status : Status.values()) if (status != order.status()) statuses.add(status);
        }
        var tracking = showFinance ? db.sql("""
                SELECT id AS trip_id, documents_received, documents_sent, carrier_due_date, customer_due_date,
                    carrier_bank_days, customer_bank_days, carrier_paid, customer_paid, payer_id, carrier_account, carrier_swift, payment_plan_kzt, customer_plan_kzt
                FROM trips WHERE company_id = ? AND order_id = ? ORDER BY id
                """).params(order.companyId(), order.id()).query(Tracking.class).list() : List.<Tracking>of();
        String carriers = String.join(", ", trips.stream().map(Trip::carrier).distinct().sorted().toList());
        var terms = showFinance ? db.sql("""
                SELECT t.id AS trip_id, exchange_from, exchange_to, exchange_rate, exchange_source, exchange_recorded_at,
                    COALESCE(o.vat_percent, t.vat_percent) AS vat_percent, income_tax_percent, finance_note, exchange_locked,
                    COALESCE(o.domestic, t.domestic) AS domestic
                FROM trips t JOIN transport_orders o ON o.id = t.order_id
                WHERE t.company_id = ? AND t.order_id = ? ORDER BY t.id
                """)
              .params(order.companyId(), order.id())
              .query(TripFinance.class)
              .list() : List.<TripFinance>of();
        boolean signedPdf = db.sql("SELECT COUNT(*) FROM signed_order_documents WHERE company_id = ? AND order_id = ?")
                .params(order.companyId(), order.id()).query(Long.class).single() != 0;
        return new Detail(view(order, finance, carriers), trips, history, statuses, tracking, terms, signedPdf);
    }

    private static OrderView view(Order order, Finance finance, String carriers) {
        return new OrderView(order.id(), order.client(), order.origin(), order.destination(), order.cargo(), order.loadDate(),
                order.deliveryDate(), order.status(), order.cancellationReason(), order.pendingCancellation(), finance, order.clientId(), order.clientTaxId(), carriers,
                order.documentsIssued(), order.replacesOrderId(), order.domestic(), finance == null ? null : order.vatPercent());
    }

}
