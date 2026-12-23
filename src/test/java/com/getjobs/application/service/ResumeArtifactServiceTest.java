package com.getjobs.application.service;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.web.server.ResponseStatusException;
import java.io.ByteArrayOutputStream;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ResumeArtifactServiceTest {
    SingleConnectionDataSource database;
    ResumeService resumes;
    ResumePdfService pdf;
    ResumeArtifactService files;
    @BeforeEach void setup() {
        database = new SingleConnectionDataSource("jdbc:sqlite::memory:", true);
        resumes = mock(ResumeService.class); pdf = mock(ResumePdfService.class);
        files = new ResumeArtifactService(database,resumes,pdf); files.initialize();
    }
    @AfterEach void close() { database.destroy(); }
    private byte[] pdf(int pages, PDRectangle size) throws Exception {
        try (var document = new PDDocument(); var output = new ByteArrayOutputStream()) {
            for (int n=0;n<pages;n++) document.addPage(new PDPage(size));
            document.save(output); return output.toByteArray();
        }
    }
    @Test void uploadedAndEditedFilesAreIndependentImmutableSnapshots() throws Exception {
        byte[] original = pdf(1,PDRectangle.A4), edited = pdf(2,PDRectangle.A4);
        var a = files.upload("原稿.pdf",original,"PDF");
        var b = files.upload("编辑版.pdf",edited,"EDITED");
        assertNotEquals(a.id(),b.id()); assertNotEquals(a.sha256(),b.sha256());
        assertArrayEquals(original,files.bytes(a.id())); assertArrayEquals(edited,files.bytes(b.id()));
        assertEquals(1,a.pages()); assertEquals(2,b.pages());
        byte[] copy = files.bytes(a.id()); copy[0]=0; assertArrayEquals(original,files.bytes(a.id()));
        var reopened = new ResumeArtifactService(database,resumes,pdf); reopened.initialize();
        assertEquals(2,reopened.list().size()); assertArrayEquals(original,reopened.bytes(a.id()));
    }
    @Test void staleDocumentCannotBeConfirmedAndCurrentRevisionIsRecorded() throws Exception {
        var layout = ResumePdfService.DEFAULT_LAYOUT;
        var document = new ResumeService.Document("source","个人资料","original","MASTER",null,null,2,"now","now");
        when(resumes.document("source")).thenReturn(document);
        assertThrows(ResponseStatusException.class,()->files.fromDocument("source",1,layout));
        assertTrue(files.list().isEmpty()); verifyNoInteractions(pdf);
        byte[] rendered=pdf(1,PDRectangle.A4);when(pdf.render(document.title(),document.content(),layout)).thenReturn(rendered);
        var artifact=files.fromDocument("source",2,layout);
        assertEquals("source",artifact.documentId());assertEquals(2,artifact.documentRevision());
        assertArrayEquals(rendered,files.bytes(artifact.id()));
    }
    @Test void sourceChangedDuringRenderingDoesNotProduceMislabelledArtifact() throws Exception {
        var a=new ResumeService.Document("source","资料","before","MASTER",null,null,1,"now","now");
        var b=new ResumeService.Document("source","资料","after","MASTER",null,null,2,"now","now");
        when(resumes.document("source")).thenReturn(a,b);
        when(pdf.render(a.title(),a.content(),ResumePdfService.DEFAULT_LAYOUT)).thenReturn(pdf(1,PDRectangle.A4));
        assertThrows(ResponseStatusException.class,()->files.fromDocument("source",1,ResumePdfService.DEFAULT_LAYOUT));
        assertTrue(files.list().isEmpty());
    }
    @Test void rejectsInvalidOversizedAndUnrenderableFilesWithoutDiscardingExistingArtifact() throws Exception {
        var saved=files.upload("已有成品.pdf",pdf(1,PDRectangle.A4),"PDF");
        assertThrows(ResponseStatusException.class,()->files.upload("bad.pdf",new byte[]{1,2,3},"PDF"));
        assertThrows(ResponseStatusException.class,()->files.upload("large.pdf",new byte[5*1024*1024+1],"PDF"));
        byte[] giant=pdf(1,new PDRectangle(100000,100000));
        assertThrows(ResponseStatusException.class,()->files.upload("giant.pdf",giant,"PDF"));
        assertThrows(ResponseStatusException.class,()->files.upload("wrong.pdf",pdf(1,PDRectangle.A4),"UNKNOWN"));
        assertEquals(1,files.list().size());assertEquals(saved.id(),files.get(saved.id()).id());
    }

    @Test void savesAnArtifactFromOriginalProjectTextWithoutAddingMetrics() throws Exception {
        String content = "候选人\n项目经历\n原有项目\n• 开发原型。";
        when(resumes.document("source")).thenReturn(new ResumeService.Document("source", "资料", content, "MASTER", null, null, 1, "now", "now"));
        byte[] rendered = pdf(1, PDRectangle.A4);
        when(pdf.render("资料", content, ResumePdfService.DEFAULT_LAYOUT)).thenReturn(rendered);
        var artifact = files.fromDocument("source", 1, ResumePdfService.DEFAULT_LAYOUT);
        assertArrayEquals(rendered, files.bytes(artifact.id()));
        verify(pdf).render("资料", content, ResumePdfService.DEFAULT_LAYOUT);
    }
}
