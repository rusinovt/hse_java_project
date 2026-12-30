package kz.logisticonly.order;

import jakarta.validation.Valid;
import kz.logisticonly.account.Accounts;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import static kz.logisticonly.order.OrderRequests.*;

@RestController
@RequestMapping("/api/companies/{companyId}/orders")
public class TripFinanceApi {
    private final Accounts accounts;
    private final TrackTrip trackTrip;
    private final SavePaymentPlan savePaymentPlan;
    private final SaveTripFinance saveTripFinance;

    TripFinanceApi(Accounts accounts,
            TrackTrip trackTrip,
            SavePaymentPlan savePaymentPlan,
            SaveTripFinance saveTripFinance) {
        this.accounts = accounts;
        this.trackTrip = trackTrip;
        this.savePaymentPlan = savePaymentPlan;
        this.saveTripFinance = saveTripFinance;
    }

    @PutMapping("/{orderId}/trips/{tripId}/tracking")
    Orders.Detail tracking(Authentication auth,
            @PathVariable long companyId,
            @PathVariable long orderId,
            @PathVariable long tripId,
                           @Valid @RequestBody TrackingInput input) {
        return trackTrip.saveTracking(accounts.actor(auth, false), companyId, orderId, tripId, input);
    }

    @PutMapping("/{orderId}/trips/{tripId}/payment-plan")
    Orders.Detail paymentPlan(Authentication auth,
            @PathVariable long companyId,
            @PathVariable long orderId,
            @PathVariable long tripId,
                              @Valid @RequestBody PaymentPlanInput input) {
        return savePaymentPlan.savePaymentPlan(accounts.actor(auth, false), companyId, orderId, tripId, input);
    }

    @PutMapping("/{orderId}/trips/{tripId}/finance")
    Orders.Detail finance(Authentication auth,
            @PathVariable long companyId,
            @PathVariable long orderId,
            @PathVariable long tripId,
                          @Valid @RequestBody FinanceInput input) {
        return saveTripFinance.saveTripFinance(accounts.actor(auth, false), companyId, orderId, tripId, input);
    }

}
