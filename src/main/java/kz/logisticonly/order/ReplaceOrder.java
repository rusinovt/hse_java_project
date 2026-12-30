package kz.logisticonly.order;

import kz.logisticonly.account.Accounts;
import kz.logisticonly.common.ApiException;
import kz.logisticonly.company.Companies;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static kz.logisticonly.order.Orders.*;

@Service
public class ReplaceOrder {
    private final Orders orders;
    private final OrderPersistence data;

    ReplaceOrder(Orders orders, OrderPersistence data) {
        this.orders = orders;
        this.data = data;
    }

    // Копируем данные в новый заказ, а старый отправляем на отмену.
    @Transactional
    Detail replacement(Accounts.Account actor, long companyId, long orderId, String reason) {
        var access = orders.access(actor, companyId, Companies.Permission.ORDERS_EDIT);
        if (!access.permissions().contains(Companies.Permission.FINANCE)) {
            throw ApiException.denied();
        }
        var order = orders.accessibleOrder(actor, access, companyId, orderId, true);
        if (!order.documentsIssued() || order.status() == Status.CANCELLED || order.pendingCancellation() != null) {
            throw ApiException.conflict("Заказ нельзя заменить сейчас");
        }
        if (data.countActiveReplacements(companyId, orderId) != 0) throw ApiException.conflict("Для этого заказа уже есть действующая замена");
        long replacementId = data.copyOrder(actor.id(), companyId, orderId);
        data.copyTrips(replacementId, companyId, orderId);
        data.requestCancellation(reason.strip(), companyId, orderId);
        orders.addEvent(actor, companyId, orderId, "CANCEL_REQUEST", "Запрошено аннулирование. Новый заказ №" + replacementId);
        orders.addEvent(actor, companyId, replacementId, "ORDER_CREATED", "Создан взамен заказа №" + orderId);
        return orders.detail(access, orders.findOrder(companyId, replacementId, false));
    }
}
