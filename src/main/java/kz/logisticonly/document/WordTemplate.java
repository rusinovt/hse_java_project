package kz.logisticonly.document;

import java.util.regex.Pattern;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Map;
import java.util.regex.Matcher;
import org.apache.poi.xwpf.usermodel.IBody;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.springframework.core.io.ClassPathResource;
import org.springframework.web.bind.annotation.*;

final class WordTemplate {
    private static final Pattern FIELD = Pattern.compile("\\{\\{([^{}]+)}}");

    static byte[] fill(String kind, Map<String, String> values) throws IOException {
        try (var template = new ClassPathResource("templates/transport/" + kind + ".docx").getInputStream();
             var document = new XWPFDocument(template); var output = new ByteArrayOutputStream()) {
            fillBody(document, values);
            document.write(output);
            return output.toByteArray();
        }
    }

    // Заменяем метки в тексте и в ячейках таблиц, сохраняя оформление шаблона.
    private static void fillBody(IBody body, Map<String, String> values) {
        for (var paragraph : body.getParagraphs()) {
            for (var run : paragraph.getRuns()) {
                String original = run.text();
                var matches = FIELD.matcher(original);
                if (!matches.find()) continue;
                String filled = matches.reset().replaceAll(match ->
                        Matcher.quoteReplacement(java.util.Objects.toString(values.get(match.group(1)), "").strip()));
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

}
