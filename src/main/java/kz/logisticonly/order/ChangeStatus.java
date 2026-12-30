package kz.logisticonly.order;

import kz.logisticonly.account.Accounts;
import kz.logisticonly.common.ApiException;
import kz.logisticonly.company.Companies;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static kz.logisticonly.order.Orders.*;

@Service
public class ChangeStatus {
    private final Orders orders;
    private final OrderPersistence data;

    ChangeStatus(Orders orders, OrderPersistence data) {
        this.orders = orders;
        this.data = data;
    }

    // Перед сменой статуса проверяем, хватает ли данных. Например, для выезда нужен рейс.
    @Transactional
    Detail changeStatus(Accounts.Account actor,
            long companyId,
            long orderId,
            OrderRequests.StatusInput input) {
        var access = orders.access(actor, companyId, Companies.Permission.ORDERS_EDIT);
        Order order = orders.accessibleOrder(actor, access, companyId, orderId, true);
        Status to = input.status();
        if (order.status() == Status.CANCELLED || order.pendingCancellation() != null || to == order.status()) {
            throw ApiException.conflict("Этот переход статуса недоступен");
        }
        if (to == Status.CANCELLED) {
            if (input.reason() == null || input.reason().isBlank()) {
                throw ApiException.invalid("Укажите причину отмены");
            }
            String reason = input.reason().strip();
            data.requestCancellation(reason, companyId, orderId);
            orders.addEvent(actor, companyId, orderId, "CANCEL_REQUEST", "Запрошена отмена: " + reason);
            return orders.detail(access, orders.findOrder(companyId, orderId, false));
        }
        if ((to == Status.READY || to == Status.IN_TRANSIT || to == Status.CLOSED) && data.countTrips(companyId, orderId) == 0) {
            throw ApiException.conflict("Добавьте хотя бы один рейс");
        }
        if (to == Status.CLOSED && data.countTripsWithoutDocuments(companyId, orderId) != 0) {
            throw ApiException.conflict("Для закрытия отметьте получение документов перевозчика и выставление документов заказчику по всем рейсам");
        }
        if (to == Status.CLOSED && order.replacesOrderId() != null && orders.findOrder(companyId, order.replacesOrderId(), false).status() != Status.CANCELLED) {
            throw ApiException.conflict("Сначала аннулируйте исходный заказ");
        }
        data.updateStatus(to.name(), companyId, orderId);
        orders.addEvent(actor, companyId, orderId, "STATUS", order.status().name() + " → " + to.name());
        return orders.detail(access, orders.findOrder(companyId, orderId, false));
    }
}
