package kz.logisticonly.finance;

import java.math.BigDecimal;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

final class ExcelLayout {
    static void number(org.apache.poi.ss.usermodel.Row row,
            int column,
            BigDecimal value,
            CellStyle style) {
        var cell = row.createCell(column);
        cell.setCellValue(value.doubleValue());
        cell.setCellStyle(style);
    }

    // Оформляем заголовки таблицы и задаём ширину столбцов.
    static void headings(XSSFWorkbook book, Sheet sheet, int at, String[] titles, int[] widths) {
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

}
