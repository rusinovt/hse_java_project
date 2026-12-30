package kz.logisticonly.finance;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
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

import static kz.logisticonly.finance.FinanceRegister.*;
import static kz.logisticonly.finance.ExcelLayout.*;
final class PeriodWorkbook {
    static ResponseEntity<byte[]> export(List<PeriodRow> rows, LocalDate from, LocalDate to) throws IOException {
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

}
