package com.daquv.quviagent.workspace;

import java.nio.file.Path;
import java.util.List;

/**
 * 오피스 문서를 미리 볼 모양으로 바꾸는 곳. 문서는 남이 만든 바이너리라 구현은 이 JVM 밖의, 네트워크 없는 자리에서 연다.
 * 그런 자리가 없는 배포에는 이 bean 이 없다.
 */
public interface DocumentConverter {

    enum Conversion {
        DOCX_TO_PDF, PPTX_TO_PDF,
        /** 옛 바이너리 형식(Word·PowerPoint 97–2003)과 RTF. */
        DOC_TO_PDF, PPT_TO_PDF, RTF_TO_PDF,
        /** 값 없이 저장된 수식을 계산해 다시 쓴 xlsx. */
        XLSX_CALCULATED
    }

    /** @param missingFonts 문서가 부르는데 폭이 같은 것도 없어 다른 글꼴로 그린 것 — 줄바꿈이 원본과 다를 수 있다. 옛 형식의 것은 읽지 않아 비어 있다 */
    record Converted(byte[] bytes, List<String> missingFonts) {
    }

    /** @throws PreviewException {@code BROKEN}·{@code TOO_HEAVY}·{@code FAILED} */
    Converted convert(Path file, Conversion conversion);
}
