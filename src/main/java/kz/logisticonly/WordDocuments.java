package kz.logisticonly;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.poi.xwpf.usermodel.IBody;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/companies/{companyId}/orders/{orderId}/documents/word")
class WordDocuments {
    private static final String DOCX = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
    private static final Pattern FIELD = Pattern.compile("\\{\\{([^{}]+)}}");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.uuuu");

    record Fields(@Size(max = 1000) String paymentNotice, @Size(max = 300) String buyerAddress,
                  @Size(max = 150) String beneficiaryBank, @Size(max = 42) String iban, @Size(max = 11) String bic,
                  @Size(max = 3) String kbe, @Size(max = 4) String knp, @Size(max = 150) String signer,
                  @Size(max = 250) String item, @Size(max = 40) String vatAmount, @Size(max = 250) String amountWords,
                  @Size(max = 150) String customerEmail, @Size(max = 40) String loadPhone, @Size(max = 40) String unloadPhone,
                  @Size(max = 40) String cargoPlaces, @Size(max = 40) String cargoWeight, @Size(max = 40) String cargoVolume,
                  @Size(max = 1000) String paymentTerms, @Size(max = 3500) String extraTerms,
                  @Size(max = 3500) String duties, @Size(max = 3500) String liability,
                  @Size(max = 3500) String settlementTerms, @Size(max = 3500) String otherTerms,
                  @Size(max = 150) String carrierSigner, @Size(max = 150) String customerSigner) {}

    private final Accounts accounts;
    private final Orders orders;

    WordDocuments(Accounts accounts, Orders orders) {
        this.accounts = accounts;
        this.orders = orders;
    }

