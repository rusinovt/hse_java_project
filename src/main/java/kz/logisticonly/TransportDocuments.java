package kz.logisticonly;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import org.apache.pdfbox.pdmodel.*;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/companies/{companyId}/orders/{orderId}/documents")
class TransportDocuments {
    enum Kind { INVOICE, REQUEST, RETURN }
    record RequestFields(@Size(max=150) String customerContact, @Size(max=300) String loadAddress, @Size(max=150) String loadContact,
                         @Size(max=300) String unloadingAddress, @Size(max=150) String unloadContact, @Size(max=300) String customsWarehouse,
                         @Size(max=150) String cargoParameters, @Size(max=80) String vehicleType, @Size(max=80) String vehicleMake,
                         @Size(max=40) String trailerPlate, @Size(max=24) String driverTaxId, @Size(max=50) String deliveryPeriod,
                         @Size(max=100) String paymentForm, @Size(max=500) String carrierDetails) {}
    record Input(@NotNull Kind kind, @NotBlank @Size(max = 60) String number, @NotNull LocalDate date, Long tripId,
                 @NotBlank @Size(max = 150) String companyName, @Size(max = 24) String companyTaxId, @Size(max = 300) String companyAddress,
                 @Size(max = 500) String bankDetails, @Size(max = 250) String basis, @Size(max = 3500) String terms,
                 @DecimalMin("0.01") @Digits(integer = 10, fraction = 3) BigDecimal quantity,
                 @Size(max = 24) String unit, @DecimalMin("0") @Digits(integer = 13, fraction = 2) BigDecimal unitPrice,
                 @Valid RequestFields requestFields, @Valid WordDocuments.Fields wordFields) {}

    private final Accounts accounts;
    private final Orders orders;

    TransportDocuments(Accounts accounts, Orders orders) { this.accounts = accounts; this.orders = orders; }

