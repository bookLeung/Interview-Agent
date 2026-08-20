package com.interviewagent.adapter.input;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PdfResumeTextExtractorTest {
    private final PdfResumeTextExtractor extractor = new PdfResumeTextExtractor();

    @Test
    void extractsTextWithoutPersistingAFile() throws Exception {
        byte[] pdf;
        try (PDDocument document = new PDDocument(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            PDPage page = new PDPage();
            document.addPage(page);
            try (PDPageContentStream stream = new PDPageContentStream(document, page)) {
                stream.beginText();
                stream.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                stream.newLineAtOffset(72, 720);
                stream.showText("Java backend internship with Redis");
                stream.endText();
            }
            document.save(output);
            pdf = output.toByteArray();
        }

        assertThat(extractor.extract(pdf)).contains("Java backend internship", "Redis");
    }

    @Test
    void rejectsEmptyAndImageOnlyDocumentsWithActionableMessage() throws Exception {
        assertThatThrownBy(() -> extractor.extract(new byte[0]))
                .isInstanceOf(PdfResumeTextExtractor.PdfResumeException.class)
                .hasMessageContaining("粘贴简历文本");

        byte[] blankPdf;
        try (PDDocument document = new PDDocument(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            document.addPage(new PDPage());
            document.save(output);
            blankPdf = output.toByteArray();
        }
        assertThatThrownBy(() -> extractor.extract(blankPdf))
                .isInstanceOf(PdfResumeTextExtractor.PdfResumeException.class)
                .hasMessageContaining("文字型 PDF");
    }
}