    @PostMapping
    @Transactional(readOnly = true)
    ResponseEntity<byte[]> download(Authentication auth, @PathVariable long companyId, @PathVariable long orderId,
                                    @Valid @RequestBody TransportDocuments.Input input) throws IOException {
        var detail = orders.documentsForExport(accounts.actor(auth, false), companyId, orderId, false);
        var order = detail.order();
        var fields = input.wordFields();
        var values = new HashMap<String, String>();
        values.put("номер", input.number());
        values.put("дата", day(input.date()));
        values.put("сумма_прописью", fields == null ? "" : fields.amountWords());
        switch (input.kind()) {
            case INVOICE -> {
                var finance = order.finance();
                var total = finance.income().add(orders.documentAdjustment(companyId, orderId, null));
                values.put("поставщик", input.companyName());
                values.put("бин_поставщика", input.companyTaxId());
                values.put("адрес_поставщика", input.companyAddress());
                values.put("покупатель", order.client());
                values.put("бин_покупателя", order.clientTaxId());
                values.put("договор", input.basis());
                values.put("услуга", or(fields == null ? null : fields.item(), "Транспортные услуги " + order.origin() + " — " + order.destination()));
                String vat = !finance.vatIncluded() || Boolean.FALSE.equals(order.domestic()) ? amount(BigDecimal.ZERO)
                        : order.vatPercent() == null ? "" : amount(finance.income().subtract(finance.incomeWithoutVat()));
                totals(values, BigDecimal.ONE, "усл.", total, finance.currency(), vat);
                if (fields != null) {
                    values.put("примечание_к_оплате", fields.paymentNotice());
                    values.put("адрес_покупателя", fields.buyerAddress());
                    values.put("банк", or(fields.beneficiaryBank(), input.bankDetails()));
                    values.put("иик", fields.iban());
                    values.put("бик", fields.bic());
                    values.put("кбе", fields.kbe());
                    values.put("кнп", fields.knp());
                    values.put("фио_исполнителя", fields.signer());
                } else {
                    values.put("банк", input.bankDetails());
                }
            }
            case REQUEST -> {
                if (input.tripId() == null) throw ApiException.invalid("Выберите рейс для заявки");
                var trip = detail.trips().stream().filter(item -> item.id() == input.tripId()).findFirst().orElseThrow(ApiException::missing);
                request(values, order, trip, input, orders.documentAdjustment(companyId, orderId, trip.id()));
            }
            case RETURN -> {
                if (input.quantity() == null || input.unitPrice() == null || input.unit() == null || input.unit().isBlank()) {
                    throw ApiException.invalid("Укажите количество, единицу измерения и цену возврата");
                }
                values.put("поставщик", party(order.client(), order.clientTaxId()));
                values.put("покупатель", party(input.companyName(), input.companyTaxId()));
                values.put("основание", input.basis());
                values.put("товар", or(fields == null ? null : fields.item(), order.cargo()));
                totals(values, input.quantity(), input.unit(), input.unitPrice(), order.finance().currency(), fields == null ? "" : fields.vatAmount());
            }
        }
        String kind = input.kind().name().toLowerCase(Locale.ROOT);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(DOCX)).cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(kind + "-" + orderId + ".docx").build().toString())
                .body(fill(kind, values));
    }

    private static void request(Map<String, String> values, Orders.OrderView order, Orders.Trip trip,
                                TransportDocuments.Input input, BigDecimal adjustment) {
        var fields = input.wordFields();
        var details = input.requestFields();
        values.put("заказчик", input.companyName());
        values.put("перевозчик", trip.carrier());
        values.put("дата_подачи", day(input.date()));
        values.put("дата_погрузки", day(order.loadDate()));
        values.put("адрес_погрузки", or(details == null ? null : details.loadAddress(), trip.origin()));
        values.put("адрес_выгрузки", or(details == null ? null : details.unloadingAddress(), trip.destination()));
        values.put("груз", order.cargo());
        values.put("госномер", trip.vehicle());
        values.put("водитель", trip.driver());
        values.put("ставка_перевозчика", amount(trip.cost().add(adjustment)) + " " + trip.currency());
        values.put("валюта", trip.currency().name());
        values.put("условия_перевозки", input.terms());
        values.put("дополнительные_условия", trip.routeDetails());
        values.put("реквизиты_заказчика", lines(party(input.companyName(), input.companyTaxId()), input.companyAddress(), input.bankDetails()));
        values.put("реквизиты_перевозчика", lines(party(trip.carrier(), trip.carrierTaxId()), trip.carrierPhone(), details == null ? null : details.carrierDetails()));
        if (details != null) {
            values.put("телефон_заказчика", details.customerContact());
            values.put("контакт_погрузки", details.loadContact());
            values.put("контакт_выгрузки", details.unloadContact());
            values.put("тип_тс", details.vehicleType());
            values.put("марка_тс", details.vehicleMake());
            values.put("прицеп", details.trailerPlate());
            values.put("иин_водителя", details.driverTaxId());
            values.put("срок", details.deliveryPeriod());
            values.put("условия_оплаты", details.paymentForm());
        }
        if (fields != null) {
            values.put("email_заказчика", fields.customerEmail());
            values.put("телефон_погрузки", fields.loadPhone());
            values.put("телефон_выгрузки", fields.unloadPhone());
            values.put("мест", fields.cargoPlaces());
            values.put("вес", fields.cargoWeight());
            values.put("объём", fields.cargoVolume());
            values.put("условия_оплаты", or(fields.paymentTerms(), values.get("условия_оплаты")));
            values.put("дополнительные_условия", or(fields.extraTerms(), trip.routeDetails()));
            values.put("права_и_обязанности", fields.duties());
            values.put("ответственность", fields.liability());
            values.put("порядок_расчётов", fields.settlementTerms());
            values.put("прочие_условия", fields.otherTerms());
            values.put("фио_перевозчика", fields.carrierSigner());
            values.put("фио_заказчика", fields.customerSigner());
        }
    }

    private static void totals(Map<String, String> values, BigDecimal quantity, String unit, BigDecimal price, Orders.Currency currency, String vat) {
        values.put("кол", quantity.stripTrailingZeros().toPlainString().replace('.', ','));
        values.put("ед", unit);
        values.put("цена", amount(price));
        values.put("сумма", amount(quantity.multiply(price)));
        values.put("итого", values.get("сумма"));
        values.put("число_позиций", "1");
        values.put("валюта", currency.name());
        values.put("ндс", vat);
    }

    private static byte[] fill(String kind, Map<String, String> values) throws IOException {
        try (var template = new ClassPathResource("templates/transport/" + kind + ".docx").getInputStream();
             var document = new XWPFDocument(template); var output = new ByteArrayOutputStream()) {
            fillBody(document, values);
            document.write(output);
            return output.toByteArray();
        }
    }

    private static void fillBody(IBody body, Map<String, String> values) {
        for (var paragraph : body.getParagraphs()) {
            for (var run : paragraph.getRuns()) {
                String original = run.text();
                var matches = FIELD.matcher(original);
                if (!matches.find()) continue;
                String filled = matches.reset().replaceAll(match ->
                        Matcher.quoteReplacement(or(values.get(match.group(1)), "")));
                var xml = run.getCTR();
                xml.getTList().clear();
                xml.getBrList().clear();
                String[] lines = filled.split("\\R", -1);
                run.setText(lines[0]);
                for (int i = 1; i < lines.length; i++) {
                    run.addBreak();
                    run.setText(lines[i]);
                }
            }
        }
        for (var table : body.getTables()) {
            for (var row : table.getRows()) {
                for (var cell : row.getTableCells()) fillBody(cell, values);
            }
        }
    }

    private static String day(LocalDate date) { return date.format(DATE); }
    private static String amount(BigDecimal value) { return value.setScale(2, RoundingMode.HALF_UP).toPlainString().replace('.', ','); }
    private static String or(String value, String fallback) { return value == null || value.isBlank() ? fallback : value.strip(); }
    private static String party(String name, String id) { return id == null || id.isBlank() ? name : name + " · БИН / ИИН " + id; }
    private static String lines(String... parts) {
        return java.util.Arrays.stream(parts).filter(part -> part != null && !part.isBlank()).map(String::strip)
                .collect(java.util.stream.Collectors.joining("\n"));
    }
}
