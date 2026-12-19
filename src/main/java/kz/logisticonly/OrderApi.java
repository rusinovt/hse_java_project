package kz.logisticonly;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/companies/{companyId}/orders")
class OrderApi {
    record OrderInput(@NotBlank @Size(max = 150) String client,
                      @NotBlank @Size(max = 150) String origin, @NotBlank @Size(max = 150) String destination,
                      @NotBlank @Size(max = 250) String cargo, @NotNull LocalDate loadDate, @NotNull LocalDate deliveryDate,
                      @DecimalMin("0") @Digits(integer = 13, fraction = 2) BigDecimal income, Orders.Currency currency, Boolean vatIncluded,
                      Long clientId, Boolean domestic,
                      @DecimalMin("0") @DecimalMax("100") @Digits(integer = 3, fraction = 4) BigDecimal vatPercent) {}
    record TripInput(@NotBlank @Size(max = 150) String origin, @NotBlank @Size(max = 150) String destination,
                     @NotBlank @Size(max = 150) String carrier, @NotBlank @Size(max = 150) String driver,
                     @NotBlank @Size(max = 40) String vehicle, @DecimalMin("0") @Digits(integer = 13, fraction = 2) BigDecimal cost,
                     Orders.Currency currency, Boolean vatIncluded, @Size(max = 500) String routeDetails,
                     @Size(max = 40) String carrierPhone, @Size(max = 40) String driverPhone, Long carrierId) {}
    record StatusInput(@NotNull Orders.Status status, @Size(max = 250) String reason) {}
    record ReplacementInput(@NotBlank @Size(max = 250) String reason) {}
    record TrackingInput(LocalDate documentsReceived, LocalDate documentsSent, LocalDate carrierDueDate, LocalDate customerDueDate,
                         @Min(0) @Max(365) Integer carrierBankDays, @Min(0) @Max(365) Integer customerBankDays,
                         boolean carrierPaid, boolean customerPaid) {}
    record PaymentPlanInput(@Positive Long payerId, @Size(max = 42) String carrierAccount, @Size(max = 11) String carrierSwift,
                            @DecimalMin("0") @Digits(integer = 13, fraction = 2) BigDecimal paymentPlanKzt,
                            @DecimalMin("0") @Digits(integer = 13, fraction = 2) BigDecimal customerPlanKzt) {}
    record FinanceInput(@NotNull Orders.Currency fromCurrency, @NotNull Orders.Currency toCurrency,
                        @DecimalMin(value = "0", inclusive = false) @Digits(integer = 10, fraction = 10) BigDecimal exchangeRate,
                        @Size(max = 150) String exchangeSource, LocalDateTime exchangeRecordedAt,
                        @DecimalMin("0") @DecimalMax("100") @Digits(integer = 3, fraction = 4) BigDecimal vatPercent,
                        @DecimalMin("0") @DecimalMax("100") @Digits(integer = 3, fraction = 4) BigDecimal incomeTaxPercent,
                        @Size(max = 500) String financeNote, Boolean domestic) {}

    private final Orders orders;
    private final Accounts accounts;

    OrderApi(Orders orders, Accounts accounts) {
        this.orders = orders;
        this.accounts = accounts;
    }

