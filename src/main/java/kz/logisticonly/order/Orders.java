package kz.logisticonly.order;

import com.fasterxml.jackson.annotation.JsonFormat;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import kz.logisticonly.account.Accounts;
import kz.logisticonly.common.ApiException;
import kz.logisticonly.company.Companies;
import kz.logisticonly.directory.DirectoryApi;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class Orders {
    // Здесь хранится основная логика заказов и рейсов.
    public enum Status { NEW, CONFIRMED, READY, IN_TRANSIT, DELIVERED, CLOSED, CANCELLED }
    public enum Currency { KZT, RUB, EUR, USD }

    public record Order(long id,
            long companyId,
            long createdBy,
            String client,
            String origin,
            String destination,
            String cargo,
                 LocalDate loadDate, LocalDate deliveryDate, BigDecimal income, Status status, String cancellationReason,
                 Currency currency, boolean vatIncluded, Status statusBeforeCancel, String pendingCancellation, Long clientId, String clientTaxId,
                 boolean documentsIssued, Long replacesOrderId, Boolean domestic, BigDecimal vatPercent) {}
    public record OrderView(long id,
            String client,
            String origin,
            String destination,
            String cargo,
            LocalDate loadDate,
                     LocalDate deliveryDate, Status status, String cancellationReason, String pendingCancellation, Finance finance,
                     Long clientId, String clientTaxId, String carriers, boolean documentsIssued, Long replacesOrderId,
                     Boolean domestic, BigDecimal vatPercent) {}
    public record Finance(BigDecimal income,
            BigDecimal expenses,
            BigDecimal margin,
            BigDecimal marginPercent,
            Currency currency,
            boolean vatIncluded,
            BigDecimal incomeWithoutVat) {}
    public record Trip(long id,
            String origin,
            String destination,
            String carrier,
            String driver,
            String vehicle,
            BigDecimal cost,
                Currency currency, Boolean vatIncluded, String routeDetails, String carrierPhone, String driverPhone, Long carrierId, String carrierTaxId) {}
    public record Event(String actor, String eventType, String detail, Instant createdAt) {}
    public record Tracking(long tripId,
            LocalDate documentsReceived,
            LocalDate documentsSent,
            LocalDate carrierDueDate,
                    LocalDate customerDueDate, Integer carrierBankDays, Integer customerBankDays, boolean carrierPaid, boolean customerPaid,
                    Long payerId, String carrierAccount, String carrierSwift, BigDecimal paymentPlanKzt, BigDecimal customerPlanKzt) {}
    public record TripFinance(long tripId,
            Currency exchangeFrom,
            Currency exchangeTo,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal exchangeRate,
                       String exchangeSource, LocalDateTime exchangeRecordedAt, BigDecimal vatPercent,
                       BigDecimal incomeTaxPercent, String financeNote, boolean exchangeLocked, Boolean domestic) {}
    public record Detail(OrderView order,
            List<Trip> trips,
            List<Event> history,
            List<Status> nextStatuses,
            List<Tracking> tracking,
                  List<TripFinance> tripFinance, boolean signedPdf) {}

    static final String ORDER_COLUMNS = "id, company_id, created_by, client, origin, destination, cargo, load_date, delivery_date, income, status, cancellation_reason, currency, vat_included, status_before_cancel, pending_cancellation, client_id, client_tax_id, documents_issued, replaces_order_id, domestic, vat_percent";
    static final String TRIP_COLUMNS = "id, origin, destination, carrier, driver, vehicle, cost, currency, vat_included, route_details, carrier_phone, driver_phone, carrier_id, carrier_tax_id";

    private final OrderPersistence data;
    private final Companies companies;

    private final OrderRepository repository;

    Orders(OrderPersistence data, Companies companies, OrderRepository repository) {
        this.repository = repository;
        this.data = data;
        this.companies = companies;

    }

    public List<OrderView> list(Accounts.Account actor, long companyId) {
        // Перед выдачей списка проверяем доступ пользователя к компании.
        var access = access(actor, companyId, Companies.Permission.ORDERS_READ);
        boolean finance = access.permissions().contains(Companies.Permission.FINANCE);
        return repository.list(actor, companyId, access, finance);
    }

    @Transactional(readOnly = true)
    public Detail detail(Accounts.Account actor, long companyId, long orderId) {
        // Собираем полную карточку заказа: рейсы, историю, финансы и документы.
        var access = access(actor, companyId, Companies.Permission.ORDERS_READ);
        return detail(access, accessibleOrder(actor, access, companyId, orderId, false));
    }

    // Без права на финансы скрываем суммы и финансовые записи в истории.
    Detail detail(Companies.Workspace access, Order order) {
        return repository.detail(access, order);
    }

    public Order findOrder(long companyId, long orderId, boolean lock) {
        return data.findOrder(lock, companyId, orderId).orElseThrow(ApiException::missing);
    }

    public Order financeWrite(Accounts.Account actor, long companyId, long orderId, long tripId) {
        var access = access(actor, companyId, Companies.Permission.ORDERS_EDIT);
        if (!access.permissions().contains(Companies.Permission.FINANCE)) {
            throw ApiException.denied();
        }
        var order = accessibleOrder(actor, access, companyId, orderId, true);
        if (order.status() == Status.CANCELLED) {
            throw ApiException.conflict("Заказ отменён");
        }
        findTrip(companyId, orderId, tripId);
        return order;
    }

    public boolean hasLockedRate(long companyId, long orderId, Long tripId) {
        return data.hasLockedRate(companyId, orderId, tripId);
    }

    public void requireDelegationManager(Accounts.Account actor, long companyId, long orderId) {
        var access = access(actor, companyId, Companies.Permission.ORDERS_EDIT);
        var order = accessibleOrder(actor, access, companyId, orderId, true);
        if (order.createdBy() != actor.id() && !seesAll(access)) {
            throw ApiException.denied();
        }
    }

    // Проверяем, может ли пользователь открыть именно этот заказ.
    public Order accessibleOrder(Accounts.Account actor,
            Companies.Workspace access,
            long companyId,
            long orderId,
            boolean lock) {
        Order order = findOrder(companyId, orderId, lock);
        if (!seesAll(access) && order.createdBy() != actor.id() && data.findActiveDelegation(companyId, orderId, actor.id()).isEmpty()) throw ApiException.missing();
        return order;
    }

    public static boolean seesAll(Companies.Workspace access) {
        return access.permissions().contains(Companies.Permission.ORDERS_ALL);
    }

    public Trip findTrip(long companyId, long orderId, long tripId) {
        return data.findTrip(companyId, orderId, tripId)
              .orElseThrow(ApiException::missing);
    }

    public Companies.Workspace access(Accounts.Account actor,
            long companyId,
            Companies.Permission permission) {
        var access = companies.access(actor, companyId);
        if (!access.permissions().contains(permission)) {
            throw ApiException.denied();
        }
        return access;
    }

    public static void requireFinanceIfPresent(Companies.Workspace access, Object... fields) {
        for (Object field : fields) if (field != null && !access.permissions().contains(Companies.Permission.FINANCE)) throw ApiException.denied();
    }

    public static void requireOpen(Order order) {
        if (order.status() == Status.CLOSED || order.status() == Status.CANCELLED) {
            throw ApiException.conflict("Заказ завершён");
        }
    }

    public static void validateDates(LocalDate load, LocalDate delivery) {
        if (load.getYear() < 1000 || delivery.getYear() > 9999) {
            throw ApiException.invalid("Укажите даты в диапазоне от 1000 до 9999 года");
        }
    }

    public static String amount(BigDecimal value, Currency currency) { return value.toPlainString() + " " + currency.name(); }

    public static String optional(String value) { return value == null ? "" : value.strip(); }

    public void updateCounterparty(String table,
            String column,
            long companyId,
            long id,
            DirectoryApi.Counterparty counterparty) {
        data.updateCounterparty(table, column, counterparty == null ? null : counterparty.id(), counterparty == null ? "" : counterparty.taxId(), companyId, id);
    }

    public void addEvent(Accounts.Account actor,
            long companyId,
            long orderId,
            String type,
            String detail) {
        data.insertHistory(companyId, orderId, actor.id(), type, detail);
    }
}
