package kz.logisticonly.finance;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import kz.logisticonly.account.Accounts;
import kz.logisticonly.common.ApiException;
import kz.logisticonly.order.Orders;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/companies/{companyId}/orders/{orderId}/trips/{tripId}/settlement")
public class Settlements {
    public enum Direction { CUSTOMER, CARRIER }
    public enum Category { DOWNTIME, PENALTY, OTHER }
    public record Adjustment(long id,
            Category category,
            BigDecimal customerAmount,
            BigDecimal carrierAmount,
            String explanation) {}
    public record AdjustmentInput(@NotNull Category category,
            @NotNull @Digits(integer=13, fraction=2) BigDecimal customerAmount,
                           @NotNull @Digits(integer=13, fraction=2) BigDecimal carrierAmount, @NotBlank @Size(max=300) String explanation) {}
    public record Payment(long id, Direction direction, BigDecimal amountKzt) {}
    public record PaymentInput(@NotNull Direction direction, @NotNull @DecimalMin(value="0", inclusive=false) @Digits(integer=13, fraction=2) BigDecimal amount,
                        @NotNull Orders.Currency currency, LocalDate paidOn,
                        @DecimalMin(value="0", inclusive=false) @Digits(integer=10, fraction=10) BigDecimal kztPerUnit) {}
    public record Balance(BigDecimal total,
            BigDecimal paid,
            BigDecimal remaining,
            BigDecimal percent) {}
    public record Profit(BigDecimal income,
            BigDecimal expense,
            BigDecimal vat,
            BigDecimal incomeTax,
            BigDecimal net,
            Orders.Currency currency) {}
    public record Summary(List<Adjustment> adjustments,
            List<Payment> payments,
            Balance customer,
            Balance carrier,
            Profit profit,
            String profitPending) {}

    private final Accounts accounts;
    private final Orders orders;
    private final FinanceRepository data;

    Settlements(Accounts accounts, Orders orders, FinanceRepository data) { this.accounts = accounts; this.orders = orders; this.data = data; }

