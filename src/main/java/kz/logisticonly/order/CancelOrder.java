package kz.logisticonly.order;

import java.util.Objects;
import kz.logisticonly.account.Accounts;
import kz.logisticonly.common.ApiException;
import kz.logisticonly.company.Companies;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static kz.logisticonly.order.Orders.*;

@Service
public class CancelOrder {
    private final Orders orders;
    private final OrderPersistence data;

    CancelOrder(Orders orders, OrderPersistence data) {
        this.orders = orders;
        this.data = data;
    }

    // Подтверждаем отмену, отзываем запрос или возвращаем заказ к прежнему статусу.
    @Transactional
    Detail cancellation(Accounts.Account actor, long companyId, long orderId, boolean confirm) {
        var access = orders.access(actor, companyId, Companies.Permission.ORDERS_EDIT);
        Order order = orders.accessibleOrder(actor, access, companyId, orderId, true);
        if (confirm && order.pendingCancellation() != null) {
            if (order.documentsIssued() && !access.permissions().contains(Companies.Permission.APPROVE_REPLACEMENT)) {
                throw ApiException.denied();
            }
            data.confirmCancellation(order.status().name(), order.pendingCancellation(), companyId, orderId);
            orders.addEvent(actor, companyId, orderId, "CANCELLED", "Отмена подтверждена: " + order.pendingCancellation());
        } else if (!confirm && order.pendingCancellation() != null) {
            data.clearCancellationRequest(companyId, orderId);
            orders.addEvent(actor, companyId, orderId, "CANCEL_WITHDRAWN", "Запрос отмены отозван");
        } else if (!confirm && order.status() == Status.CANCELLED) {
            if (order.documentsIssued() && !access.permissions().contains(Companies.Permission.APPROVE_REPLACEMENT)) {
                throw ApiException.denied();
            }
            if (data.countActiveReplacements(companyId, orderId) != 0) throw ApiException.conflict("Сначала отмените действующий заказ взамен исходного");
            Status restored = Objects.requireNonNullElse(order.statusBeforeCancel(), Status.NEW);
            data.restorePreviousStatus(restored.name(), companyId, orderId);
            orders.addEvent(actor, companyId, orderId, "STATUS", "CANCELLED → " + restored.name());
        } else {
            throw ApiException.conflict("Нет отмены, которую можно обработать");
        }
        return orders.detail(access, orders.findOrder(companyId, orderId, false));
    }
}
