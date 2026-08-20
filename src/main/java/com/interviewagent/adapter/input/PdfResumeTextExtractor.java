package com.interviewagent.adapter.input;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;

import java.io.IOException;
import java.util.Arrays;

/** 在内存中提取文字型 PDF；调用完成后不保留原始文件字节。 */
public final class PdfResumeTextExtractor {
    public static final int MAX_FILE_BYTES = 5 * 1024 * 1024;
    public static final int MAX_PAGES = 50;
    public static final int MAX_TEXT_LENGTH = 20_000;

    public String extract(byte[] pdfBytes) {
        if (pdfBytes == null || pdfBytes.length == 0) {
            throw new PdfResumeException("PDF 文件为空，请重新上传或粘贴简历文本");
        }
        if (pdfBytes.length > MAX_FILE_BYTES) {
            throw new PdfResumeException("PDF 不能超过 5 MiB，请压缩后重试或粘贴简历文本");
        }
        byte[] workingCopy = Arrays.copyOf(pdfBytes, pdfBytes.length);
        try (PDDocument document = Loader.loadPDF(workingCopy)) {
            if (document.isEncrypted()) {
                throw new PdfResumeException("暂不支持加密 PDF，请解除密码后重试或粘贴简历文本");
            }
            if (document.getNumberOfPages() == 0 || document.getNumberOfPages() > MAX_PAGES) {
                throw new PdfResumeException("PDF 页数必须在 1 到 50 页之间");
            }
            String text = normalize(new PDFTextStripper().getText(document));
            if (text.isBlank()) {
                throw new PdfResumeException("未从 PDF 提取到有效文字，请上传文字型 PDF 或粘贴简历文本");
            }
            if (text.length() > MAX_TEXT_LENGTH) {
                throw new PdfResumeException("PDF 提取文字超过 20,000 字，请精简后重试");
            }
            return text;
        } catch (PdfResumeException exception) {
            throw exception;
        } catch (IOException | RuntimeException exception) {
            throw new PdfResumeException("PDF 无法读取，请重新上传或粘贴简历文本", exception);
        } finally {
            Arrays.fill(workingCopy, (byte) 0);
        }
    }

    private String normalize(String value) {
        return value.replace('\u0000', ' ').replaceAll("[\\t\\x0B\\f\\r ]+", " ")
                .replaceAll(" *\\n *", "\n").replaceAll("\\n{3,}", "\n\n").trim();
    }

    public static final class PdfResumeException extends RuntimeException {
        public PdfResumeException(String message) {
            super(message);
        }

        public PdfResumeException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
