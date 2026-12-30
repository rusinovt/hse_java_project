package kz.logisticonly.order;

import java.math.BigDecimal;
import kz.logisticonly.account.Accounts;
import kz.logisticonly.common.ApiException;
import kz.logisticonly.company.Companies;
import org.springframework.stereotype.Service;

import static kz.logisticonly.order.Orders.*;

@Service
public class OrderDocuments {
    private final Orders orders;
    private final OrderPersistence data;

    OrderDocuments(Orders orders, OrderPersistence data) {
        this.orders = orders;
        this.data = data;
    }

    public Detail documentsForIssue(Accounts.Account actor, long companyId, long orderId) {
        return documentsForExport(actor, companyId, orderId, true);
    }

    public Detail documentsForExport(Accounts.Account actor,
            long companyId,
            long orderId,
            boolean issue) {
        var access = orders.access(actor, companyId, Companies.Permission.ORDERS_EDIT);
        if (!access.permissions().contains(Companies.Permission.FINANCE)) {
            throw ApiException.denied();
        }
        var order = orders.accessibleOrder(actor, access, companyId, orderId, issue);
        if (order.status() == Status.CANCELLED || order.pendingCancellation() != null) {
            throw ApiException.conflict("Заказ отменён или ожидает отмены");
        }
        if (issue && order.replacesOrderId() != null && orders.findOrder(companyId, order.replacesOrderId(), false).status() != Status.CANCELLED) {
            throw ApiException.conflict("Руководитель должен аннулировать исходный заказ перед выпуском замены");
        }
        return orders.detail(access, order);
    }

    public void recordIssue(Accounts.Account actor,
            long companyId,
            long orderId,
            String document) {
        data.markDocumentsIssued(companyId, orderId);
        orders.addEvent(actor, companyId, orderId, "DOCUMENT_ISSUED", "Выпущен документ: " + document);
    }

    public BigDecimal documentAdjustment(long companyId, long orderId, Long tripId) {
        return data.documentAdjustment(companyId, orderId, tripId);
    }

    byte[] signedPdf(Accounts.Account actor, long companyId, long orderId) {
        var access = orders.access(actor, companyId, Companies.Permission.ORDERS_READ);
        orders.accessibleOrder(actor, access, companyId, orderId, false);
        return data.findSignedPdf(companyId, orderId)
                        .orElseThrow(ApiException::missing);
    }
}
