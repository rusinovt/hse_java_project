package kz.logisticonly.order;

import java.math.BigDecimal;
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
public class SaveOrder {
    private final Orders orders;
    private final OrderPersistence data;
    private final Directory directory;

    SaveOrder(Orders orders, OrderPersistence data, Directory directory) {
        this.orders = orders;
        this.data = data;
        this.directory = directory;
    }

    @Transactional
    Detail save(Accounts.Account actor,
            long companyId,
            Long orderId,
            OrderRequests.OrderInput input) {
        // Создаём новый заказ или сохраняем изменения существующего заказа.
        var access = orders.access(actor, companyId, Companies.Permission.ORDERS_EDIT);
        if (input.deliveryDate().isBefore(input.loadDate())) {
            throw ApiException.invalid("Дата выгрузки раньше даты погрузки");
        }
        validateDates(input.loadDate(), input.deliveryDate());
        requireFinanceIfPresent(access, input.income(), input.currency(), input.vatIncluded());
        if (input.vatPercent() != null && !access.permissions().contains(Companies.Permission.FINANCE)) {
            throw ApiException.denied();
        }
        if (Boolean.TRUE.equals(input.domestic()) && input.vatPercent() == null && access.permissions().contains(Companies.Permission.FINANCE)) {
            throw ApiException.invalid("Укажите ставку НДС для внутренней перевозки");
        }
        var client = input.clientId() == null ? null : directory.find(companyId, input.clientId(), DirectoryApi.Kind.CLIENT);
        String clientName = client == null ? input.client().strip() : client.legalName();
        if (orderId == null) {
            orderId = create(actor, companyId, input, clientName);
        } else {
            edit(actor, companyId, input, clientName, orderId, access);
        }
        if (input.domestic() != null || input.vatPercent() != null) {
            if (input.domestic() != null) data.updateTransportType(input.domestic(), companyId, orderId);
            if (input.vatPercent() != null || Boolean.FALSE.equals(input.domestic())) {
                data.updateVat(Boolean.FALSE.equals(input.domestic()) ? BigDecimal.ZERO : input.vatPercent(), companyId, orderId);
            }
        }
        orders.updateCounterparty("transport_orders", "client", companyId, orderId, client);
        return orders.detail(access, orders.findOrder(companyId, orderId, false));
    }

    private long create(Accounts.Account actor, long companyId, OrderRequests.OrderInput input, String clientName) {

        BigDecimal income = input.income() == null ? BigDecimal.ZERO : input.income();
        long orderId = data.insertOrder(companyId, actor.id(), clientName, input, income);
        orders.addEvent(actor, companyId, orderId, "ORDER_CREATED", "Заказ создан");
        if (income.signum() != 0) {
            orders.addEvent(actor, companyId, orderId, "FINANCE", "Ставка клиента: " + amount(income, Objects.requireNonNullElse(input.currency(), Currency.KZT)));
        }
        return orderId;
    }

    private void edit(Accounts.Account actor, long companyId, OrderRequests.OrderInput input, String clientName, long orderId, Companies.Workspace access) {
        Order order = orders.accessibleOrder(actor, access, companyId, orderId, true);
        requireOpen(order);
        if (order.documentsIssued() && ((input.domestic() != null && !Objects.equals(order.domestic(), input.domestic()))
                || (input.vatPercent() != null && (order.vatPercent() == null || order.vatPercent().compareTo(input.vatPercent()) != 0)))) {
            throw ApiException.conflict("Для изменения налогообложения выпущенного заказа создайте замену");
        }
        BigDecimal income = input.income() == null ? order.income() : input.income();
        boolean currencyChange = input.currency() != null && input.currency() != order.currency();
        if (currencyChange && orders.hasLockedRate(companyId, orderId, null)) {
            throw ApiException.conflict("Валюта заказа связана с зафиксированным курсом");
        }
        if (order.documentsIssued() && (currencyChange || income.compareTo(order.income()) != 0
                || (input.vatIncluded() != null && input.vatIncluded() != order.vatIncluded()))) throw ApiException.conflict("Для изменения ставки выпущенного заказа создайте замену");
        data.updateOrder(companyId, orderId, clientName, input, income, order);
        orders.addEvent(actor, companyId, orderId, "ORDER_EDITED", "Данные заказа обновлены");
        if (order.income().compareTo(income) != 0 || (input.currency() != null && order.currency() != input.currency())) {
            orders.addEvent(actor, companyId, orderId, "FINANCE", "Ставка клиента: " + amount(order.income(), order.currency()) + " → " + amount(income, Objects.requireNonNullElse(input.currency(), order.currency())));
        }
    }
}