    // Собираем доплаты и платежи по рейсу, чтобы показать прибыль и остатки.
    @GetMapping
    @Transactional(readOnly = true)
    public Summary summary(Authentication auth,
            @PathVariable long companyId,
            @PathVariable long orderId,
            @PathVariable long tripId) {
        var detail = orders.detail(accounts.actor(auth, false), companyId, orderId);
        if (detail.order().finance() == null) {
            throw ApiException.denied();
        }
        var trip = detail.trips().stream().filter(t -> t.id() == tripId).findFirst().orElseThrow(ApiException::missing);
        var settings = detail.tripFinance().stream().filter(t -> t.tripId() == tripId).findFirst().orElseThrow(ApiException::missing);
        var plans = detail.tracking().stream().filter(t -> t.tripId() == tripId).findFirst().orElseThrow(ApiException::missing);
        var adjustments = data.listAdjustments(tripId);
        var payments = data.listPayments(tripId);
        var orderFinance = detail.order().finance();
        var customerExtras = adjustments.stream().map(Adjustment::customerAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        var carrierExtras = adjustments.stream().map(Adjustment::carrierAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        var income = orderFinance.income().add(customerExtras);
        var cost = trip.cost().add(carrierExtras);
        boolean single = detail.trips().size() == 1;
        BigDecimal customerKzt = plans.customerPlanKzt() != null ? plans.customerPlanKzt() : single && orderFinance.currency() == Orders.Currency.KZT ? income : null;
        BigDecimal carrierKzt = plans.paymentPlanKzt() != null ? plans.paymentPlanKzt() : trip.currency() == Orders.Currency.KZT ? cost : null;
        var expense = trip.currency() == orderFinance.currency() ? cost : settings.exchangeLocked() && settings.exchangeFrom() == trip.currency()
                && settings.exchangeTo() == orderFinance.currency() ? cost.multiply(settings.exchangeRate()) : null;
        String pending = !single ? "Доход распределяется по отдельным заказам. Для старого заказа с несколькими рейсами итог по рейсу не вычисляется."
                : expense == null ? "Зафиксируйте курс в валюту заказа" : settings.domestic() == null || settings.incomeTaxPercent() == null
                || (settings.domestic() && orderFinance.vatIncluded() && settings.vatPercent() == null) ? "Заполните тип перевозки и применимые налоговые ставки" : null;
        Profit profit = pending == null ? profit(income, expense, Boolean.TRUE.equals(settings.domestic()), orderFinance.vatIncluded(),
                trip.vatIncluded(), settings.vatPercent(), settings.incomeTaxPercent(), orderFinance.currency()) : null;
        return new Summary(adjustments, payments, balance(customerKzt, payments, Direction.CUSTOMER), balance(carrierKzt, payments, Direction.CARRIER), profit, pending);
    }

    // Вычитаем НДС и считаем КПН только с положительной прибыли.
    public static Profit profit(BigDecimal income,
            BigDecimal expense,
            boolean domestic,
            boolean customerVat,
            boolean carrierVat,
                         BigDecimal vatRate, BigDecimal taxRate, Orders.Currency currency) {
        var settledExpense = cents(expense);
        var vatBase = carrierVat ? income.subtract(settledExpense).max(BigDecimal.ZERO) : income.max(BigDecimal.ZERO);
        var vat = domestic && customerVat ? vatBase.multiply(vatRate).divide(BigDecimal.valueOf(100).add(vatRate), 2, RoundingMode.HALF_UP) : BigDecimal.ZERO;
        var beforeTax = income.subtract(settledExpense).subtract(vat);
        var tax = cents(beforeTax.max(BigDecimal.ZERO).multiply(taxRate).movePointLeft(2));
        return new Profit(income, settledExpense, vat, tax, cents(beforeTax.subtract(tax)), currency);
    }

    private static BigDecimal cents(BigDecimal value) { return value.setScale(2, RoundingMode.HALF_UP); }

    private static Balance balance(BigDecimal total, List<Payment> payments, Direction direction) {
        BigDecimal paid = payments.stream().filter(p -> p.direction() == direction).map(Payment::amountKzt).reduce(BigDecimal.ZERO, BigDecimal::add);
        return new Balance(total, paid, total == null ? null : total.subtract(paid), total == null || total.signum() <= 0 ? null
                : paid.movePointRight(2).divide(total, 2, RoundingMode.HALF_UP));
    }

    @PostMapping("/adjustments")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public void adjust(Authentication auth,
            @PathVariable long companyId,
            @PathVariable long orderId,
            @PathVariable long tripId,
                @Valid @RequestBody AdjustmentInput input) {
        var actor = accounts.actor(auth, false);
        var order = orders.financeWrite(actor, companyId, orderId, tripId);
        if (order.documentsIssued()) {
            throw ApiException.conflict("Для изменения суммы выпущенного заказа создайте замену");
        }
        if (input.customerAmount().signum() == 0 && input.carrierAmount().signum() == 0) {
            throw ApiException.invalid("Укажите сумму хотя бы для одной стороны");
        }
        data.insertAdjustment(tripId, input.category().name(), input.customerAmount(), input.carrierAmount(), input.explanation().strip());
        orders.addEvent(actor, companyId, orderId, "FINANCE", "Добавлена корректировка рейса №" + tripId);
    }

    // Пересчитываем платёж в тенге и сохраняем полученную сумму.
    @PostMapping("/payments")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public void pay(Authentication auth,
            @PathVariable long companyId,
            @PathVariable long orderId,
            @PathVariable long tripId,
             @Valid @RequestBody PaymentInput input) {
        var actor = accounts.actor(auth, false);
        orders.financeWrite(actor, companyId, orderId, tripId);
        if (input.currency() != Orders.Currency.KZT && (input.paidOn() == null || input.kztPerUnit() == null)) {
            throw ApiException.invalid("Укажите день оплаты и курс в тенге на этот день");
        }
        var amount = cents(input.currency() == Orders.Currency.KZT ? input.amount() : input.amount().multiply(input.kztPerUnit()));
        if (amount.signum() <= 0 || amount.precision() > 15) {
            throw ApiException.invalid("Сумма платежа в тенге выходит за допустимые пределы");
        }
        data.insertPayment(tripId, input.direction().name(), amount);
        orders.addEvent(actor, companyId, orderId, "FINANCE", "Учтён платёж по рейсу №" + tripId + ": " + amount.toPlainString() + " KZT");
    }
}
