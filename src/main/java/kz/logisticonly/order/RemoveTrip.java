package kz.logisticonly.order;

import kz.logisticonly.account.Accounts;
import kz.logisticonly.common.ApiException;
import kz.logisticonly.company.Companies;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static kz.logisticonly.order.Orders.*;

@Service
public class RemoveTrip {
    private final Orders orders;
    private final OrderPersistence data;

    RemoveTrip(Orders orders, OrderPersistence data) {
        this.orders = orders;
        this.data = data;
    }

    // Проверяем, можно ли удалить рейс, и записываем удаление в историю.
    @Transactional
    Detail removeTrip(Accounts.Account actor, long companyId, long orderId, long tripId) {
        var access = orders.access(actor, companyId, Companies.Permission.ORDERS_EDIT);
        Order order = orders.accessibleOrder(actor, access, companyId, orderId, true);
        if (order.documentsIssued() || orders.hasLockedRate(companyId, orderId, tripId)) {
            throw ApiException.conflict("Нельзя удалить рейс с выпущенным документом или зафиксированным курсом");
        }
        if (order.status() != Status.NEW && order.status() != Status.CONFIRMED) {
            throw ApiException.conflict("Рейс можно удалить до готовности заказа к выезду");
        }
        Trip trip = orders.findTrip(companyId, orderId, tripId);
        requireFinanceIfPresent(access, trip.cost().signum() == 0 ? null : trip.cost());
        data.deleteTrip(companyId, orderId, tripId);
        orders.addEvent(actor, companyId, orderId, "TRIP_REMOVED", "Рейс удалён");
        if (trip.cost().signum() != 0) {
            orders.addEvent(actor, companyId, orderId, "FINANCE", "Исключена стоимость рейса: " + amount(trip.cost(), trip.currency()));
        }
        return orders.detail(access, order);
    }
}
