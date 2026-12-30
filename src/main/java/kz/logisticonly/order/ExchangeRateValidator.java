package kz.logisticonly.order;

import kz.logisticonly.common.ApiException;

final class ExchangeRateValidator {
    private ExchangeRateValidator() {}

    static void validate(Orders.Order order, Orders.Trip trip, OrderRequests.FinanceInput input) {
        if (input.fromCurrency() != trip.currency() || input.toCurrency() != order.currency()) {
            throw ApiException.conflict("Валюты изменились. Откройте настройки рейса заново");
        }
        if (trip.currency() == order.currency() && input.exchangeRate() != null) {
            throw ApiException.invalid("Для одинаковых валют курс не нужен");
        }
        if (input.exchangeRate() == null && (input.exchangeRecordedAt() != null || !Orders.optional(input.exchangeSource()).isEmpty())) {
            throw ApiException.invalid("Укажите курс или очистите дату и источник курса");
        }
        if (input.exchangeRecordedAt() != null) {
            var date = input.exchangeRecordedAt().toLocalDate();
            Orders.validateDates(date, date);
        }
    }
}