    @GetMapping
    List<Orders.OrderView> list(Authentication auth, @PathVariable long companyId) {
        return orders.list(accounts.actor(auth, false), companyId);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Orders.Detail create(Authentication auth, @PathVariable long companyId, @Valid @RequestBody OrderInput input) {
        return orders.save(accounts.actor(auth, false), companyId, null, input);
    }

    @GetMapping("/{orderId}")
    Orders.Detail detail(Authentication auth, @PathVariable long companyId, @PathVariable long orderId) {
        return orders.detail(accounts.actor(auth, false), companyId, orderId);
    }

    @GetMapping("/{orderId}/signed-pdf")
    org.springframework.http.ResponseEntity<byte[]> signedPdf(Authentication auth, @PathVariable long companyId, @PathVariable long orderId) {
        return org.springframework.http.ResponseEntity.ok()
                .header("Content-Disposition", "attachment; filename=signed-order-" + orderId + ".pdf")
                .cacheControl(org.springframework.http.CacheControl.noStore())
                .contentType(org.springframework.http.MediaType.APPLICATION_PDF)
                .body(orders.signedPdf(accounts.actor(auth, false), companyId, orderId));
    }

    @PutMapping("/{orderId}")
    Orders.Detail edit(Authentication auth, @PathVariable long companyId, @PathVariable long orderId, @Valid @RequestBody OrderInput input) {
        return orders.save(accounts.actor(auth, false), companyId, orderId, input);
    }

    @PostMapping("/{orderId}/trips")
    @ResponseStatus(HttpStatus.CREATED)
    Orders.Detail addTrip(Authentication auth, @PathVariable long companyId, @PathVariable long orderId, @Valid @RequestBody TripInput input) {
        return orders.saveTrip(accounts.actor(auth, false), companyId, orderId, null, input);
    }

    @PutMapping("/{orderId}/trips/{tripId}")
    Orders.Detail editTrip(Authentication auth, @PathVariable long companyId, @PathVariable long orderId, @PathVariable long tripId,
                          @Valid @RequestBody TripInput input) {
        return orders.saveTrip(accounts.actor(auth, false), companyId, orderId, tripId, input);
    }

    @DeleteMapping("/{orderId}/trips/{tripId}")
    Orders.Detail removeTrip(Authentication auth, @PathVariable long companyId, @PathVariable long orderId, @PathVariable long tripId) {
        return orders.removeTrip(accounts.actor(auth, false), companyId, orderId, tripId);
    }

    @PutMapping("/{orderId}/trips/{tripId}/tracking")
    Orders.Detail tracking(Authentication auth, @PathVariable long companyId, @PathVariable long orderId, @PathVariable long tripId,
                           @Valid @RequestBody TrackingInput input) {
        return orders.saveTracking(accounts.actor(auth, false), companyId, orderId, tripId, input);
    }

    @PutMapping("/{orderId}/trips/{tripId}/payment-plan")
    Orders.Detail paymentPlan(Authentication auth, @PathVariable long companyId, @PathVariable long orderId, @PathVariable long tripId,
                              @Valid @RequestBody PaymentPlanInput input) {
        return orders.savePaymentPlan(accounts.actor(auth, false), companyId, orderId, tripId, input);
    }

    @PutMapping("/{orderId}/trips/{tripId}/finance")
    Orders.Detail finance(Authentication auth, @PathVariable long companyId, @PathVariable long orderId, @PathVariable long tripId,
                          @Valid @RequestBody FinanceInput input) {
        return orders.saveTripFinance(accounts.actor(auth, false), companyId, orderId, tripId, input);
    }

    @PatchMapping("/{orderId}/status")
    Orders.Detail status(Authentication auth, @PathVariable long companyId, @PathVariable long orderId, @Valid @RequestBody StatusInput input) {
        return orders.changeStatus(accounts.actor(auth, false), companyId, orderId, input);
    }

    @PostMapping("/{orderId}/cancellation/confirm")
    Orders.Detail confirmCancellation(Authentication auth, @PathVariable long companyId, @PathVariable long orderId) {
        return orders.cancellation(accounts.actor(auth, false), companyId, orderId, true);
    }

    @DeleteMapping("/{orderId}/cancellation")
    Orders.Detail undoCancellation(Authentication auth, @PathVariable long companyId, @PathVariable long orderId) {
        return orders.cancellation(accounts.actor(auth, false), companyId, orderId, false);
    }

    @PostMapping("/{orderId}/replacement")
    @ResponseStatus(HttpStatus.CREATED)
    Orders.Detail replacement(Authentication auth, @PathVariable long companyId, @PathVariable long orderId, @Valid @RequestBody ReplacementInput input) {
        return orders.replacement(accounts.actor(auth, false), companyId, orderId, input.reason());
    }
}
