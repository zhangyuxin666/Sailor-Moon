// 读取生成活动草案时上传的 PDF、DOCX、TXT 或 Markdown 参考文档并提取文字。

package com.activityassistant.service;

import com.activityassistant.support.ApiException;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.xwpf.extractor.XWPFWordExtractor;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;

final class ActivityReference {
    private static final long MAX_BYTES = 5L * 1024 * 1024;
    private static final int MAX_CHARACTERS = 20_000;

    private ActivityReference() {}

    static Map<String, String> read(MultipartFile file) {
        if (file.isEmpty()) throw ApiException.badRequest("参考文档为空");
        if (file.getSize() > MAX_BYTES) throw ApiException.badRequest("参考文档不能超过 5 MB");
        String filename = file.getOriginalFilename();
        if (filename == null) throw ApiException.badRequest("参考文档缺少文件名");
        filename = filename.replace('\\', '/');
        filename = filename.substring(filename.lastIndexOf('/') + 1).strip();
        if (filename.length() > 255 || filename.chars().anyMatch(Character::isISOControl)) {
            throw ApiException.badRequest("参考文档文件名无效");
        }
        int dot = filename.lastIndexOf('.');
        String extension = dot < 0 ? "" : filename.substring(dot + 1).toLowerCase(Locale.ROOT);
        String content;
        try {
            content = switch (extension) {
                case "txt", "md" -> StandardCharsets.UTF_8.newDecoder()
                        .decode(ByteBuffer.wrap(file.getBytes())).toString();
                case "docx" -> wordText(file);
                case "pdf" -> pdfText(file);
                default -> throw ApiException.badRequest("参考文档仅支持 PDF、DOCX、TXT 和 Markdown");
            };
        } catch (ApiException exception) {
            throw exception;
        } catch (IOException | RuntimeException exception) {
            throw ApiException.badRequest("无法读取参考文档，请检查文件格式、加密状态或文本编码");
        }
        if (content.startsWith("\uFEFF")) content = content.substring(1);
        content = content.strip();
        if (content.isEmpty()) throw ApiException.badRequest("参考文档没有可提取的文字，扫描件请先转换为文本");
        if (content.indexOf('\0') >= 0) throw ApiException.badRequest("参考文档包含无法读取的字符");
        if (content.length() > MAX_CHARACTERS) throw ApiException.badRequest("参考文档正文不能超过 2 万字符");
        return Map.of("filename", filename, "content", content);
    }

    private static String wordText(MultipartFile file) throws IOException {
        try (var input = file.getInputStream(); var document = new XWPFDocument(input);
             var extractor = new XWPFWordExtractor(document)) {
            extractor.setCloseFilesystem(false);
            return extractor.getText();
        }
    }

    private static String pdfText(MultipartFile file) throws IOException {
        try (var document = Loader.loadPDF(file.getBytes())) {
            if (!document.getCurrentAccessPermission().canExtractContent()) {
                throw ApiException.badRequest("PDF 不允许提取文字");
            }
            if (document.getNumberOfPages() > 100) throw ApiException.badRequest("参考 PDF 不能超过 100 页");
            return new PDFTextStripper().getText(document);
        }
    }
}
