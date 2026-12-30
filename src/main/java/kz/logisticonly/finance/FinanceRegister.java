package kz.logisticonly.finance;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import kz.logisticonly.account.Accounts;
import kz.logisticonly.common.ApiException;
import kz.logisticonly.company.Companies;
import kz.logisticonly.order.Orders;
import org.apache.poi.ss.usermodel.*;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class FinanceRegister {
    // Формируем реестр для финансового директора и экспорт в Excel.
    public record Row(long tripId,
            long orderId,
            Instant orderCreatedAt,
            String client,
            String carrier,
            Orders.Status orderStatus,
               LocalDate documentsReceived, LocalDate documentsSent, LocalDate carrierDueDate, LocalDate customerDueDate,
               boolean carrierPaid, boolean customerPaid) {}
    public record ExportInput(@NotNull @Size(max = 100) List<@NotNull @Positive Long> payerIds) {}
    public record PaymentRow(long orderId,
            long tripId,
            String carrier,
            String payerName,
            String taxId,
            String account,
            String swift,
                      BigDecimal amountKzt, LocalDate dueDate, boolean paid, String client, LocalDate documentsSent, BigDecimal actualKzt) {}
    public record PeriodRow(String logistician,
            Orders.Currency currency,
            int trips,
            int calculated,
            BigDecimal net,
                     BigDecimal carrierPaidKzt, BigDecimal customerPaidKzt) {}
    static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    private final Accounts accounts;
    private final Companies companies;
    private final FinanceRepository data;

    private final PeriodReport report;

    FinanceRegister(Accounts accounts, Companies companies, FinanceRepository data, PeriodReport report) {
        this.report = report;
        this.accounts = accounts;
        this.companies = companies;
        this.data = data;
    }

    // На каждый рейс выводим отдельную строку со сроками, документами и оплатами.
    @GetMapping("/api/companies/{companyId}/finance-register")
    List<Row> register(Authentication auth, @PathVariable long companyId) {
        requireRegister(auth, companyId);
        return data.listRegister(companyId);
    }

    // Отбираем закрытые рейсы для платёжного реестра с учётом выбранных плательщиков.
    @PostMapping("/api/companies/{companyId}/finance-register/export")
    ResponseEntity<byte[]> export(Authentication auth, @PathVariable long companyId, @Valid @RequestBody ExportInput input) throws IOException {
        requireRegister(auth, companyId);
        var rows = data.paymentRows(companyId, input.payerIds());
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(XLSX)).cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename("carrier-payments.xlsx").build().toString())
                .body(PaymentWorkbook.workbook(rows));
    }

    private void requireRegister(Authentication auth, long companyId) {
        var permissions = companies.access(accounts.actor(auth, false), companyId).permissions();
        if (!permissions.containsAll(List.of(Companies.Permission.ORDERS_READ, Companies.Permission.ORDERS_ALL,
                Companies.Permission.FINANCE))) throw ApiException.denied();
    }

    // Считаем итоги за период отдельно по каждому логисту и каждой валюте.
    @GetMapping("/api/companies/{companyId}/finance-register/period")
    List<PeriodRow> period(Authentication auth,
            @PathVariable long companyId,
            @RequestParam LocalDate from,
            @RequestParam LocalDate to) {
        requireRegister(auth, companyId);
        if (to.isBefore(from) || from.getYear() < 1000 || to.getYear() > 9998) {
            throw ApiException.invalid("Проверьте даты периода");
        }
        return report.calculate(companyId, from, to);
    }

    // Переносим итоги за выбранные даты в Excel.
    @GetMapping("/api/companies/{companyId}/finance-register/period/export")
    ResponseEntity<byte[]> exportPeriod(Authentication auth, @PathVariable long companyId, @RequestParam LocalDate from,
                                         @RequestParam LocalDate to) throws IOException {
        var rows = period(auth, companyId, from, to);
        return PeriodWorkbook.export(rows, from, to);
    }
}
