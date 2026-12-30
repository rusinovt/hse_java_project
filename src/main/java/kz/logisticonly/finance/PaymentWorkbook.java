package kz.logisticonly.finance;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import static kz.logisticonly.finance.FinanceRegister.*;
import static kz.logisticonly.finance.ExcelLayout.*;
final class PaymentWorkbook {
    // Заполняем строки Excel реквизитами, суммами и сроками платежей.
    static byte[] workbook(List<PaymentRow> rows) throws IOException {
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
