package kz.logisticonly;

import com.fasterxml.jackson.annotation.JsonFormat;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class Orders {
    enum Status { NEW, CONFIRMED, READY, IN_TRANSIT, DELIVERED, CLOSED, CANCELLED }
    enum Currency { KZT, RUB, EUR, USD }

    record Order(long id, long companyId, long createdBy, String client, String origin, String destination, String cargo,
                 LocalDate loadDate, LocalDate deliveryDate, BigDecimal income, Status status, String cancellationReason,
                 Currency currency, boolean vatIncluded, Status statusBeforeCancel, String pendingCancellation, Long clientId, String clientTaxId,
                 boolean documentsIssued, Long replacesOrderId, Boolean domestic, BigDecimal vatPercent) {}
    record OrderView(long id, String client, String origin, String destination, String cargo, LocalDate loadDate,
                     LocalDate deliveryDate, Status status, String cancellationReason, String pendingCancellation, Finance finance,
                     Long clientId, String clientTaxId, String carriers, boolean documentsIssued, Long replacesOrderId,
                     Boolean domestic, BigDecimal vatPercent) {}
    record Finance(BigDecimal income, BigDecimal expenses, BigDecimal margin, BigDecimal marginPercent, Currency currency, boolean vatIncluded, BigDecimal incomeWithoutVat) {}
    record Trip(long id, String origin, String destination, String carrier, String driver, String vehicle, BigDecimal cost,
                Currency currency, Boolean vatIncluded, String routeDetails, String carrierPhone, String driverPhone, Long carrierId, String carrierTaxId) {}
    record Event(String actor, String eventType, String detail, Instant createdAt) {}
    record Tracking(long tripId, LocalDate documentsReceived, LocalDate documentsSent, LocalDate carrierDueDate,
                    LocalDate customerDueDate, Integer carrierBankDays, Integer customerBankDays, boolean carrierPaid, boolean customerPaid,
                    Long payerId, String carrierAccount, String carrierSwift, BigDecimal paymentPlanKzt, BigDecimal customerPlanKzt) {}
    record TripFinance(long tripId, Currency exchangeFrom, Currency exchangeTo, @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal exchangeRate,
                       String exchangeSource, LocalDateTime exchangeRecordedAt, BigDecimal vatPercent,
                       BigDecimal incomeTaxPercent, String financeNote, boolean exchangeLocked, Boolean domestic) {}
    record Detail(OrderView order, List<Trip> trips, List<Event> history, List<Status> nextStatuses, List<Tracking> tracking,
                  List<TripFinance> tripFinance, boolean signedPdf) {}

    private static final String ORDER_COLUMNS = "id, company_id, created_by, client, origin, destination, cargo, load_date, delivery_date, income, status, cancellation_reason, currency, vat_included, status_before_cancel, pending_cancellation, client_id, client_tax_id, documents_issued, replaces_order_id, domestic, vat_percent";
    private static final String TRIP_COLUMNS = "id, origin, destination, carrier, driver, vehicle, cost, currency, vat_included, route_details, carrier_phone, driver_phone, carrier_id, carrier_tax_id";
    static final String ORDER_ACCESS = """
            (:seeAll = TRUE OR o.created_by = :actor OR EXISTS (SELECT 1 FROM order_delegations d
                WHERE d.company_id = o.company_id AND d.order_id = o.id AND d.account_id = :actor AND d.expires_at > CURRENT_TIMESTAMP))
            """;
    private static final String TOTALS = """
            COALESCE((SELECT SUM(ROUND(ROUND(t.cost / CASE WHEN o.domestic = TRUE AND t.vat_included = TRUE
                  THEN 1 + COALESCE(o.vat_percent, 0) / 100.0000 ELSE 1 END, 2)
                  * CASE WHEN t.currency = o.currency THEN 1 ELSE t.exchange_rate END, 2))
              FROM trips t WHERE t.company_id = o.company_id AND t.order_id = o.id), 0) AS expenses,
            EXISTS (SELECT 1 FROM trips t WHERE t.company_id = o.company_id AND t.order_id = o.id AND t.currency <> o.currency
              AND (t.exchange_rate IS NULL OR t.exchange_from IS NULL OR t.exchange_to IS NULL
                   OR t.exchange_from <> t.currency OR t.exchange_to <> o.currency)) AS missing_rate
            """;
    private final JdbcClient db;
    private final Companies companies;
    private final Directory directory;

    Orders(JdbcClient db, Companies companies, Directory directory) {
        this.db = db;
        this.companies = companies;
        this.directory = directory;
    }

    List<OrderView> list(Accounts.Account actor, long companyId) {
        var access = access(actor, companyId, Companies.Permission.ORDERS_READ);
        boolean finance = access.permissions().contains(Companies.Permission.FINANCE);
        return db.sql("SELECT o.*, " + TOTALS + "," + """
                (SELECT GROUP_CONCAT(DISTINCT t.carrier ORDER BY t.carrier SEPARATOR ', ') FROM trips t WHERE t.company_id = o.company_id AND t.order_id = o.id) AS carriers
                FROM transport_orders o
                WHERE o.company_id = :company AND
                """ + ORDER_ACCESS + " ORDER BY o.id DESC").param("company", companyId).param("actor", actor.id()).param("seeAll", seesAll(access)).query((rs, row) -> {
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

    @Transactional(readOnly = true)
    Detail detail(Accounts.Account actor, long companyId, long orderId) {
        var access = access(actor, companyId, Companies.Permission.ORDERS_READ);
        return detail(access, accessibleOrder(actor, access, companyId, orderId, false));
    }

    private Detail detail(Companies.Workspace access, Order order) {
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
                """).params(order.companyId(), order.id()).query(TripFinance.class).list() : List.<TripFinance>of();
        boolean signedPdf = db.sql("SELECT COUNT(*) FROM signed_order_documents WHERE company_id = ? AND order_id = ?")
                .params(order.companyId(), order.id()).query(Long.class).single() != 0;
        return new Detail(view(order, finance, carriers), trips, history, statuses, tracking, terms, signedPdf);
    }

    private static OrderView view(Order order, Finance finance, String carriers) {
        return new OrderView(order.id(), order.client(), order.origin(), order.destination(), order.cargo(), order.loadDate(),
                order.deliveryDate(), order.status(), order.cancellationReason(), order.pendingCancellation(), finance, order.clientId(), order.clientTaxId(), carriers,
                order.documentsIssued(), order.replacesOrderId(), order.domestic(), finance == null ? null : order.vatPercent());
    }

    private static Finance finance(Order order, BigDecimal expenses) {
        BigDecimal income = order.income();
        if (Boolean.TRUE.equals(order.domestic()) && order.vatIncluded() && order.vatPercent() != null) {
            income = income.divide(BigDecimal.ONE.add(order.vatPercent().movePointLeft(2)), 2, RoundingMode.HALF_UP);
        }
        if (expenses == null) return new Finance(order.income(), null, null, null, order.currency(), order.vatIncluded(), income);
        BigDecimal margin = income.subtract(expenses);
        BigDecimal percent = income.signum() == 0 ? null : margin.movePointRight(2).divide(income, 2, RoundingMode.HALF_UP);
        return new Finance(order.income(), expenses, margin, percent, order.currency(), order.vatIncluded(), income);
    }

    @Transactional
    Detail save(Accounts.Account actor, long companyId, Long orderId, OrderApi.OrderInput input) {
        var access = access(actor, companyId, Companies.Permission.ORDERS_EDIT);
        if (input.deliveryDate().isBefore(input.loadDate())) throw ApiException.invalid("Дата выгрузки раньше даты погрузки");
        validateDates(input.loadDate(), input.deliveryDate());
        requireFinanceIfPresent(access, input.income(), input.currency(), input.vatIncluded());
        if (input.vatPercent() != null && !access.permissions().contains(Companies.Permission.FINANCE)) throw ApiException.denied();
        if (Boolean.TRUE.equals(input.domestic()) && input.vatPercent() == null && access.permissions().contains(Companies.Permission.FINANCE)) {
            throw ApiException.invalid("Укажите ставку НДС для внутренней перевозки");
        }
        var client = input.clientId() == null ? null : directory.find(companyId, input.clientId(), DirectoryApi.Kind.CLIENT);
        String clientName = client == null ? input.client().strip() : client.legalName();
        if (orderId == null) {
            var key = new GeneratedKeyHolder();
            BigDecimal income = input.income() == null ? BigDecimal.ZERO : input.income();
            db.sql("""
                    INSERT INTO transport_orders (company_id, created_by, client, origin, destination, cargo, load_date, delivery_date, income, currency, vat_included, status)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'NEW')
                    """).params(companyId, actor.id(), clientName, input.origin().strip(), input.destination().strip(),
                    input.cargo().strip(), input.loadDate(), input.deliveryDate(), income,
                    Objects.requireNonNullElse(input.currency(), Currency.KZT).name(), Boolean.TRUE.equals(input.vatIncluded())).update(key, "id");
            orderId = key.getKey().longValue();
            addEvent(actor, companyId, orderId, "ORDER_CREATED", "Заказ создан");
            if (income.signum() != 0) addEvent(actor, companyId, orderId, "FINANCE", "Ставка клиента: " + amount(income, Objects.requireNonNullElse(input.currency(), Currency.KZT)));
        } else {
            Order order = accessibleOrder(actor, access, companyId, orderId, true);
            requireOpen(order);
            if (order.documentsIssued() && ((input.domestic() != null && !Objects.equals(order.domestic(), input.domestic()))
                    || (input.vatPercent() != null && (order.vatPercent() == null || order.vatPercent().compareTo(input.vatPercent()) != 0)))) {
                throw ApiException.conflict("Для изменения налогообложения выпущенного заказа создайте замену");
            }
            BigDecimal income = input.income() == null ? order.income() : input.income();
            boolean currencyChange = input.currency() != null && input.currency() != order.currency();
            if (currencyChange && hasLockedRate(companyId, orderId, null)) throw ApiException.conflict("Валюта заказа связана с зафиксированным курсом");
            if (order.documentsIssued() && (currencyChange || income.compareTo(order.income()) != 0
                    || (input.vatIncluded() != null && input.vatIncluded() != order.vatIncluded()))) throw ApiException.conflict("Для изменения ставки выпущенного заказа создайте замену");
            db.sql("""
                    UPDATE transport_orders SET client = ?, origin = ?, destination = ?, cargo = ?, load_date = ?, delivery_date = ?, income = ?, currency = ?, vat_included = ?
                    WHERE company_id = ? AND id = ?
                    """).params(clientName, input.origin().strip(), input.destination().strip(), input.cargo().strip(),
                    input.loadDate(), input.deliveryDate(), income, Objects.requireNonNullElse(input.currency(), order.currency()).name(),
                    Objects.requireNonNullElse(input.vatIncluded(), order.vatIncluded()), companyId, orderId).update();
            addEvent(actor, companyId, orderId, "ORDER_EDITED", "Данные заказа обновлены");
            if (order.income().compareTo(income) != 0 || (input.currency() != null && order.currency() != input.currency())) {
                addEvent(actor, companyId, orderId, "FINANCE", "Ставка клиента: " + amount(order.income(), order.currency()) + " → " + amount(income, Objects.requireNonNullElse(input.currency(), order.currency())));
            }
        }
        if (input.domestic() != null || input.vatPercent() != null) {
            if (input.domestic() != null) db.sql("UPDATE transport_orders SET domestic = ? WHERE company_id = ? AND id = ?")
                    .params(input.domestic(), companyId, orderId).update();
            if (input.vatPercent() != null || Boolean.FALSE.equals(input.domestic())) {
                db.sql("UPDATE transport_orders SET vat_percent = ? WHERE company_id = ? AND id = ?")
                        .params(Boolean.FALSE.equals(input.domestic()) ? BigDecimal.ZERO : input.vatPercent(), companyId, orderId).update();
            }
        }
        updateCounterparty("transport_orders", "client", companyId, orderId, client);
        return detail(access, findOrder(companyId, orderId, false));
    }

    @Transactional
    Detail saveTrip(Accounts.Account actor, long companyId, long orderId, Long tripId, OrderApi.TripInput input) {
        var access = access(actor, companyId, Companies.Permission.ORDERS_EDIT);
        Order order = accessibleOrder(actor, access, companyId, orderId, true);
        requireOpen(order);
        requireFinanceIfPresent(access, input.cost(), input.currency(), input.vatIncluded());
        var carrier = input.carrierId() == null ? null : directory.find(companyId, input.carrierId(), DirectoryApi.Kind.CARRIER);
        String carrierName = carrier == null ? input.carrier().strip() : carrier.legalName();
        String vehicle = input.vehicle().strip().toUpperCase(Locale.ROOT);
        if (vehicle.length() > 40) throw ApiException.invalid("Госномер слишком длинный");
        if (tripId == null) {
            if (order.documentsIssued()) throw ApiException.conflict("Для нового рейса создайте отдельный заказ");
            var key = new GeneratedKeyHolder();
            BigDecimal cost = input.cost() == null ? BigDecimal.ZERO : input.cost();
            Currency currency = Objects.requireNonNullElse(input.currency(), order.currency());
            db.sql("""
                    INSERT INTO trips (company_id, order_id, origin, destination, carrier, driver, vehicle, cost, currency, vat_included, route_details, carrier_phone, driver_phone)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """).params(companyId, orderId, input.origin().strip(), input.destination().strip(), carrierName,
                    input.driver().strip(), vehicle, cost, currency.name(), Boolean.TRUE.equals(input.vatIncluded()),
                    optional(input.routeDetails()), optional(input.carrierPhone()), optional(input.driverPhone())).update(key, "id");
            tripId = key.getKey().longValue();
            addEvent(actor, companyId, orderId, "TRIP_ADDED", "Добавлен рейс");
            if (cost.signum() != 0) addEvent(actor, companyId, orderId, "FINANCE", "Стоимость нового рейса: " + amount(cost, currency));
        } else {
            Trip trip = findTrip(companyId, orderId, tripId);
            BigDecimal cost = input.cost() == null ? trip.cost() : input.cost();
            Currency currency = Objects.requireNonNullElse(input.currency(), trip.currency());
            if (trip.currency() != currency && hasLockedRate(companyId, orderId, tripId)) throw ApiException.conflict("Валюта рейса связана с зафиксированным курсом");
            if (order.documentsIssued() && (cost.compareTo(trip.cost()) != 0 || trip.currency() != currency
                    || (input.vatIncluded() != null && !input.vatIncluded().equals(trip.vatIncluded())))) throw ApiException.conflict("Для изменения ставки выпущенного заказа создайте замену");
            db.sql("""
                    UPDATE trips SET origin = ?, destination = ?, carrier = ?, driver = ?, vehicle = ?, cost = ?, currency = ?, vat_included = ?, route_details = ?, carrier_phone = ?, driver_phone = ?
                    WHERE company_id = ? AND order_id = ? AND id = ?
                    """).params(input.origin().strip(), input.destination().strip(), carrierName, input.driver().strip(),
                    vehicle, cost, currency.name(), Objects.requireNonNullElse(input.vatIncluded(), trip.vatIncluded()),
                    optional(input.routeDetails()), optional(input.carrierPhone()), optional(input.driverPhone()), companyId, orderId, tripId).update();
            addEvent(actor, companyId, orderId, "TRIP_EDITED", "Данные рейса обновлены");
            if (trip.cost().compareTo(cost) != 0 || trip.currency() != currency) {
                addEvent(actor, companyId, orderId, "FINANCE", "Стоимость рейса: " + amount(trip.cost(), trip.currency()) + " → " + amount(cost, currency));
            }
        }
        updateCounterparty("trips", "carrier", companyId, tripId, carrier);
        return detail(access, order);
    }

    @Transactional
    Detail saveTripFinance(Accounts.Account actor, long companyId, long orderId, long tripId, OrderApi.FinanceInput input) {
        var access = access(actor, companyId, Companies.Permission.ORDERS_EDIT);
        if (!access.permissions().contains(Companies.Permission.FINANCE)) throw ApiException.denied();
        var order = accessibleOrder(actor, access, companyId, orderId, true);
        var trip = findTrip(companyId, orderId, tripId);
        if (order.status() == Status.CANCELLED) throw ApiException.conflict("Заказ отменён");
        if (input.fromCurrency() != trip.currency() || input.toCurrency() != order.currency()) {
            throw ApiException.conflict("Валюты изменились. Откройте настройки рейса заново");
        }
        if (trip.currency() == order.currency() && input.exchangeRate() != null) throw ApiException.invalid("Для одинаковых валют курс не нужен");
        if (input.exchangeRecordedAt() != null) validateDates(input.exchangeRecordedAt().toLocalDate(), input.exchangeRecordedAt().toLocalDate());
        var old = db.sql("""
                SELECT id AS trip_id, exchange_rate, exchange_from, exchange_to, exchange_source, exchange_recorded_at,
                    vat_percent, income_tax_percent, finance_note, exchange_locked, domestic FROM trips WHERE company_id = ? AND id = ?
                """).params(companyId, tripId).query(TripFinance.class).single();
        if (old.exchangeLocked() && (input.exchangeRate() == null || old.exchangeRate().compareTo(input.exchangeRate()) != 0
                || !Objects.equals(old.exchangeRecordedAt(), input.exchangeRecordedAt())
                || !Objects.equals(old.exchangeSource(), optional(input.exchangeSource())))) throw ApiException.conflict("Курс уже зафиксирован");
        if (input.exchangeRate() != null && !old.exchangeLocked() && input.exchangeRecordedAt() == null) {
            throw ApiException.invalid("Укажите дату курса");
        }
        db.sql("""
                UPDATE trips SET exchange_rate = :rate, exchange_from = :source, exchange_to = :target, exchange_source = :bank,
                    exchange_recorded_at = :time, vat_percent = :vat, income_tax_percent = :tax, finance_note = :note,
                    exchange_locked = :locked, domestic = :domestic
                WHERE company_id = :company AND order_id = :order AND id = :id
                """).param("rate", input.exchangeRate(), java.sql.Types.DECIMAL).param("source", trip.currency().name())
                .param("target", order.currency().name()).param("bank", input.exchangeRate() == null ? "" : optional(input.exchangeSource()))
                .param("time", input.exchangeRate() == null ? null : input.exchangeRecordedAt(), java.sql.Types.TIMESTAMP)
                .param("vat", input.vatPercent(), java.sql.Types.DECIMAL).param("tax", input.incomeTaxPercent(), java.sql.Types.DECIMAL)
                .param("locked", input.exchangeRate() != null).param("domestic", input.domestic(), java.sql.Types.BOOLEAN)
                .param("note", optional(input.financeNote())).param("company", companyId).param("order", orderId).param("id", tripId).update();
        String oldRate = old.exchangeRate() == null ? "—" : old.exchangeRate().stripTrailingZeros().toPlainString() + " (" + old.exchangeFrom() + " → " + old.exchangeTo() + ")";
        String newRate = input.exchangeRate() == null ? "—" : input.exchangeRate().toPlainString() + " (" + trip.currency() + " → " + order.currency() + ")";
        addEvent(actor, companyId, orderId, "FINANCE", "Рейс №" + tripId + ". Курс: " + oldRate + " → " + newRate
                + "; НДС: " + shown(old.vatPercent()) + " → " + shown(input.vatPercent()) + "; КПН: " + shown(old.incomeTaxPercent()) + " → " + shown(input.incomeTaxPercent()));
        return detail(access, order);
    }

    private static String shown(Object value) { return value == null ? "—" : value + "%"; }

    @Transactional
    Detail savePaymentPlan(Accounts.Account actor, long companyId, long orderId, long tripId, OrderApi.PaymentPlanInput input) {
        var access = access(actor, companyId, Companies.Permission.ORDERS_EDIT);
        if (!access.permissions().contains(Companies.Permission.FINANCE)) throw ApiException.denied();
        Order order = accessibleOrder(actor, access, companyId, orderId, true);
        if (order.status() == Status.CANCELLED) throw ApiException.conflict("Заказ отменён");
        findTrip(companyId, orderId, tripId);
        if (input.payerId() != null && db.sql("SELECT id FROM legal_entities WHERE company_id = ? AND id = ?")
                .params(companyId, input.payerId()).query(Long.class).optional().isEmpty()) throw ApiException.missing();
        String account = optional(input.carrierAccount()).replace(" ", "").toUpperCase(Locale.ROOT);
        String swift = optional(input.carrierSwift()).toUpperCase(Locale.ROOT);
        if (!account.isEmpty() && !account.matches("[A-Z0-9]{5,34}")) throw ApiException.invalid("Проверьте расчётный счёт");
        if (!swift.isEmpty() && !swift.matches("[A-Z]{4}[A-Z]{2}[A-Z0-9]{2}([A-Z0-9]{3})?")) throw ApiException.invalid("Проверьте БИК / SWIFT");
        db.sql("""
                UPDATE trips SET payer_id = :payer, carrier_account = :account, carrier_swift = :swift, payment_plan_kzt = :amount, customer_plan_kzt = :customer
                WHERE company_id = :company AND order_id = :order AND id = :id
                """).param("payer", input.payerId(), java.sql.Types.BIGINT).param("account", account).param("swift", swift)
                .param("amount", input.paymentPlanKzt(), java.sql.Types.DECIMAL).param("customer", input.customerPlanKzt(), java.sql.Types.DECIMAL).param("company", companyId)
                .param("order", orderId).param("id", tripId).update();
        addEvent(actor, companyId, orderId, "FINANCE", "Обновлены данные платёжного реестра рейса №" + tripId);
        return detail(access, order);
    }

    @Transactional
    Detail saveTracking(Accounts.Account actor, long companyId, long orderId, long tripId, OrderApi.TrackingInput input) {
        var access = access(actor, companyId, Companies.Permission.ORDERS_EDIT);
        if (!access.permissions().contains(Companies.Permission.FINANCE)) throw ApiException.denied();
        Order order = accessibleOrder(actor, access, companyId, orderId, true);
        if (order.status() == Status.CANCELLED) throw ApiException.conflict("Заказ отменён");
        if (order.status() == Status.CLOSED && (input.documentsReceived() == null || input.documentsSent() == null)) {
            throw ApiException.conflict("Откройте заказ заново, чтобы убрать отметку о документах");
        }
        findTrip(companyId, orderId, tripId);
        for (LocalDate day : new LocalDate[]{input.documentsReceived(), input.documentsSent(), input.carrierDueDate(), input.customerDueDate()}) {
            if (day != null) validateDates(day, day);
        }
        db.sql("""
                UPDATE trips SET documents_received = :received, documents_sent = :sent, carrier_due_date = :carrierDate,
                    customer_due_date = :customerDate, carrier_bank_days = :carrierDays, customer_bank_days = :customerDays,
                    carrier_paid = :carrierPaid, customer_paid = :customerPaid
                WHERE company_id = :company AND order_id = :order AND id = :id
                """).param("received", input.documentsReceived(), java.sql.Types.DATE).param("sent", input.documentsSent(), java.sql.Types.DATE)
                .param("carrierDate", input.carrierDueDate(), java.sql.Types.DATE).param("customerDate", input.customerDueDate(), java.sql.Types.DATE)
                .param("carrierDays", input.carrierBankDays(), java.sql.Types.INTEGER).param("customerDays", input.customerBankDays(), java.sql.Types.INTEGER)
                .param("carrierPaid", input.carrierPaid()).param("customerPaid", input.customerPaid()).param("company", companyId)
                .param("order", orderId).param("id", tripId).update();
        addEvent(actor, companyId, orderId, "FINANCE", "Обновлены документы и оплаты рейса №" + tripId);
        return detail(access, order);
    }

    @Transactional
    Detail removeTrip(Accounts.Account actor, long companyId, long orderId, long tripId) {
        var access = access(actor, companyId, Companies.Permission.ORDERS_EDIT);
        Order order = accessibleOrder(actor, access, companyId, orderId, true);
        if (order.documentsIssued() || hasLockedRate(companyId, orderId, tripId)) throw ApiException.conflict("Нельзя удалить рейс с выпущенным документом или зафиксированным курсом");
        if (order.status() != Status.NEW && order.status() != Status.CONFIRMED) {
            throw ApiException.conflict("Рейс можно удалить до готовности заказа к выезду");
        }
        Trip trip = findTrip(companyId, orderId, tripId);
        requireFinanceIfPresent(access, trip.cost().signum() == 0 ? null : trip.cost());
        db.sql("DELETE FROM trips WHERE company_id = ? AND order_id = ? AND id = ?").params(companyId, orderId, tripId).update();
        addEvent(actor, companyId, orderId, "TRIP_REMOVED", "Рейс удалён");
        if (trip.cost().signum() != 0) addEvent(actor, companyId, orderId, "FINANCE", "Исключена стоимость рейса: " + amount(trip.cost(), trip.currency()));
        return detail(access, order);
    }

    @Transactional
    Detail changeStatus(Accounts.Account actor, long companyId, long orderId, OrderApi.StatusInput input) {
        var access = access(actor, companyId, Companies.Permission.ORDERS_EDIT);
        Order order = accessibleOrder(actor, access, companyId, orderId, true);
        Status to = input.status();
        if (order.status() == Status.CANCELLED || order.pendingCancellation() != null || to == order.status()) {
            throw ApiException.conflict("Этот переход статуса недоступен");
        }
        if (to == Status.CANCELLED) {
            if (input.reason() == null || input.reason().isBlank()) throw ApiException.invalid("Укажите причину отмены");
            String reason = input.reason().strip();
            db.sql("UPDATE transport_orders SET pending_cancellation = ? WHERE company_id = ? AND id = ?")
                    .params(reason, companyId, orderId).update();
            addEvent(actor, companyId, orderId, "CANCEL_REQUEST", "Запрошена отмена: " + reason);
            return detail(access, findOrder(companyId, orderId, false));
        }
        if ((to == Status.READY || to == Status.IN_TRANSIT || to == Status.CLOSED) && db.sql("SELECT COUNT(*) FROM trips WHERE company_id = ? AND order_id = ?")
                .params(companyId, orderId).query(Long.class).single() == 0) {
            throw ApiException.conflict("Добавьте хотя бы один рейс");
        }
        if (to == Status.CLOSED && db.sql("""
                SELECT COUNT(*) FROM trips WHERE company_id = ? AND order_id = ? AND (documents_received IS NULL OR documents_sent IS NULL)
                """).params(companyId, orderId).query(Long.class).single() != 0) {
            throw ApiException.conflict("Для закрытия отметьте получение документов перевозчика и выставление документов заказчику по всем рейсам");
        }
        if (to == Status.CLOSED && order.replacesOrderId() != null && findOrder(companyId, order.replacesOrderId(), false).status() != Status.CANCELLED) {
            throw ApiException.conflict("Сначала аннулируйте исходный заказ");
        }
        db.sql("UPDATE transport_orders SET status = ? WHERE company_id = ? AND id = ?").params(to.name(), companyId, orderId).update();
        addEvent(actor, companyId, orderId, "STATUS", order.status().name() + " → " + to.name());
        return detail(access, findOrder(companyId, orderId, false));
    }

    @Transactional
    Detail cancellation(Accounts.Account actor, long companyId, long orderId, boolean confirm) {
        var access = access(actor, companyId, Companies.Permission.ORDERS_EDIT);
        Order order = accessibleOrder(actor, access, companyId, orderId, true);
        if (confirm && order.pendingCancellation() != null) {
            if (order.documentsIssued() && !access.permissions().contains(Companies.Permission.APPROVE_REPLACEMENT)) throw ApiException.denied();
            db.sql("""
                    UPDATE transport_orders SET status = 'CANCELLED', status_before_cancel = ?,
                    cancellation_reason = ?, pending_cancellation = NULL WHERE company_id = ? AND id = ?
                    """).params(order.status().name(), order.pendingCancellation(), companyId, orderId).update();
            addEvent(actor, companyId, orderId, "CANCELLED", "Отмена подтверждена: " + order.pendingCancellation());
        } else if (!confirm && order.pendingCancellation() != null) {
            db.sql("UPDATE transport_orders SET pending_cancellation = NULL WHERE company_id = ? AND id = ?")
                    .params(companyId, orderId).update();
            addEvent(actor, companyId, orderId, "CANCEL_WITHDRAWN", "Запрос отмены отозван");
        } else if (!confirm && order.status() == Status.CANCELLED) {
            if (order.documentsIssued() && !access.permissions().contains(Companies.Permission.APPROVE_REPLACEMENT)) throw ApiException.denied();
            if (db.sql("SELECT COUNT(*) FROM transport_orders WHERE company_id = ? AND replaces_order_id = ? AND status <> 'CANCELLED'")
                    .params(companyId, orderId).query(Long.class).single() != 0) throw ApiException.conflict("Сначала отмените действующий заказ взамен исходного");
            Status restored = Objects.requireNonNullElse(order.statusBeforeCancel(), Status.NEW);
            db.sql("UPDATE transport_orders SET status = ?, status_before_cancel = NULL, cancellation_reason = NULL WHERE company_id = ? AND id = ?")
                    .params(restored.name(), companyId, orderId).update();
            addEvent(actor, companyId, orderId, "STATUS", "CANCELLED → " + restored.name());
        } else {
            throw ApiException.conflict("Нет отмены, которую можно обработать");
        }
        return detail(access, findOrder(companyId, orderId, false));
    }

    private Order findOrder(long companyId, long orderId, boolean lock) {
        return db.sql("SELECT " + ORDER_COLUMNS + " FROM transport_orders WHERE company_id = ? AND id = ?" + (lock ? " FOR UPDATE" : ""))
                .params(companyId, orderId).query(Order.class).optional().orElseThrow(ApiException::missing);
    }

    Order financeWrite(Accounts.Account actor, long companyId, long orderId, long tripId) {
        var access = access(actor, companyId, Companies.Permission.ORDERS_EDIT);
        if (!access.permissions().contains(Companies.Permission.FINANCE)) throw ApiException.denied();
        var order = accessibleOrder(actor, access, companyId, orderId, true);
        if (order.status() == Status.CANCELLED) throw ApiException.conflict("Заказ отменён");
        findTrip(companyId, orderId, tripId);
        return order;
    }

    Detail documentsForIssue(Accounts.Account actor, long companyId, long orderId) {
        return documentsForExport(actor, companyId, orderId, true);
    }

    Detail documentsForExport(Accounts.Account actor, long companyId, long orderId, boolean issue) {
        var access = access(actor, companyId, Companies.Permission.ORDERS_EDIT);
        if (!access.permissions().contains(Companies.Permission.FINANCE)) throw ApiException.denied();
        var order = accessibleOrder(actor, access, companyId, orderId, issue);
        if (order.status() == Status.CANCELLED || order.pendingCancellation() != null) throw ApiException.conflict("Заказ отменён или ожидает отмены");
        if (issue && order.replacesOrderId() != null && findOrder(companyId, order.replacesOrderId(), false).status() != Status.CANCELLED) {
            throw ApiException.conflict("Руководитель должен аннулировать исходный заказ перед выпуском замены");
        }
        return detail(access, order);
    }

    void recordIssue(Accounts.Account actor, long companyId, long orderId, String document) {
        db.sql("UPDATE transport_orders SET documents_issued = TRUE WHERE company_id = ? AND id = ?").params(companyId, orderId).update();
        addEvent(actor, companyId, orderId, "DOCUMENT_ISSUED", "Выпущен документ: " + document);
    }

    BigDecimal documentAdjustment(long companyId, long orderId, Long tripId) {
        var query = db.sql("SELECT COALESCE(SUM(a." + (tripId == null ? "customer_amount" : "carrier_amount")
                + "), 0) FROM trip_adjustments a JOIN trips t ON t.id = a.trip_id WHERE t.company_id = :company AND t.order_id = :order"
                + (tripId == null ? "" : " AND t.id = :trip")).param("company", companyId).param("order", orderId);
        if (tripId != null) query.param("trip", tripId);
        return query.query(BigDecimal.class).single();
    }

    @Transactional
    Detail replacement(Accounts.Account actor, long companyId, long orderId, String reason) {
        var access = access(actor, companyId, Companies.Permission.ORDERS_EDIT);
        if (!access.permissions().contains(Companies.Permission.FINANCE)) throw ApiException.denied();
        var order = accessibleOrder(actor, access, companyId, orderId, true);
        if (!order.documentsIssued() || order.status() == Status.CANCELLED || order.pendingCancellation() != null) throw ApiException.conflict("Заказ нельзя заменить сейчас");
        if (db.sql("SELECT COUNT(*) FROM transport_orders WHERE company_id = ? AND replaces_order_id = ? AND status <> 'CANCELLED'")
                .params(companyId, orderId).query(Long.class).single() != 0) throw ApiException.conflict("Для этого заказа уже есть действующая замена");
        var key = new GeneratedKeyHolder();
        db.sql("""
                INSERT INTO transport_orders (company_id, created_by, client, origin, destination, cargo, load_date, delivery_date,
                    income, status, currency, vat_included, client_id, client_tax_id, replaces_order_id, domestic, vat_percent)
                SELECT company_id, ?, client, origin, destination, cargo, load_date, delivery_date, income, 'NEW', currency,
                    vat_included, client_id, client_tax_id, id, domestic, vat_percent FROM transport_orders WHERE company_id = ? AND id = ?
                """).params(actor.id(), companyId, orderId).update(key, "id");
        long replacementId = key.getKey().longValue();
        db.sql("""
                INSERT INTO trips (company_id, order_id, origin, destination, carrier, driver, vehicle, cost, currency, vat_included,
                    route_details, carrier_phone, driver_phone, carrier_id, carrier_tax_id, domestic, vat_percent, income_tax_percent, payer_id, carrier_account, carrier_swift)
                SELECT company_id, ?, origin, destination, carrier, driver, vehicle, cost, currency, vat_included, route_details, carrier_phone,
                    driver_phone, carrier_id, carrier_tax_id, domestic, vat_percent, income_tax_percent, payer_id, carrier_account, carrier_swift
                FROM trips WHERE company_id = ? AND order_id = ?
                """).params(replacementId, companyId, orderId).update();
        db.sql("UPDATE transport_orders SET pending_cancellation = ? WHERE company_id = ? AND id = ?").params(reason.strip(), companyId, orderId).update();
        addEvent(actor, companyId, orderId, "CANCEL_REQUEST", "Запрошено аннулирование. Новый заказ №" + replacementId);
        addEvent(actor, companyId, replacementId, "ORDER_CREATED", "Создан взамен заказа №" + orderId);
        return detail(access, findOrder(companyId, replacementId, false));
    }

    private boolean hasLockedRate(long companyId, long orderId, Long tripId) {
        var query = db.sql("SELECT COUNT(*) FROM trips WHERE company_id = :company AND order_id = :order AND exchange_locked = TRUE"
                + (tripId == null ? "" : " AND id = :trip")).param("company", companyId).param("order", orderId);
        if (tripId != null) query.param("trip", tripId);
        return query.query(Long.class).single() != 0;
    }

    void requireDelegationManager(Accounts.Account actor, long companyId, long orderId) {
        var access = access(actor, companyId, Companies.Permission.ORDERS_EDIT);
        var order = accessibleOrder(actor, access, companyId, orderId, true);
        if (order.createdBy() != actor.id() && !seesAll(access)) throw ApiException.denied();
    }

    byte[] signedPdf(Accounts.Account actor, long companyId, long orderId) {
        var access = access(actor, companyId, Companies.Permission.ORDERS_READ);
        accessibleOrder(actor, access, companyId, orderId, false);
        return db.sql("SELECT pdf FROM signed_order_documents WHERE company_id = ? AND order_id = ?")
                .params(companyId, orderId).query((row, index) -> row.getBytes(1)).optional().orElseThrow(ApiException::missing);
    }

    private Order accessibleOrder(Accounts.Account actor, Companies.Workspace access, long companyId, long orderId, boolean lock) {
        Order order = findOrder(companyId, orderId, lock);
        if (!seesAll(access) && order.createdBy() != actor.id() && db.sql("""
                SELECT account_id FROM order_delegations WHERE company_id = ? AND order_id = ? AND account_id = ? AND expires_at > CURRENT_TIMESTAMP
                """).params(companyId, orderId, actor.id()).query(Long.class).optional().isEmpty()) throw ApiException.missing();
        return order;
    }

    private static boolean seesAll(Companies.Workspace access) {
        return access.permissions().contains(Companies.Permission.ORDERS_ALL);
    }

    private Trip findTrip(long companyId, long orderId, long tripId) {
        return db.sql("SELECT " + TRIP_COLUMNS + " FROM trips WHERE company_id = ? AND order_id = ? AND id = ?")
                .params(companyId, orderId, tripId).query(Trip.class).optional().orElseThrow(ApiException::missing);
    }

    private Companies.Workspace access(Accounts.Account actor, long companyId, Companies.Permission permission) {
        var access = companies.access(actor, companyId);
        if (!access.permissions().contains(permission)) throw ApiException.denied();
        return access;
    }

    private static void requireFinanceIfPresent(Companies.Workspace access, Object... fields) {
        for (Object field : fields) if (field != null && !access.permissions().contains(Companies.Permission.FINANCE)) throw ApiException.denied();
    }

    private static void requireOpen(Order order) {
        if (order.status() == Status.CLOSED || order.status() == Status.CANCELLED) throw ApiException.conflict("Заказ завершён");
    }

    private static void validateDates(LocalDate load, LocalDate delivery) {
        if (load.getYear() < 1000 || delivery.getYear() > 9999) throw ApiException.invalid("Укажите даты в диапазоне от 1000 до 9999 года");
    }

    private static String amount(BigDecimal value, Currency currency) { return value.toPlainString() + " " + currency.name(); }

    private static String optional(String value) { return value == null ? "" : value.strip(); }

    private void updateCounterparty(String table, String column, long companyId, long id, DirectoryApi.Counterparty counterparty) {
        db.sql("UPDATE " + table + " SET " + column + "_id = :ref, " + column + "_tax_id = :tax WHERE company_id = :company AND id = :id")
                .param("ref", counterparty == null ? null : counterparty.id(), java.sql.Types.BIGINT)
                .param("tax", counterparty == null ? "" : counterparty.taxId()).param("company", companyId).param("id", id).update();
    }

    void addEvent(Accounts.Account actor, long companyId, long orderId, String type, String detail) {
        db.sql("INSERT INTO order_history (company_id, order_id, actor_id, event_type, detail) VALUES (?, ?, ?, ?, ?)")
                .params(companyId, orderId, actor.id(), type, detail).update();
    }
}
