package com.getjobs.application.service;

import com.getjobs.worker.service.BossJobService;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.server.ResponseStatusException;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ResumeDeliveryServiceTest {
    @TempDir Path directory;
    ResumeService resumes;
    ResumePdfService pdf;
    BossResumeImageService images;
    BossJobService boss;
    ResumeDeliveryService delivery;

    @BeforeEach void setup() {
        resumes = mock(ResumeService.class);
        pdf = mock(ResumePdfService.class);
        images = new BossResumeImageService(directory);
        boss = mock(BossJobService.class);
        delivery = new ResumeDeliveryService(resumes, pdf, images, boss);
    }

    private byte[] coloredPdf(int count, PDRectangle size, boolean rotated) throws Exception {
        try (var document = new PDDocument(); var output = new ByteArrayOutputStream()) {
            for (int n = 0; n < count; n++) {
                var page = new PDPage(size);
                if (rotated) page.setRotation(90);
                document.addPage(page);
                try (var stream = new PDPageContentStream(document, page)) {
                    stream.setNonStrokingColor(n == 0 ? Color.RED : Color.BLUE);
                    stream.addRect(0, 0, size.getWidth(), size.getHeight()); stream.fill();
                }
            }
            document.save(output); return output.toByteArray();
        }
    }

    private ResumeDeliveryService.Preview preview(int pages) throws Exception {
        return delivery.previewFile(new MockMultipartFile("file", "精排.pdf", "application/pdf",
                coloredPdf(pages, PDRectangle.A4, false)));
    }

    @Test void preservesBothPagesAndOnlyActivatesTheExactPreviewedImage() throws Exception {
        var preview = preview(2);
        assertEquals(2, preview.pages());
        assertTrue(images.getCurrentImagePath().isEmpty(), "preview must not replace a live attachment");
        byte[] png = Base64.getDecoder().decode(preview.image().split(",", 2)[1]);
        var image = ImageIO.read(new ByteArrayInputStream(png));
        assertEquals(preview.width(), image.getWidth());
        assertEquals(preview.height(), image.getHeight());
        assertEquals(Color.RED.getRGB(), image.getRGB(10, 10));
        assertEquals(Color.BLUE.getRGB(), image.getRGB(10, image.getHeight() - 10));
        assertEquals(true, delivery.activate(preview.token()).get("exists"));
        assertArrayEquals(png, Files.readAllBytes(images.getCurrentImagePath().orElseThrow()));
        assertThrows(ResponseStatusException.class, () -> delivery.activate(preview.token()));
        verify(boss).isRunning(); // No start/stop or external messages are invoked.
        verifyNoMoreInteractions(boss);
    }

    @Test void rejectsOtherTokensAndSupersededPreviews() throws Exception {
        var first = preview(1);
        assertThrows(ResponseStatusException.class, () -> delivery.activate("invented-token"));
        var second = preview(1);
        assertThrows(ResponseStatusException.class, () -> delivery.activate(first.token()));
        delivery.activate(second.token());
    }

    @Test void savesSourceAndLayoutForExactImageAndClearsItOnManualReplacement() throws Exception {
        var source = new ResumeService.Document("saved", "General Resume", "Verified experience", "VERSION", "master", "review", 1, "", "");
        var layout = new ResumePdfService.Layout("clear", 11, 1.5);
        when(resumes.document("saved")).thenReturn(source);
        when(pdf.render(source.title(), source.content(), layout)).thenReturn(coloredPdf(2, PDRectangle.A4, false));
        var prepared = delivery.previewDocument("saved", 1, layout);
        var metadata = delivery.activate(prepared.token());
        assertEquals("saved", metadata.get("documentId"));
        assertEquals("clear", metadata.get("template"));
        assertEquals(2, metadata.get("pages"));
        var reopened = new BossResumeImageService(directory);
        assertEquals("General Resume", reopened.getMetadata().get("title"));
        byte[] image = Files.readAllBytes(reopened.getCurrentImagePath().orElseThrow());
        reopened.saveImage(image);
        assertFalse(reopened.getMetadata().containsKey("title"), "manual uploads must not retain an earlier version identity");
        verify(pdf).render(source.title(), source.content(), layout);
    }

    @Test void ignoresReceiptForDifferentImageBytes() throws Exception {
        var prepared = preview(1);
        delivery.activate(prepared.token());
        var other = preview(2);
        Files.write(images.getCurrentImagePath().orElseThrow(), Base64.getDecoder().decode(other.image().split(",", 2)[1]));
        assertEquals(true, images.getMetadata().get("exists"));
        assertFalse(images.getMetadata().containsKey("title"));
    }

    @Test void refusesToReplaceAnAttachmentChangedInAnotherPage() throws Exception {
        var first = preview(1);
        byte[] alternate = Base64.getDecoder().decode(first.image().split(",", 2)[1]);
        images.saveImage(alternate);
        var error = assertThrows(ResponseStatusException.class, () -> delivery.activate(first.token()));
        assertEquals(409, error.getStatusCode().value());
        assertArrayEquals(alternate, Files.readAllBytes(images.getCurrentImagePath().orElseThrow()));
    }

    @Test void runningTaskDoesNotChangeTheCurrentImageAndCanBeRetriedOnceIdle() throws Exception {
        var prepared = preview(1);
        when(boss.isRunning()).thenReturn(true);
        assertEquals(409, assertThrows(ResponseStatusException.class, () -> delivery.activate(prepared.token())).getStatusCode().value());
        assertTrue(images.getCurrentImagePath().isEmpty());
        when(boss.isRunning()).thenReturn(false);
        delivery.activate(prepared.token());
    }

    @Test void validatesDocumentRevisionBeforeRenderingAndAgainBeforeActivation() throws Exception {
        var old = new ResumeService.Document("master", "已确认简历", "确认内容", "MASTER", null, null, 1, "", "");
        when(resumes.document("master")).thenReturn(old);
        assertThrows(ResponseStatusException.class, () -> delivery.previewDocument("master", 2));
        verifyNoInteractions(pdf);
        when(pdf.render(old.title(), old.content())).thenReturn(coloredPdf(1, PDRectangle.A4, false));
        var prepared = delivery.previewDocument("master", 1);
        when(resumes.document("master")).thenReturn(new ResumeService.Document("master", old.title(), "新内容", "MASTER", null, null, 2, "", ""));
        assertThrows(ResponseStatusException.class, () -> delivery.activate(prepared.token()));
        assertTrue(images.getCurrentImagePath().isEmpty());
    }

    @Test void rejectsInvalidPdfAndExcessivePageCountsOrGeometryBeforeReplacingAnything() throws Exception {
        assertThrows(ResponseStatusException.class, () -> delivery.previewFile(new MockMultipartFile("file", "bad.pdf", "application/pdf", new byte[]{1,2,3})));
        assertThrows(ResponseStatusException.class, () -> preview(5));
        assertThrows(ResponseStatusException.class, () -> delivery.previewFile(new MockMultipartFile("file", "huge.pdf", "application/pdf", coloredPdf(1, new PDRectangle(2001, 2001), false))));
        assertThrows(ResponseStatusException.class, () -> delivery.previewFile(new MockMultipartFile("file", "wide.pdf", "application/pdf", coloredPdf(4, new PDRectangle(1800, 1800), false))));
        assertTrue(images.getCurrentImagePath().isEmpty());
    }

    @Test void handlesRotatedPagesWithoutClipping() throws Exception {
        var prepared = delivery.previewFile(new MockMultipartFile("file", "rotated.pdf", "application/pdf", coloredPdf(1, PDRectangle.A4, true)));
        assertTrue(prepared.width() > prepared.height());
        var image = ImageIO.read(new ByteArrayInputStream(Base64.getDecoder().decode(prepared.image().split(",", 2)[1])));
        assertEquals(Color.RED.getRGB(), image.getRGB(image.getWidth()-2, image.getHeight()-2));
    }

    @Test void existingImageUploadStillValidatesContentAndLeavesPreviousImageOnFailure() throws Exception {
        var prepared = preview(1);
        byte[] png = Base64.getDecoder().decode(prepared.image().split(",", 2)[1]);
        images.save(new MockMultipartFile("file", "anything.jpg", "image/jpeg", png));
        assertThrows(IllegalArgumentException.class, () -> images.saveImage(new byte[]{1,2,3}));
        assertArrayEquals(png, Files.readAllBytes(images.getCurrentImagePath().orElseThrow()));
    }
}
