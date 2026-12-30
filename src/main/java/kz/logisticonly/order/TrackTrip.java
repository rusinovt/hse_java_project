package kz.logisticonly.order;

import java.time.LocalDate;
import kz.logisticonly.account.Accounts;
import kz.logisticonly.common.ApiException;
import kz.logisticonly.company.Companies;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static kz.logisticonly.order.Orders.*;

@Service
public class TrackTrip {
    private final Orders orders;
    private final OrderPersistence data;

    TrackTrip(Orders orders, OrderPersistence data) {
        this.orders = orders;
        this.data = data;
    }

    // Обновляем даты документов, сроки и отметки об оплате.
    @Transactional
    Detail saveTracking(Accounts.Account actor,
            long companyId,
            long orderId,
            long tripId,
            OrderRequests.TrackingInput input) {
        var access = orders.access(actor, companyId, Companies.Permission.ORDERS_EDIT);
        if (!access.permissions().contains(Companies.Permission.FINANCE)) {
            throw ApiException.denied();
        }
        Order order = orders.accessibleOrder(actor, access, companyId, orderId, true);
        if (order.status() == Status.CANCELLED) {
            throw ApiException.conflict("Заказ отменён");
        }
        if (order.status() == Status.CLOSED && (input.documentsReceived() == null || input.documentsSent() == null)) {
            throw ApiException.conflict("Откройте заказ заново, чтобы убрать отметку о документах");
        }
        orders.findTrip(companyId, orderId, tripId);
        for (LocalDate day : new LocalDate[]{input.documentsReceived(), input.documentsSent(), input.carrierDueDate(), input.customerDueDate()}) {
            if (day != null) validateDates(day, day);
        }
        data.updateTracking(input.documentsReceived(), input.documentsSent(), input.carrierDueDate(), input.customerDueDate(), input.carrierBankDays(), input.customerBankDays(), input.carrierPaid(), input.customerPaid(), companyId, orderId, tripId);
        orders.addEvent(actor, companyId, orderId, "FINANCE", "Обновлены документы и оплаты рейса №" + tripId);
        return orders.detail(access, order);
    }
}
