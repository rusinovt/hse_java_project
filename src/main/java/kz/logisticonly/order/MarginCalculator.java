package kz.logisticonly.order;

import java.math.BigDecimal;
import java.math.RoundingMode;

import static kz.logisticonly.order.Orders.*;
final class MarginCalculator {
    static Finance finance(Order order, BigDecimal expenses) {
        // Считаем ставку без НДС, расходы и маржу по всем рейсам заказа.
        BigDecimal income = order.income();
        if (Boolean.TRUE.equals(order.domestic()) && order.vatIncluded() && order.vatPercent() != null) {
            income = income.divide(BigDecimal.ONE.add(order.vatPercent().movePointLeft(2)), 2, RoundingMode.HALF_UP);
        }
        if (expenses == null) {
            return new Finance(order.income(), null, null, null, order.currency(), order.vatIncluded(), income);
        }
        BigDecimal margin = income.subtract(expenses);
        BigDecimal percent = income.signum() == 0 ? null : margin.movePointRight(2).divide(income, 2, RoundingMode.HALF_UP);
        return new Finance(order.income(), expenses, margin, percent, order.currency(), order.vatIncluded(), income);
    }

}
