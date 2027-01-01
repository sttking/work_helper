package com.daquv.quvi.service.workspace;

import java.nio.charset.StandardCharsets;

import org.springframework.http.MediaType;

/** 작업 공간 파일을 내려받을 때의 Content-Type — 확장자로 정하고, 모르면 바이트 그대로. */
public final class WorkspaceMediaTypes {

    private WorkspaceMediaTypes() {}

    public static MediaType of(String filename) {
        return switch (WorkspaceFileKinds.extensionOf(filename)) {
            case "csv", "tsv" -> new MediaType("text", "csv", StandardCharsets.UTF_8);
            case "txt", "md", "sql", "yaml", "yml", "log" -> new MediaType("text", "plain", StandardCharsets.UTF_8);
            case "json" -> MediaType.APPLICATION_JSON;
            case "xlsx" -> MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
            case "docx" -> MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.wordprocessingml.document");
            case "pptx" -> MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.presentationml.presentation");
            case "pdf" -> MediaType.APPLICATION_PDF;
            case "png" -> MediaType.IMAGE_PNG;
            case "jpg", "jpeg" -> MediaType.IMAGE_JPEG;
            default -> MediaType.APPLICATION_OCTET_STREAM;
        };
    }
}
