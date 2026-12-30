package kz.logisticonly.document;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import kz.logisticonly.order.Orders;
import org.apache.pdfbox.pdmodel.*;
import org.springframework.web.bind.annotation.*;

import kz.logisticonly.document.TransportDocuments.Input;

final class TransportPdfRenderer {
    static byte[] render(Orders.OrderView order, Orders.Trip trip, Input input, BigDecimal adjustment) throws IOException {
        // Заполняем PDF в памяти и возвращаем готовый файл для скачивания.
        try (var document = new PDDocument(); var output = new ByteArrayOutputStream()) {
            try (var form = new PdfForm(document)) {
                String heading = switch (input.kind()) {
                    case INVOICE -> "Счёт на оплату";
                    case REQUEST -> "Договор-заявка на перевозку груза";
                    case RETURN -> "Возврат поставщику";
                };
                form.title(heading);
                form.line("№ " + input.number().strip() + " от " + day(input.date()) + "    •    Заказ № " + order.id());
                switch (input.kind()) {
                    case INVOICE -> invoice(form, order, input, adjustment);
                    case REQUEST -> request(form, order, trip, input, adjustment);
                    case RETURN -> returnedGoods(form, order, input);
                }
                form.section("Подписи сторон");
                form.line("Отправитель: _____________________    Получатель: _____________________");
            }
            document.save(output);
            return output.toByteArray();
        }
    }

    // Заполняем счёт данными заказчика и суммой к оплате.
    private static void invoice(PdfForm f,
            Orders.OrderView o,
            Input i,
            BigDecimal adjustment) throws IOException {
        f.section("Реквизиты для оплаты");
        f.row("Поставщик", party(i.companyName(), i.companyTaxId()));
        if (!optional(i.companyAddress()).isBlank()) {
            f.row("Адрес поставщика", i.companyAddress());
        }
        f.row("Покупатель", party(o.client(), o.clientTaxId()));
        f.row("Банк, БИК / SWIFT, ИИК", i.bankDetails());
        f.row("Основание", i.basis());
        f.section("Перечень услуг");
        f.row("№ 1 · Транспортная услуга", o.origin() + " → " + o.destination());
        f.row("Количество", "1 услуга");
        f.row("Цена / сумма", money(o.finance().income(), o.finance().currency()));
        f.row("НДС", o.finance().vatIncluded() ? "Ставка указана с НДС" : "Без НДС");
        if (adjustment.signum() != 0) {
            f.row("Доплаты и удержания", money(adjustment, o.finance().currency()));
        }
        f.row("Итого к оплате", money(o.finance().income().add(adjustment), o.finance().currency()));
    }

    // Переносим в заявку маршрут, данные водителя и условия перевозки.
    private static void request(PdfForm f,
            Orders.OrderView o,
            Orders.Trip t,
            Input i,
            BigDecimal adjustment) throws IOException {
        f.section("Стороны и рейс № " + t.id());
        f.row("Заказчик перевозки", party(i.companyName(), i.companyTaxId()));
        if (!optional(i.companyAddress()).isBlank()) {
            f.row("Адрес заказчика", i.companyAddress());
        }
        f.row("Перевозчик", party(t.carrier(), t.carrierTaxId()));
        f.row("Контакт перевозчика", t.carrierPhone());
        var extra = i.requestFields();
        if (extra != null) {
            f.row("Контакты заказчика", extra.customerContact());
            f.section("Погрузка и выгрузка");
            f.row("Адрес погрузки", extra.loadAddress()); f.row("Контакт погрузки", extra.loadContact());
            f.row("Адрес СВХ", extra.customsWarehouse()); f.row("Адрес доставки", extra.unloadingAddress());
            f.row("Контакт выгрузки", extra.unloadContact());
        }
        f.row("Маршрут", t.origin() + " → " + t.destination());
        f.row("Уточнение маршрута", t.routeDetails());
        f.row("Дата погрузки / выгрузки", day(o.loadDate()) + " / " + day(o.deliveryDate()));
        f.row("Груз", o.cargo());
        if (extra != null) {
            f.row("Места, вес, объём и габариты", extra.cargoParameters());
            f.section("Транспорт и водитель");
            f.row("Тип и марка ТС", optional(extra.vehicleType()) + " / " + optional(extra.vehicleMake()));
            f.row("Госномер прицепа", extra.trailerPlate());
            f.row("ИИН водителя", extra.driverTaxId());
            f.row("Срок доставки", extra.deliveryPeriod());
        }
        f.row("Водитель / телефон", t.driver() + (t.driverPhone().isBlank() ? "" : " / " + t.driverPhone()));
        f.row("Госномер ТС", t.vehicle());
        f.row("Ставка перевозчика", money(t.cost(), t.currency()) + (t.vatIncluded() ? " · с НДС" : " · без НДС"));
        if (adjustment.signum() != 0) {
            f.row("Итого с корректировками", money(t.cost().add(adjustment), t.currency()));
        }
        f.row("Основание", i.basis());
        f.row("Реквизиты заказчика", i.bankDetails());
        f.section("Условия перевозки и оплаты");
        if (extra != null) {
            f.row("Форма оплаты", extra.paymentForm());
            f.row("Реквизиты перевозчика", extra.carrierDetails());
        }
        f.line(blank(i.terms()));
    }

    // Заполняем возврат и считаем сумму по количеству и цене.
    private static void returnedGoods(PdfForm f, Orders.OrderView o, Input i) throws IOException {
        f.section("Стороны и основание");
        f.row("Поставщик", party(o.client(), o.clientTaxId()));
        f.row("Покупатель / отправитель", party(i.companyName(), i.companyTaxId()));
        f.row("Основание возврата", i.basis());
        f.section("Возвращаемый товар");
        f.row("№ 1 · Наименование", o.cargo());
        f.row("Количество", i.quantity().stripTrailingZeros().toPlainString().replace('.', ',') + " " + i.unit().strip());
        f.row("Цена за единицу", money(i.unitPrice(), o.finance().currency()));
        f.row("Итого", money(i.quantity().multiply(i.unitPrice()), o.finance().currency()));
    }

    private static String day(LocalDate date) { return date.format(DateTimeFormatter.ofPattern("dd.MM.uuuu")); }
    private static String optional(String value) { return value == null ? "" : value; }
    private static String party(String name, String id) { return name + (id == null || id.isBlank() ? "" : " · ИИН/БИН/ИНН: " + id); }
    private static String money(BigDecimal amount, Orders.Currency currency) {
        return amount.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString().replace('.', ',') + " " + currency.name();
    }
    static String blank(String value) { return value == null || value.isBlank() ? "________________________" : value.strip(); }
}
