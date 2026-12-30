package kz.logisticonly.order;

import java.util.Objects;
import kz.logisticonly.account.Accounts;
import kz.logisticonly.common.ApiException;
import kz.logisticonly.company.Companies;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static kz.logisticonly.order.Orders.*;

@Service
public class SaveTripFinance {
    private final Orders orders;
    private final OrderPersistence data;

    SaveTripFinance(Orders orders, OrderPersistence data) {
        this.orders = orders;
        this.data = data;
    }

    // Проверяем валюты и сохраняем курс и налоги для рейса.
    @Transactional
    Detail saveTripFinance(Accounts.Account actor,
            long companyId,
            long orderId,
            long tripId,
            OrderRequests.FinanceInput input) {
        var access = orders.access(actor, companyId, Companies.Permission.ORDERS_EDIT);
        if (!access.permissions().contains(Companies.Permission.FINANCE)) {
            throw ApiException.denied();
        }
        var order = orders.accessibleOrder(actor, access, companyId, orderId, true);
        var trip = orders.findTrip(companyId, orderId, tripId);
        if (order.status() == Status.CANCELLED) {
            throw ApiException.conflict("Заказ отменён");
        }
        ExchangeRateValidator.validate(order, trip, input);
        var old = data.readTripFinance(companyId, tripId);
        if (old.exchangeLocked() && (input.exchangeRate() == null || old.exchangeRate().compareTo(input.exchangeRate()) != 0
                || !Objects.equals(old.exchangeRecordedAt(), input.exchangeRecordedAt())
                || !Objects.equals(old.exchangeSource(), optional(input.exchangeSource())))) throw ApiException.conflict("Курс уже зафиксирован");
        if (input.exchangeRate() != null && !old.exchangeLocked() && input.exchangeRecordedAt() == null) {
            throw ApiException.invalid("Укажите дату курса");
        }
        data.updateTripFinance(input.exchangeRate(), trip.currency().name(), order.currency().name(), input.exchangeRate() == null ? "" : optional(input.exchangeSource()), input.exchangeRate() == null ? null : input.exchangeRecordedAt(), input.vatPercent(), input.incomeTaxPercent(), input.exchangeRate() != null, input.domestic(), optional(input.financeNote()), companyId, orderId, tripId);
        String oldRate = old.exchangeRate() == null ? "—" : old.exchangeRate().stripTrailingZeros().toPlainString() + " (" + old.exchangeFrom() + " → " + old.exchangeTo() + ")";
        String newRate = input.exchangeRate() == null ? "—" : input.exchangeRate().toPlainString() + " (" + trip.currency() + " → " + order.currency() + ")";
        orders.addEvent(actor, companyId, orderId, "FINANCE", "Рейс №" + tripId + ". Курс: " + oldRate + " → " + newRate
                + "; НДС: " + shown(old.vatPercent()) + " → " + shown(input.vatPercent()) + "; КПН: " + shown(old.incomeTaxPercent()) + " → " + shown(input.incomeTaxPercent()));
        return orders.detail(access, order);
    }

    private static String shown(Object value) { return value == null ? "—" : value + "%"; }
}
