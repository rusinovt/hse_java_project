package kz.logisticonly.order;

import jakarta.validation.Valid;
import java.util.List;
import kz.logisticonly.account.Accounts;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import static kz.logisticonly.order.OrderRequests.*;

@RestController
@RequestMapping("/api/companies/{companyId}/orders")
public class OrderApi {
    private final Accounts accounts;
    private final Orders orders;
    private final OrderDocuments documents;
    private final SaveOrder saveOrder;

    OrderApi(Accounts accounts,
            Orders orders, OrderDocuments documents,
            SaveOrder saveOrder) {
        this.accounts = accounts;
        this.orders = orders;
        this.documents = documents;
        this.saveOrder = saveOrder;
    }

    @GetMapping
    List<Orders.OrderView> list(Authentication auth, @PathVariable long companyId) {
        return orders.list(accounts.actor(auth, false), companyId);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Orders.Detail create(Authentication auth,
            @PathVariable long companyId,
            @Valid @RequestBody OrderInput input) {
        return saveOrder.save(accounts.actor(auth, false), companyId, null, input);
    }

    @GetMapping("/{orderId}")
    Orders.Detail detail(Authentication auth,
            @PathVariable long companyId,
            @PathVariable long orderId) {
        return orders.detail(accounts.actor(auth, false), companyId, orderId);
    }

    @GetMapping("/{orderId}/signed-pdf")
    org.springframework.http.ResponseEntity<byte[]> signedPdf(Authentication auth, @PathVariable long companyId, @PathVariable long orderId) {
        return org.springframework.http.ResponseEntity.ok()
                .header("Content-Disposition", "attachment; filename=signed-order-" + orderId + ".pdf")
                .cacheControl(org.springframework.http.CacheControl.noStore())
                .contentType(org.springframework.http.MediaType.APPLICATION_PDF)
                .body(documents.signedPdf(accounts.actor(auth, false), companyId, orderId));
    }

    @PutMapping("/{orderId}")
    Orders.Detail edit(Authentication auth,
            @PathVariable long companyId,
            @PathVariable long orderId,
            @Valid @RequestBody OrderInput input) {
        return saveOrder.save(accounts.actor(auth, false), companyId, orderId, input);
    }

}
