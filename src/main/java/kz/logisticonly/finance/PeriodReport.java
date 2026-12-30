package kz.logisticonly.finance;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import kz.logisticonly.order.Orders;
import org.apache.poi.ss.usermodel.*;

import static kz.logisticonly.finance.FinanceRegister.*;
@org.springframework.stereotype.Service
class PeriodReport {
    private final FinanceRepository data;

    PeriodReport(FinanceRepository data) {
        this.data = data;
    }

    List<PeriodRow> calculate(long companyId, LocalDate from, LocalDate to) {
        var totals = new java.util.LinkedHashMap<Bucket, PeriodRow>();
        for (var row : data.selectPeriodTrips(companyId, from.atStartOfDay(), to.plusDays(1).atStartOfDay())) {
            var trip = calculateTrip(row);
            var key = trip.bucket();
            var previous = totals.getOrDefault(key, new PeriodRow(key.name(), key.currency(), 0, 0, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO));
            totals.put(key, new PeriodRow(key.name(), key.currency(), previous.trips() + 1, previous.calculated() + (trip.net() == null ? 0 : 1),
                    previous.net().add(trip.net() == null ? BigDecimal.ZERO : trip.net()), previous.carrierPaidKzt().add(trip.carrierPaid()),
                    previous.customerPaidKzt().add(trip.customerPaid())));
        }
        return List.copyOf(totals.values());
    }

    private Result calculateTrip(FinanceRepository.PeriodTrip trip) {
        var currency = Orders.Currency.valueOf(trip.orderCurrency());
        var tripCurrency = trip.tripCurrency();
        var cost = trip.cost().add(trip.carrierExtra());
        var exchange = trip.exchangeRate();
        if (!currency.name().equals(tripCurrency)) {
            cost = exchange != null && trip.exchangeLocked() && tripCurrency.equals(trip.exchangeFrom())
                    && currency.name().equals(trip.exchangeTo()) ? cost.multiply(exchange) : null;
        }
        var domestic = trip.domestic();
        var vat = trip.vatPercent();
        var tax = trip.incomeTaxPercent();
        var customerVat = trip.customerVat();
        BigDecimal net = null;
        if (trip.tripCount() == 1 && cost != null && domestic != null && tax != null && (!domestic || !customerVat || vat != null)) {
            net = Settlements.profit(trip.income().add(trip.customerExtra()), cost, domestic,
                    customerVat, trip.carrierVat(), vat, tax, currency).net();
        }
        return new Result(new Bucket(trip.actorId(), trip.name(), currency), net,
                trip.carrierPaidKzt(), trip.customerPaidKzt());
    }

    private record Bucket(long actorId, String name, Orders.Currency currency) {}

    private record Result(Bucket bucket, BigDecimal net, BigDecimal carrierPaid, BigDecimal customerPaid) {}
}
