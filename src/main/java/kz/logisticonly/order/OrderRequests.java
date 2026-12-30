package kz.logisticonly.order;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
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
import org.springframework.web.bind.annotation.*;

public final class OrderRequests {
    private OrderRequests() {}

    public record OrderInput(@NotBlank @Size(max = 150) String client,
                      @NotBlank @Size(max = 150) String origin, @NotBlank @Size(max = 150) String destination,
                      @NotBlank @Size(max = 250) String cargo, @NotNull LocalDate loadDate, @NotNull LocalDate deliveryDate,
                      @DecimalMin("0") @Digits(integer = 13, fraction = 2) BigDecimal income, Orders.Currency currency, Boolean vatIncluded,
                      @Positive Long clientId, Boolean domestic,
                      @DecimalMin("0") @DecimalMax("100") @Digits(integer = 3, fraction = 4) BigDecimal vatPercent) {}
    public record TripInput(@NotBlank @Size(max = 150) String origin,
            @NotBlank @Size(max = 150) String destination,
                     @NotBlank @Size(max = 150) String carrier, @NotBlank @Size(max = 150) String driver,
                     @NotBlank @Size(max = 40) String vehicle, @DecimalMin("0") @Digits(integer = 13, fraction = 2) BigDecimal cost,
                     Orders.Currency currency, Boolean vatIncluded, @Size(max = 500) String routeDetails,
                     @Size(max = 40) String carrierPhone, @Size(max = 40) String driverPhone, @Positive Long carrierId) {}
    public record StatusInput(@NotNull Orders.Status status, @Size(max = 250) String reason) {}
    public record ReplacementInput(@NotBlank @Size(max = 250) String reason) {}
    public record TrackingInput(LocalDate documentsReceived,
            LocalDate documentsSent,
            LocalDate carrierDueDate,
            LocalDate customerDueDate,
                         @Min(0) @Max(365) Integer carrierBankDays, @Min(0) @Max(365) Integer customerBankDays,
                         boolean carrierPaid, boolean customerPaid) {}
    public record PaymentPlanInput(@Positive Long payerId,
            @Size(max = 42) String carrierAccount,
            @Size(max = 11) String carrierSwift,
                            @DecimalMin("0") @Digits(integer = 13, fraction = 2) BigDecimal paymentPlanKzt,
                            @DecimalMin("0") @Digits(integer = 13, fraction = 2) BigDecimal customerPlanKzt) {}
    public record FinanceInput(@NotNull Orders.Currency fromCurrency,
            @NotNull Orders.Currency toCurrency,
                        @DecimalMin(value = "0", inclusive = false) @Digits(integer = 10, fraction = 10) BigDecimal exchangeRate,
                        @Size(max = 150) String exchangeSource, LocalDateTime exchangeRecordedAt,
                        @DecimalMin("0") @DecimalMax("100") @Digits(integer = 3, fraction = 4) BigDecimal vatPercent,
                        @DecimalMin("0") @DecimalMax("100") @Digits(integer = 3, fraction = 4) BigDecimal incomeTaxPercent,
                        @Size(max = 500) String financeNote, Boolean domestic) {}

}
