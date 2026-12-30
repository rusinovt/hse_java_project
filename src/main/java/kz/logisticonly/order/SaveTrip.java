package kz.logisticonly.order;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.Objects;
import kz.logisticonly.account.Accounts;
import kz.logisticonly.common.ApiException;
import kz.logisticonly.company.Companies;
import kz.logisticonly.directory.Directory;
import kz.logisticonly.directory.DirectoryApi;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static kz.logisticonly.order.Orders.*;

@Service
public class SaveTrip {
    private final Orders orders;
    private final OrderPersistence data;
    private final Directory directory;

    SaveTrip(Orders orders, OrderPersistence data, Directory directory) {
        this.orders = orders;
        this.data = data;
        this.directory = directory;
    }

    // Добавляем рейс к заказу или меняем данные уже созданного рейса.
    @Transactional
    Detail saveTrip(Accounts.Account actor,
            long companyId,
            long orderId,
            Long tripId,
            OrderRequests.TripInput input) {
        var access = orders.access(actor, companyId, Companies.Permission.ORDERS_EDIT);
        Order order = orders.accessibleOrder(actor, access, companyId, orderId, true);
        requireOpen(order);
        requireFinanceIfPresent(access, input.cost(), input.currency(), input.vatIncluded());
        var carrier = input.carrierId() == null ? null : directory.find(companyId, input.carrierId(), DirectoryApi.Kind.CARRIER);
        String carrierName = carrier == null ? input.carrier().strip() : carrier.legalName();
        String vehicle = input.vehicle().strip().toUpperCase(Locale.ROOT);
        if (vehicle.length() > 40) {
            throw ApiException.invalid("Госномер слишком длинный");
        }
        if (tripId == null) {
            tripId = create(actor, companyId, input, orderId, order, carrierName, vehicle);
        } else {
            edit(actor, companyId, input, orderId, order, carrierName, vehicle, tripId);
        }
        orders.updateCounterparty("trips", "carrier", companyId, tripId, carrier);
        return orders.detail(access, order);
    }

    private long create(Accounts.Account actor, long companyId, OrderRequests.TripInput input, long orderId, Order order, String carrierName, String vehicle) {
        if (order.documentsIssued()) {
            throw ApiException.conflict("Для нового рейса создайте отдельный заказ");
        }

        BigDecimal cost = input.cost() == null ? BigDecimal.ZERO : input.cost();
        Currency currency = Objects.requireNonNullElse(input.currency(), order.currency());
        long tripId = data.insertTrip(companyId, orderId, carrierName, vehicle, input, cost, currency);
        orders.addEvent(actor, companyId, orderId, "TRIP_ADDED", "Добавлен рейс");
        if (cost.signum() != 0) {
            orders.addEvent(actor, companyId, orderId, "FINANCE", "Стоимость нового рейса: " + amount(cost, currency));
        }
        return tripId;
    }

    private void edit(Accounts.Account actor, long companyId, OrderRequests.TripInput input, long orderId, Order order, String carrierName, String vehicle, long tripId) {
        Trip trip = orders.findTrip(companyId, orderId, tripId);
        BigDecimal cost = input.cost() == null ? trip.cost() : input.cost();
        Currency currency = Objects.requireNonNullElse(input.currency(), trip.currency());
        if (trip.currency() != currency && orders.hasLockedRate(companyId, orderId, tripId)) {
            throw ApiException.conflict("Валюта рейса связана с зафиксированным курсом");
        }
        if (order.documentsIssued() && (cost.compareTo(trip.cost()) != 0 || trip.currency() != currency
                || (input.vatIncluded() != null && !input.vatIncluded().equals(trip.vatIncluded())))) throw ApiException.conflict("Для изменения ставки выпущенного заказа создайте замену");
        data.updateTrip(companyId, orderId, tripId, carrierName, vehicle, input, cost, currency, trip);
        orders.addEvent(actor, companyId, orderId, "TRIP_EDITED", "Данные рейса обновлены");
        if (trip.cost().compareTo(cost) != 0 || trip.currency() != currency) {
            orders.addEvent(actor, companyId, orderId, "FINANCE", "Стоимость рейса: " + amount(trip.cost(), trip.currency()) + " → " + amount(cost, currency));
        }
    }
}
