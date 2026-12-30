package kz.logisticonly.order;

import jakarta.validation.Valid;
import kz.logisticonly.account.Accounts;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import static kz.logisticonly.order.OrderRequests.*;

@RestController
@RequestMapping("/api/companies/{companyId}/orders")
public class OrderStatusApi {
    private final Accounts accounts;
    private final ChangeStatus changeStatus;
    private final CancelOrder cancelOrder;
    private final ReplaceOrder replaceOrder;

    OrderStatusApi(Accounts accounts,
            ChangeStatus changeStatus,
            CancelOrder cancelOrder,
            ReplaceOrder replaceOrder) {
        this.accounts = accounts;
        this.changeStatus = changeStatus;
        this.cancelOrder = cancelOrder;
        this.replaceOrder = replaceOrder;
    }

    @PatchMapping("/{orderId}/status")
    Orders.Detail status(Authentication auth,
            @PathVariable long companyId,
            @PathVariable long orderId,
            @Valid @RequestBody StatusInput input) {
        return changeStatus.changeStatus(accounts.actor(auth, false), companyId, orderId, input);
    }

    @PostMapping("/{orderId}/cancellation/confirm")
    Orders.Detail confirmCancellation(Authentication auth,
            @PathVariable long companyId,
            @PathVariable long orderId) {
        return cancelOrder.cancellation(accounts.actor(auth, false), companyId, orderId, true);
    }

    @DeleteMapping("/{orderId}/cancellation")
    Orders.Detail undoCancellation(Authentication auth,
            @PathVariable long companyId,
            @PathVariable long orderId) {
        return cancelOrder.cancellation(accounts.actor(auth, false), companyId, orderId, false);
    }

    @PostMapping("/{orderId}/replacement")
    @ResponseStatus(HttpStatus.CREATED)
    Orders.Detail replacement(Authentication auth,
            @PathVariable long companyId,
            @PathVariable long orderId,
            @Valid @RequestBody ReplacementInput input) {
        return replaceOrder.replacement(accounts.actor(auth, false), companyId, orderId, input.reason());
    }
}
