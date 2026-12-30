package kz.logisticonly.order;

import java.util.Locale;
import kz.logisticonly.account.Accounts;
import kz.logisticonly.common.ApiException;
import kz.logisticonly.company.Companies;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static kz.logisticonly.order.Orders.*;

@Service
public class SavePaymentPlan {
    private final Orders orders;
    private final OrderPersistence data;

    SavePaymentPlan(Orders orders, OrderPersistence data) {
        this.orders = orders;
        this.data = data;
    }

    // Сохраняем плательщика, реквизиты перевозчика и плановые суммы.
    @Transactional
    Detail savePaymentPlan(Accounts.Account actor,
            long companyId,
            long orderId,
            long tripId,
            OrderRequests.PaymentPlanInput input) {
        var access = orders.access(actor, companyId, Companies.Permission.ORDERS_EDIT);
        if (!access.permissions().contains(Companies.Permission.FINANCE)) {
            throw ApiException.denied();
        }
        Order order = orders.accessibleOrder(actor, access, companyId, orderId, true);
        if (order.status() == Status.CANCELLED) {
            throw ApiException.conflict("Заказ отменён");
        }
        orders.findTrip(companyId, orderId, tripId);
        if (input.payerId() != null && data.findPayer(companyId, input.payerId()).isEmpty()) throw ApiException.missing();
        String account = optional(input.carrierAccount()).replace(" ", "").toUpperCase(Locale.ROOT);
        String swift = optional(input.carrierSwift()).toUpperCase(Locale.ROOT);
        if (!account.isEmpty() && !account.matches("[A-Z0-9]{5,34}")) {
            throw ApiException.invalid("Проверьте расчётный счёт");
        }
        if (!swift.isEmpty() && !swift.matches("[A-Z]{4}[A-Z]{2}[A-Z0-9]{2}([A-Z0-9]{3})?")) {
            throw ApiException.invalid("Проверьте БИК / SWIFT");
        }
        data.updatePaymentPlan(input.payerId(), account, swift, input.paymentPlanKzt(), input.customerPlanKzt(), companyId, orderId, tripId);
        orders.addEvent(actor, companyId, orderId, "FINANCE", "Обновлены данные платёжного реестра рейса №" + tripId);
        return orders.detail(access, order);
    }
}