    @PostMapping
    @Transactional(rollbackFor = IOException.class)
    ResponseEntity<byte[]> export(Authentication auth, @PathVariable long companyId, @PathVariable long orderId,
                                  @Valid @RequestBody Input input) throws IOException {
        var actor = accounts.actor(auth, false);
        var detail = orders.documentsForIssue(actor, companyId, orderId);
        Orders.Trip trip = null;
        if (input.kind() == Kind.REQUEST) {
            if (input.tripId() == null) throw ApiException.invalid("Выберите рейс для заявки");
            trip = detail.trips().stream().filter(item -> item.id() == input.tripId()).findFirst().orElseThrow(ApiException::missing);
        }
        if (input.kind() == Kind.RETURN && (input.quantity() == null || input.unitPrice() == null || input.unit() == null || input.unit().isBlank())) {
            throw ApiException.invalid("Укажите количество, единицу измерения и цену возврата");
        }
        byte[] content = render(detail.order(), trip, input, orders.documentAdjustment(companyId, orderId, trip == null ? null : trip.id()));
        orders.recordIssue(actor, companyId, orderId, input.kind().name() + " №" + input.number().strip());
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF).cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(input.kind().name().toLowerCase(java.util.Locale.ROOT) + "-" + orderId + ".pdf").build().toString())
                .body(content);
    }

    static byte[] render(Orders.OrderView order, Orders.Trip trip, Input input, BigDecimal adjustment) throws IOException {
        try (var document = new PDDocument(); var output = new ByteArrayOutputStream()) {
            try (var form = new Form(document)) {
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

    private static void invoice(Form f, Orders.OrderView o, Input i, BigDecimal adjustment) throws IOException {
        f.section("Реквизиты для оплаты");
        f.row("Поставщик", party(i.companyName(), i.companyTaxId()));
        if (!optional(i.companyAddress()).isBlank()) f.row("Адрес поставщика", i.companyAddress());
        f.row("Покупатель", party(o.client(), o.clientTaxId()));
        f.row("Банк, БИК / SWIFT, ИИК", i.bankDetails());
        f.row("Основание", i.basis());
        f.section("Перечень услуг");
        f.row("№ 1 · Транспортная услуга", o.origin() + " → " + o.destination());
        f.row("Количество", "1 услуга");
        f.row("Цена / сумма", money(o.finance().income(), o.finance().currency()));
        f.row("НДС", o.finance().vatIncluded() ? "Ставка указана с НДС" : "Без НДС");
        if (adjustment.signum() != 0) f.row("Доплаты и удержания", money(adjustment, o.finance().currency()));
        f.row("Итого к оплате", money(o.finance().income().add(adjustment), o.finance().currency()));
    }

    private static void request(Form f, Orders.OrderView o, Orders.Trip t, Input i, BigDecimal adjustment) throws IOException {
        f.section("Стороны и рейс № " + t.id());
        f.row("Заказчик перевозки", party(i.companyName(), i.companyTaxId()));
        if (!optional(i.companyAddress()).isBlank()) f.row("Адрес заказчика", i.companyAddress());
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
        if (adjustment.signum() != 0) f.row("Итого с корректировками", money(t.cost().add(adjustment), t.currency()));
        f.row("Основание", i.basis());
        f.row("Реквизиты заказчика", i.bankDetails());
        f.section("Условия перевозки и оплаты");
        if (extra != null) {
            f.row("Форма оплаты", extra.paymentForm());
            f.row("Реквизиты перевозчика", extra.carrierDetails());
        }
        f.line(blank(i.terms()));
    }

    private static void returnedGoods(Form f, Orders.OrderView o, Input i) throws IOException {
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
    private static String blank(String value) { return value == null || value.isBlank() ? "________________________" : value.strip(); }

    private static final class Form implements AutoCloseable {
        private final PDDocument document;
        private final PDType0Font font;
        private PDPageContentStream stream;
        private float y;

        Form(PDDocument document) throws IOException {
            this.document = document;
            Path file = List.of(Path.of("/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf"),
                            Path.of(System.getenv().getOrDefault("WINDIR", "C:/Windows"), "Fonts", "arial.ttf"))
                    .stream().filter(Files::isRegularFile).findFirst().orElseThrow(() -> new IOException("Не найден шрифт для PDF"));
            font = PDType0Font.load(document, file.toFile());
            nextPage();
        }

        void nextPage() throws IOException {
            if (stream != null) stream.close();
            var page = new PDPage(PDRectangle.A4);
            document.addPage(page);
            stream = new PDPageContentStream(document, page);
            y = page.getMediaBox().getHeight() - 47;
        }

        void title(String value) throws IOException { write(value, 38, 17); y -= 13; }
        void section(String value) throws IOException {
            if (y < 82) nextPage();
            y -= 12;
            write(value, 38, 12);
            stream.moveTo(38, y + 3);
            stream.lineTo(557, y + 3);
            stream.stroke();
            y -= 6;
        }

        void row(String name, String value) throws IOException {
            var labels = lines(name, 164);
            var contents = lines(blank(value), 335);
            int rows = Math.max(labels.size(), contents.size());
            if (y - rows * 14 < 49 && rows < 45) nextPage();
            for (int i = 0; i < rows; i++) {
                if (y < 51) nextPage();
                float top = y + 11;
                if (i < labels.size()) put(labels.get(i), 43, 10);
                if (i < contents.size()) put(contents.get(i), 217, 10);
                stream.moveTo(38, top); stream.lineTo(38, top - 14);
                stream.moveTo(211, top); stream.lineTo(211, top - 14);
                stream.moveTo(557, top); stream.lineTo(557, top - 14);
                if (i == 0) { stream.moveTo(38, top); stream.lineTo(557, top); }
                if (i == rows - 1) { stream.moveTo(38, top - 14); stream.lineTo(557, top - 14); }
                stream.stroke();
                y -= 14;
            }
        }
        void line(String value) throws IOException { printLines(value); }

        private void printLines(String value) throws IOException {
            for (String line : lines(value, 518)) write(line, 38, 10);
            y -= 4;
        }

        private List<String> lines(String value, int limit) throws IOException {
            var lines = new java.util.ArrayList<String>();
            for (String paragraph : value.replace("\r", "").split("\n", -1)) {
                var part = new StringBuilder();
                for (String raw : paragraph.replace('\t', ' ').split("(?<= )")) {
                    String word = supported(raw);
                    if (width(part + word) > limit && !part.isEmpty()) { lines.add(part.toString()); part.setLength(0); }
                    for (int c : word.codePoints().toArray()) {
                        var next = new String(Character.toChars(c));
                        if (width(part + next) > limit) { lines.add(part.toString()); part.setLength(0); }
                        part.append(next);
                    }
                }
                lines.add(part.toString());
            }
            return lines;
        }

        private float width(String value) throws IOException { return font.getStringWidth(value) / 100; }

        private String supported(String value) throws IOException {
            var result = new StringBuilder();
            for (int c : value.codePoints().toArray()) {
                String character = new String(Character.toChars(c));
                try { font.getStringWidth(character); result.append(character); }
                catch (IllegalArgumentException missing) { result.append('?'); }
            }
            return result.toString();
        }

        private void write(String value, int x, int size) throws IOException {
            if (y < 46) nextPage();
            put(value, x, size);
            y -= size + 8;
        }

        private void put(String value, int x, int size) throws IOException {
            stream.beginText();
            stream.setFont(font, size);
            stream.newLineAtOffset(x, y);
            stream.showText(supported(value));
            stream.endText();
        }

        @Override public void close() throws IOException { if (stream != null) stream.close(); }
    }
}
