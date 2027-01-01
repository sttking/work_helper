package com.daquv.quviagent.sandbox;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import org.springframework.core.io.ClassPathResource;

import com.daquv.quviagent.workspace.DocumentConverter;
import com.daquv.quviagent.workspace.PreviewException;
import com.daquv.quviagent.workspace.PreviewException.Reason;

import lombok.extern.slf4j.Slf4j;

/** 표준 샌드박스 이미지의 LibreOffice 로 바꾼다 — 문서마다 새 컨테이너 하나({@link ContainerArgs#convertDocument}). */
@Slf4j
final class ContainerDocumentConverter implements DocumentConverter {

    /** 스크립트가 문서를 열지 못했다고 하는 코드. */
    private static final int UNREADABLE = 3;
    private static final int TIMED_OUT = 124;
    private static final int KILLED = 137;
    /** 스크립트가 이 이미지에 없는 글꼴을 말하는 줄. */
    private static final String MISSING_FONTS = "quring-missing-fonts:";
    private static final int MAX_RESULT_BYTES = 64 * 1024 * 1024;
    // 컨테이너가 뜨고 문서가 오가는 시간. 다른 박스의 docker 면 ssh 를 지난다.
    private static final Duration AROUND = Duration.ofSeconds(30);

    private final Docker docker;
    private final SandboxSettings settings;
    private final String memory;
    private final int timeoutSeconds;
    private final String script;

    ContainerDocumentConverter(Docker docker, SandboxSettings settings, String memory, int timeoutSeconds) {
        this.docker = docker;
        this.settings = settings;
        this.memory = memory;
        this.timeoutSeconds = timeoutSeconds;
        try {
            this.script = new ClassPathResource("sandbox/convert-document.sh").getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public Converted convert(Path file, Conversion conversion) {
        String seconds = String.valueOf(timeoutSeconds);
        List<String> args = switch (conversion) {
            case DOCX_TO_PDF -> List.of("docx", "MS Word 2007 XML", seconds, "pdf", "pdf");
            case PPTX_TO_PDF -> List.of("pptx", "Impress MS PowerPoint 2007 XML", seconds, "pdf", "pdf");
            case DOC_TO_PDF -> List.of("doc", "MS Word 97", seconds, "pdf", "pdf");
            case PPT_TO_PDF -> List.of("ppt", "MS PowerPoint 97", seconds, "pdf", "pdf");
            case RTF_TO_PDF -> List.of("rtf", "Rich Text Format", seconds, "pdf", "pdf");
            case XLSX_CALCULATED -> List.of("xlsx", "Calc MS Excel 2007 XML", seconds, "xlsx:Calc MS Excel 2007 XML", "xlsx");
        };
        Result out = new Result();
        DockerResult ran;
        try (InputStream in = Files.newInputStream(file)) {
            ran = docker.stream(ContainerArgs.convertDocument(settings, memory, script, args), in, out,
                    Duration.ofSeconds(timeoutSeconds).plus(AROUND));
        } catch (IOException e) {
            if (out.over) {
                throw new PreviewException(Reason.TOO_HEAVY, "the converted document is too large", e);
            }
            log.warn("document preview: the converter could not be run: {}", e.toString());
            throw new PreviewException(Reason.FAILED, "the converter could not be run", e);
        }
        if (ran.timedOut() || ran.exitCode() == TIMED_OUT || ran.exitCode() == KILLED) {
            throw new PreviewException(Reason.TOO_HEAVY, "the document took too long or too much memory to convert");
        }
        if (ran.exitCode() == UNREADABLE) {
            throw new PreviewException(Reason.BROKEN, "the document could not be opened");
        }
        byte[] made = out.bytes();
        if (!ran.ok() || made.length == 0) {
            log.warn("document preview: the converter ended with {}: {}", ran.exitCode(), ran.output());
            throw new PreviewException(Reason.FAILED, "the converter failed");
        }
        return new Converted(made, missingFonts(ran.output()));
    }

    private static List<String> missingFonts(String said) {
        return said.lines().filter(line -> line.startsWith(MISSING_FONTS)).findFirst()
                .map(line -> List.of(line.substring(MISSING_FONTS.length()).split("\t"))).orElse(List.of());
    }

    // 상한은 IOException 이어야 한다 — docker 를 부르는 쪽이 그것만 보고 프로세스를 끝낸다.
    private static final class Result extends OutputStream {
        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        private volatile boolean over;

        @Override
        public void write(int b) throws IOException {
            write(new byte[] {(byte) b}, 0, 1);
        }

        @Override
        public synchronized void write(byte[] b, int off, int len) throws IOException {
            if (bytes.size() + (long) len > MAX_RESULT_BYTES) {
                over = true;
                throw new IOException("the result is over " + MAX_RESULT_BYTES + " bytes");
            }
            bytes.write(b, off, len);
        }

        synchronized byte[] bytes() {
            return bytes.toByteArray();
        }
    }
}
