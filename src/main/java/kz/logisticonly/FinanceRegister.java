package kz.logisticonly;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class FinanceRegister {
    record Row(long tripId, long orderId, Instant orderCreatedAt, String client, String carrier, Orders.Status orderStatus,
               LocalDate documentsReceived, LocalDate documentsSent, LocalDate carrierDueDate, LocalDate customerDueDate,
               boolean carrierPaid, boolean customerPaid) {}
    record ExportInput(@NotNull @Size(max = 100) List<@NotNull @Positive Long> payerIds) {}
    record PaymentRow(long orderId, long tripId, String carrier, String payerName, String taxId, String account, String swift,
                      BigDecimal amountKzt, LocalDate dueDate, boolean paid, String client, LocalDate documentsSent, BigDecimal actualKzt) {}
    record PeriodRow(String logistician, Orders.Currency currency, int trips, int calculated, BigDecimal net,
                     BigDecimal carrierPaidKzt, BigDecimal customerPaidKzt) {}
    private static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    private final Accounts accounts;
    private final Companies companies;
    private final JdbcClient db;

    FinanceRegister(Accounts accounts, Companies companies, JdbcClient db) {
        this.accounts = accounts;
        this.companies = companies;
        this.db = db;
    }

    @GetMapping("/api/companies/{companyId}/finance-register")
    List<Row> register(Authentication auth, @PathVariable long companyId) {
        requireRegister(auth, companyId);
        return db.sql("""
                SELECT t.id, o.id, o.created_at, o.client, t.carrier, o.status,
                       t.documents_received, t.documents_sent, t.carrier_due_date, t.customer_due_date,
                       t.carrier_paid, t.customer_paid
                FROM trips t JOIN transport_orders o ON o.company_id = t.company_id AND o.id = t.order_id
                WHERE t.company_id = ? ORDER BY o.id DESC, t.id DESC
                """).param(companyId).query((r, n) -> new Row(r.getLong(1), r.getLong(2), r.getTimestamp(3).toInstant(),
                r.getString(4), r.getString(5), Orders.Status.valueOf(r.getString(6)), r.getObject(7, LocalDate.class),
                r.getObject(8, LocalDate.class), r.getObject(9, LocalDate.class), r.getObject(10, LocalDate.class),
                r.getBoolean(11), r.getBoolean(12))).list();
    }

    @PostMapping("/api/companies/{companyId}/finance-register/export")
    ResponseEntity<byte[]> export(Authentication auth, @PathVariable long companyId, @Valid @RequestBody ExportInput input) throws IOException {
        requireRegister(auth, companyId);
        String selection = input.payerIds().isEmpty() ? "" : " AND t.payer_id IN (:payers)";
        var query = db.sql("""
                SELECT o.id, t.id, t.carrier, p.name, t.carrier_tax_id, t.carrier_account, t.carrier_swift,
                    COALESCE(t.payment_plan_kzt, CASE WHEN t.currency = 'KZT' THEN t.cost + COALESCE(
                        (SELECT SUM(a.carrier_amount) FROM trip_adjustments a WHERE a.trip_id = t.id), 0) END) AS amount_kzt,
                    t.carrier_due_date, t.carrier_paid, o.client, t.documents_sent,
                    COALESCE((SELECT SUM(p.amount_kzt) FROM trip_payments p WHERE p.trip_id = t.id AND p.direction = 'CARRIER'),0) AS actual
                FROM trips t JOIN transport_orders o ON o.company_id = t.company_id AND o.id = t.order_id
                LEFT JOIN legal_entities p ON p.company_id = t.company_id AND p.id = t.payer_id
                WHERE t.company_id = :company AND o.status = 'CLOSED' AND o.pending_cancellation IS NULL
                    AND t.documents_received IS NOT NULL AND t.documents_sent IS NOT NULL
                """ + selection + " ORDER BY t.carrier_due_date, o.id, t.id").param("company", companyId);
        if (!input.payerIds().isEmpty()) query.param("payers", input.payerIds());
        var rows = query.query((r, n) -> new PaymentRow(r.getLong(1), r.getLong(2), r.getString(3), r.getString(4),
                r.getString(5), r.getString(6), r.getString(7), r.getBigDecimal(8), r.getObject(9, LocalDate.class),
                r.getBoolean(10), r.getString(11), r.getObject(12, LocalDate.class), r.getBigDecimal(13))).list();
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(XLSX)).cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename("carrier-payments.xlsx").build().toString())
                .body(workbook(rows));
    }

    private void requireRegister(Authentication auth, long companyId) {
        var permissions = companies.access(accounts.actor(auth, false), companyId).permissions();
        if (!permissions.containsAll(List.of(Companies.Permission.ORDERS_READ, Companies.Permission.ORDERS_ALL,
                Companies.Permission.FINANCE))) throw ApiException.denied();
    }

    @GetMapping("/api/companies/{companyId}/finance-register/period")
    List<PeriodRow> period(Authentication auth, @PathVariable long companyId, @RequestParam LocalDate from, @RequestParam LocalDate to) {
        requireRegister(auth, companyId);
        if (to.isBefore(from) || from.getYear() < 1000 || to.getYear() > 9998) throw ApiException.invalid("Проверьте даты периода");
        record Bucket(long actorId, String name, Orders.Currency currency) {}
        record Result(Bucket bucket, BigDecimal net, BigDecimal carrierPaid, BigDecimal customerPaid) {}
        var trips = db.sql("""
                SELECT a.id, a.full_name, o.currency AS order_currency, t.currency AS trip_currency, o.income, t.cost,
                    o.vat_included AS customer_vat, t.vat_included AS carrier_vat, t.domestic, t.vat_percent, t.income_tax_percent,
                    t.exchange_rate, t.exchange_locked, t.exchange_from, t.exchange_to,
                    (SELECT COUNT(*) FROM trips all_trips WHERE all_trips.company_id = o.company_id AND all_trips.order_id = o.id) AS trip_count,
                    COALESCE((SELECT SUM(x.customer_amount) FROM trip_adjustments x WHERE x.trip_id = t.id), 0) AS customer_extra,
                    COALESCE((SELECT SUM(x.carrier_amount) FROM trip_adjustments x WHERE x.trip_id = t.id), 0) AS carrier_extra,
                    COALESCE((SELECT SUM(p.amount_kzt) FROM trip_payments p WHERE p.trip_id = t.id AND p.direction = 'CARRIER'), 0) AS carrier_paid_kzt,
                    COALESCE((SELECT SUM(p.amount_kzt) FROM trip_payments p WHERE p.trip_id = t.id AND p.direction = 'CUSTOMER'), 0) AS customer_paid_kzt
                FROM trips t JOIN transport_orders o ON o.company_id = t.company_id AND o.id = t.order_id
                JOIN accounts a ON a.id = o.created_by
                WHERE o.company_id = ? AND o.status = 'CLOSED' AND o.created_at >= ? AND o.created_at < ?
                ORDER BY a.full_name, a.id, o.currency
                """).params(companyId, from.atStartOfDay(), to.plusDays(1).atStartOfDay()).query((r, n) -> {
            var currency = Orders.Currency.valueOf(r.getString("order_currency"));
            var tripCurrency = r.getString("trip_currency");
            var cost = r.getBigDecimal("cost").add(r.getBigDecimal("carrier_extra"));
            var exchange = r.getBigDecimal("exchange_rate");
            if (!currency.name().equals(tripCurrency)) {
                cost = exchange != null && r.getBoolean("exchange_locked") && tripCurrency.equals(r.getString("exchange_from"))
                        && currency.name().equals(r.getString("exchange_to")) ? cost.multiply(exchange) : null;
            }
            var domestic = r.getObject("domestic", Boolean.class);
            var vat = r.getBigDecimal("vat_percent");
            var tax = r.getBigDecimal("income_tax_percent");
            var customerVat = r.getBoolean("customer_vat");
            BigDecimal net = null;
            if (r.getInt("trip_count") == 1 && cost != null && domestic != null && tax != null && (!domestic || !customerVat || vat != null)) {
                net = Settlements.profit(r.getBigDecimal("income").add(r.getBigDecimal("customer_extra")), cost, domestic,
                        customerVat, r.getBoolean("carrier_vat"), vat, tax, currency).net();
            }
            return new Result(new Bucket(r.getLong("id"), r.getString("full_name"), currency), net,
                    r.getBigDecimal("carrier_paid_kzt"), r.getBigDecimal("customer_paid_kzt"));
        }).list();
        var totals = new java.util.LinkedHashMap<Bucket, PeriodRow>();
        for (var trip : trips) {
            var key = trip.bucket();
            var previous = totals.getOrDefault(key, new PeriodRow(key.name(), key.currency(), 0, 0, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO));
            totals.put(key, new PeriodRow(key.name(), key.currency(), previous.trips() + 1, previous.calculated() + (trip.net() == null ? 0 : 1),
                    previous.net().add(trip.net() == null ? BigDecimal.ZERO : trip.net()), previous.carrierPaidKzt().add(trip.carrierPaid()),
                    previous.customerPaidKzt().add(trip.customerPaid())));
        }
        return List.copyOf(totals.values());
    }

    @GetMapping("/api/companies/{companyId}/finance-register/period/export")
    ResponseEntity<byte[]> exportPeriod(Authentication auth, @PathVariable long companyId, @RequestParam LocalDate from,
                                         @RequestParam LocalDate to) throws IOException {
        var rows = period(auth, companyId, from, to);
        try (var book = new XSSFWorkbook(); var out = new ByteArrayOutputStream()) {
            var sheet = book.createSheet("Аналитика по логистам");
            sheet.createRow(0).createCell(0).setCellValue("Закрытые рейсы по дате заказа, " + from + " — " + to);
            String[] columns = {"Логист", "Валюта", "Рейсов", "Прибыль рассчитана", "Чистая прибыль", "От клиентов, ₸", "Перевозчикам, ₸"};
            headings(book, sheet, 1, columns, new int[]{32, 12, 12, 22, 21, 21, 21});
            var format = book.createCellStyle();
            format.setDataFormat(book.createDataFormat().getFormat("#,##0.00"));
            for (int i = 0; i < rows.size(); i++) {
                var totals = rows.get(i);
                var row = sheet.createRow(i + 2);
                row.createCell(0).setCellValue(totals.logistician());
                row.createCell(1).setCellValue(totals.currency().name());
                row.createCell(2).setCellValue(totals.trips());
                row.createCell(3).setCellValue(totals.calculated());
                if (totals.calculated() > 0) number(row, 4, totals.net(), format);
                number(row, 5, totals.customerPaidKzt(), format);
                number(row, 6, totals.carrierPaidKzt(), format);
            }
            sheet.createFreezePane(0, 2);
            sheet.setAutoFilter(new CellRangeAddress(1, rows.size() + 1, 0, columns.length - 1));
            book.write(out);
            return ResponseEntity.ok().contentType(MediaType.parseMediaType(XLSX)).cacheControl(CacheControl.noStore())
                    .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename("logistics-period.xlsx").build().toString())
                    .body(out.toByteArray());
        }
    }

    private static void number(org.apache.poi.ss.usermodel.Row row, int column, BigDecimal value, CellStyle style) {
        var cell = row.createCell(column);
        cell.setCellValue(value.doubleValue());
        cell.setCellStyle(style);
    }

    private static void headings(XSSFWorkbook book, Sheet sheet, int at, String[] titles, int[] widths) {
        var header = book.createCellStyle();
        var font = book.createFont();
        font.setBold(true);
        font.setColor(IndexedColors.WHITE.getIndex());
        header.setFont(font);
        header.setFillForegroundColor(IndexedColors.DARK_TEAL.getIndex());
        header.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        header.setWrapText(true);
        var title = sheet.createRow(at);
        title.setHeightInPoints(30);
        for (int i = 0; i < titles.length; i++) {
            var cell = title.createCell(i);
            cell.setCellValue(titles[i]);
            cell.setCellStyle(header);
            sheet.setColumnWidth(i, widths[i] * 256);
        }
    }

    private static byte[] workbook(List<PaymentRow> rows) throws IOException {
        try (var book = new XSSFWorkbook(); var out = new ByteArrayOutputStream()) {
            Sheet sheet = book.createSheet("Оплаты перевозчикам");
            var dates = book.createCellStyle();
            dates.setDataFormat(book.createDataFormat().getFormat("dd.mm.yyyy"));
            var amounts = book.createCellStyle();
            amounts.setDataFormat(book.createDataFormat().getFormat("#,##0.00"));
            String[] titles = {"№ заказа", "№ рейса", "Перевозчик", "Наша организация", "ИИН / БИН / ИНН", "Расчётный счёт",
                    "БИК / SWIFT", "Сумма к оплате, ₸", "Плановая дата оплаты", "Статус оплаты", "Заказчик", "Документы заказчику", "Внесено, ₸", "Остаток, ₸"};
            int[] widths = {12, 12, 29, 29, 20, 32, 16, 20, 20, 17, 26, 23, 16, 16};
            headings(book, sheet, 0, titles, widths);
            for (int i = 0; i < rows.size(); i++) {
                var entry = rows.get(i);
                var row = sheet.createRow(i + 1);
                row.createCell(0).setCellValue("ЗК-" + String.format(java.util.Locale.ROOT, "%05d", entry.orderId()));
                row.createCell(1).setCellValue(entry.tripId());
                row.createCell(2).setCellValue(entry.carrier());
                row.createCell(3).setCellValue(entry.payerName());
                row.createCell(4).setCellValue(entry.taxId());
                row.createCell(5).setCellValue(entry.account());
                row.createCell(6).setCellValue(entry.swift());
                if (entry.amountKzt() != null) {
                    var value = row.createCell(7);
                    value.setCellValue(entry.amountKzt().doubleValue());
                    value.setCellStyle(amounts);
                }
                if (entry.dueDate() != null) {
                    var date = row.createCell(8);
                    date.setCellValue(entry.dueDate());
                    date.setCellStyle(dates);
                }
                boolean fullyPaid = entry.amountKzt() != null && entry.actualKzt().signum() > 0 && entry.actualKzt().compareTo(entry.amountKzt()) >= 0;
                row.createCell(9).setCellValue(fullyPaid ? "Оплачено" : entry.actualKzt().signum() > 0 ?
                        (entry.amountKzt() == null ? "Учтён платёж" : "Частично") : entry.paid() ? "Оплачено" : "Не оплачено");
                row.createCell(10).setCellValue(entry.client());
                var sent = row.createCell(11);
                sent.setCellValue(entry.documentsSent());
                sent.setCellStyle(dates);
                if (!entry.paid() || entry.actualKzt().signum() > 0) {
                    var paid = row.createCell(12);
                    paid.setCellValue(entry.actualKzt().doubleValue());
                    paid.setCellStyle(amounts);
                }
                if (entry.amountKzt() != null && (!entry.paid() || entry.actualKzt().signum() > 0)) {
                    var balance = row.createCell(13);
                    balance.setCellValue(entry.amountKzt().subtract(entry.actualKzt()).doubleValue());
                    balance.setCellStyle(amounts);
                }
            }
            sheet.createFreezePane(0, 1);
            sheet.setAutoFilter(new CellRangeAddress(0, rows.size(), 0, titles.length - 1));
            book.write(out);
            return out.toByteArray();
        }
    }
}
