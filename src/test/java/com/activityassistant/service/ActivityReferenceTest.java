// 验证 PDF、Word 等参考文档的文字提取、编码和大小限制。

package com.activityassistant.service;

import com.activityassistant.support.ApiException;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ActivityReferenceTest {
    @Test
    void extractsWordParagraphsAndTableCells() throws Exception {
        var output = new ByteArrayOutputStream();
        try (var word = new XWPFDocument()) {
            word.createParagraph().createRun().setText("读书分享会");
            word.createTable().getRow(0).getCell(0).setText("地点：A302");
            word.write(output);
        }
        assertThat(read("通知.docx", output.toByteArray())).contains("读书分享会", "地点：A302");
    }

    @Test
    void extractsTextFromPdf() throws Exception {
        var output = new ByteArrayOutputStream();
        try (var pdf = new PDDocument()) {
            var page = new PDPage();
            pdf.addPage(page);
            try (var stream = new PDPageContentStream(pdf, page)) {
                stream.beginText();
                stream.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                stream.newLineAtOffset(80, 600);
                stream.showText("Room A302");
                stream.endText();
            }
            pdf.save(output);
        }
        assertThat(read("notice.pdf", output.toByteArray())).isEqualTo("Room A302");
    }

    @Test
    void validatesEncodingAndTextSize() {
        assertThat(read("安排.md", "\uFEFF# 活动安排".getBytes(StandardCharsets.UTF_8))).isEqualTo("# 活动安排");
        assertThatThrownBy(() -> read("安排.txt", new byte[]{(byte) 0xff})).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> read("安排.txt", "a".repeat(20_001).getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(ApiException.class).hasMessageContaining("2 万字符");
        assertThatThrownBy(() -> read("安排.exe", new byte[]{1}))
                .isInstanceOf(ApiException.class).hasMessageContaining("仅支持");
    }

    private String read(String filename, byte[] bytes) {
        return ActivityReference.read(new MockMultipartFile("document", filename, null, bytes)).get("content");
    }
}
