package com.getjobs.application.service;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.PDFTextStripperByArea;
import org.apache.pdfbox.text.TextPosition;

import javax.imageio.ImageIO;
import java.awt.geom.Rectangle2D;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Preserve the reading order on dense two-column pages. Render only pages with no usable text layer. */
final class ResumePageReader extends PDFTextStripper {
    private final List<TextPosition> letters=new ArrayList<>();
    private ResumePageReader(int number) throws IOException {
        setStartPage(number);
        setEndPage(number);
        setSortByPosition(true);
        setLineSeparator("\n");
    }
    @Override protected void writeString(String text,List<TextPosition> positions)throws IOException{
        for(var g:positions)if(!g.getUnicode().isBlank())letters.add(g);
        super.writeString(text,positions);
    }

    static String read(PDDocument doc,List<String> warnings)throws IOException{
        var result=new StringBuilder();
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(55);
        for(int index=0;index<doc.getNumberOfPages();index++){
            var page=doc.getPage(index);
            var reader=new ResumePageReader(index+1);
            String text=reader.getText(doc).strip();
            String label="第 "+(index+1)+" 页";
            if(text.isBlank()||reader.letters.size()<20&&hasImage(page)){
                if(page.hasContents()&&(hasImage(page)||text.isBlank())){
                    String scanned="";
                    try{scanned=recognize(doc,index,deadline);}
                    catch(IOException ex){/* An unavailable engine must not discard other pages. */}
                    if(scanned.isBlank())warnings.add(label+"未能识别，请核对是否缺页并手动补充。");
                    else {
                        text=scanned;
                        warnings.add(label+"使用本地文字识别，请复核姓名、日期、数字和段落顺序。");
                    }
                }
            }else if(page.getRotation()==0){
                String columns=reader.columns(page);
                if(columns!=null){
                    text=columns;
                    warnings.add(label+"识别为双栏，已按左栏、右栏排列，请核对跨栏标题。");
                }
            }
            if(!text.isBlank())result.append(text).append('\n');
        }
        return result.toString().strip();
    }
    private static boolean hasImage(PDPage page){
        var resources=page.getResources();
        if(resources!=null)for(var id:resources.getXObjectNames())if(resources.isImageXObject(id))return true;
        return false;
    }
    private String columns(PDPage page)throws IOException{
        float width=page.getCropBox().getWidth(),height=page.getCropBox().getHeight();
        if(letters.size()<240||width<200||height<200)return null;
        // Require an unbroken gutter and at least 8 rows on each side with different baselines.
        // Aligned date/company grids and centred headers retain PDFBox's original order.
        for(int i=26;i<=70;i++){
            float cut=i*width/100,margin=width*.013f;
            Set<Integer> left=new HashSet<>(),right=new HashSet<>();
            boolean clear=true;
            for(var g:letters){
                float x=g.getX(),end=x+g.getWidth();
                if(x<cut+margin&&end>cut-margin){clear=false;break;}
                (x<cut?left:right).add(Math.round(g.getY()/5));
            }
            if(!clear||Math.min(left.size(),right.size())<8)continue;
            var shared=new HashSet<>(left);
            shared.retainAll(right);
            if(shared.size()>=Math.min(left.size(),right.size())*.8)continue;
            var stripper=new PDFTextStripperByArea();
            stripper.setSortByPosition(true);
            stripper.setLineSeparator("\n");
            stripper.addRegion("left",new Rectangle2D.Float(0,0,cut,height));
            stripper.addRegion("right",new Rectangle2D.Float(cut,0,width-cut,height));
            stripper.extractRegions(page);
            String a=stripper.getTextForRegion("left").strip(),b=stripper.getTextForRegion("right").strip();
            if(Math.min(a.length(),b.length())<60||a.replaceAll("\\s","").length()+b.replaceAll("\\s","").length()<letters.size()*.98)continue;
            return a+"\n"+b;
        }
        return null;
    }

    private static String recognize(PDDocument doc,int index,long deadline)throws IOException{
        if(System.nanoTime()>=deadline)return "";
        String engine=System.getenv("GETJOBS_TESSERACT");
        boolean windows=System.getProperty("os.name","").startsWith("Windows");
        if(!windows&&(engine==null||engine.isBlank()))engine="tesseract";
        var box=doc.getPage(index).getCropBox();
        float size=Math.max(box.getWidth(),box.getHeight());
        if(!Float.isFinite(size)||size<2||size>16000)return "";
        Path directory=Files.createTempDirectory("resume-page-");
        Path image=directory.resolve("page.png"),out=directory.resolve("text.txt");
        Process process=null;
        try{
            var renderer=new PDFRenderer(doc);
            renderer.setSubsamplingAllowed(true);
            var bitmap=renderer.renderImage(index,Math.min(3f,2400f/size));
            try{ImageIO.write(bitmap,"png",image.toFile());}finally{bitmap.flush();}
            ProcessBuilder builder;
            if(engine!=null&&!engine.isBlank()){
                builder=new ProcessBuilder(engine,image.toString(),"stdout","-l","chi_sim+eng");
            }else{
                String script;
                try(var resource=ResumePageReader.class.getResourceAsStream("/resume-ocr.ps1")){
                    if(resource==null)return "";
                    script=new String(resource.readAllBytes(),StandardCharsets.UTF_8);
                }
                String shell=Path.of(System.getenv("SystemRoot"),"System32","WindowsPowerShell","v1.0","powershell.exe").toString();
                builder=new ProcessBuilder(shell,"-NoProfile","-NonInteractive","-Command",script);
                builder.environment().put("GETJOBS_OCR_PAGE",image.toString());
            }
            process=builder.redirectError(ProcessBuilder.Redirect.DISCARD).redirectOutput(out.toFile()).start();
            if(!process.waitFor(Math.max(1,Math.min(18000,TimeUnit.NANOSECONDS.toMillis(deadline-System.nanoTime()))),TimeUnit.MILLISECONDS)
                    ||process.exitValue()!=0||Files.size(out)>512000)return "";
            return Files.readString(out,StandardCharsets.UTF_8).strip().replaceAll("(?<=\\p{IsHan})[ \\t]+(?=\\p{IsHan})","");
        }catch(InterruptedException ex){Thread.currentThread().interrupt();return "";}
        finally{
            if(process!=null&&process.isAlive()){
                process.destroyForcibly();
                try{process.waitFor(2,TimeUnit.SECONDS);}catch(InterruptedException ex){Thread.currentThread().interrupt();}
            }
            try{Files.deleteIfExists(image);}finally{Files.deleteIfExists(out);Files.deleteIfExists(directory);}
        }
    }
}
