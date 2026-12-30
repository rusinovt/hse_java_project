package kz.logisticonly.order;

import jakarta.validation.Valid;
import kz.logisticonly.account.Accounts;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import static kz.logisticonly.order.OrderRequests.*;

@RestController
@RequestMapping("/api/companies/{companyId}/orders")
public class TripApi {
    private final Accounts accounts;
    private final SaveTrip saveTrip;
    private final RemoveTrip removeTrip;

    TripApi(Accounts accounts,
            SaveTrip saveTrip,
            RemoveTrip removeTrip) {
        this.accounts = accounts;
        this.saveTrip = saveTrip;
        this.removeTrip = removeTrip;
    }

    @PostMapping("/{orderId}/trips")
    @ResponseStatus(HttpStatus.CREATED)
    Orders.Detail addTrip(Authentication auth,
            @PathVariable long companyId,
            @PathVariable long orderId,
            @Valid @RequestBody TripInput input) {
        return saveTrip.saveTrip(accounts.actor(auth, false), companyId, orderId, null, input);
    }

    @PutMapping("/{orderId}/trips/{tripId}")
    Orders.Detail editTrip(Authentication auth,
            @PathVariable long companyId,
            @PathVariable long orderId,
            @PathVariable long tripId,
                          @Valid @RequestBody TripInput input) {
        return saveTrip.saveTrip(accounts.actor(auth, false), companyId, orderId, tripId, input);
    }

    @DeleteMapping("/{orderId}/trips/{tripId}")
    Orders.Detail removeTrip(Authentication auth,
            @PathVariable long companyId,
            @PathVariable long orderId,
            @PathVariable long tripId) {
        return removeTrip.removeTrip(accounts.actor(auth, false), companyId, orderId, tripId);
    }

}
