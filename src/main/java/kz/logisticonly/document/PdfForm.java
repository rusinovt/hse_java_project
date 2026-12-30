package kz.logisticonly.document;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.apache.pdfbox.pdmodel.*;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.springframework.web.bind.annotation.*;

import static kz.logisticonly.document.TransportPdfRenderer.blank;

final class PdfForm implements AutoCloseable {
    private final PDDocument document;
    private final PDType0Font font;
    private PDPageContentStream stream;
    private float y;

    PdfForm(PDDocument document) throws IOException {
        this.document = document;
        Path file = List.of(Path.of("/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf"),
                        Path.of(System.getenv().getOrDefault("WINDIR", "C:/Windows"), "Fonts", "arial.ttf"))
                .stream().filter(Files::isRegularFile).findFirst().orElseThrow(() -> new IOException("Не найден шрифт для PDF"));
        font = PDType0Font.load(document, file.toFile());
        nextPage();
    }

    void nextPage() throws IOException {
        if (stream != null) {
            stream.close();
        }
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

    // Если текст не помещается в одну строку, переносим его ниже.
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

    // Разбиваем текст на строки по ширине места в PDF.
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
