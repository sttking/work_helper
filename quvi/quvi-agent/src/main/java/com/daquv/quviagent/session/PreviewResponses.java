package com.daquv.quviagent.session;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.stream.Collectors;

import org.springframework.core.io.FileSystemResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.util.UriUtils;

import com.daquv.quviagent.contract.ErrorEnvelope;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.workspace.FilePreview;
import com.daquv.quviagent.workspace.FilePreviews;
import com.daquv.quviagent.workspace.PreviewException;
import com.daquv.quviagent.workspace.PreviewException.Reason;
import com.daquv.quviagent.workspace.SessionWorkspaceService;

/** 미리 보기의 응답 — 대화의 파일과 방의 파일이 같은 답을 준다. 이 사람이 그 파일을 열 수 있는지는 부르는 쪽이 먼저 본다. */
final class PreviewResponses {

    /** 문서가 부르는데 서버에 없는 글꼴 — 퍼센트로 적은 이름을 쉼표로 나눈다. */
    static final String MISSING_FONTS = "X-Quring-Missing-Fonts";

    private PreviewResponses() {
    }

    static ResponseEntity<?> of(FilePreviews previews, Path file) throws IOException {
        try {
            FilePreview preview = previews.of(file);
            ResponseEntity.BodyBuilder ok = ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store")
                    .header("X-Content-Type-Options", "nosniff");
            if (preview instanceof FilePreview.StoredPdf stored) {
                // 나눠 읽기(Range)는 Spring 이 Resource 본문에 해 준다. 판은 조각들이 같은 파일의 것인지 화면이 견주는 값이다.
                return ok.contentType(MediaType.APPLICATION_PDF).header(HttpHeaders.CONTENT_DISPOSITION, "attachment")
                        .header(SessionController.FILE_VERSION, SessionWorkspaceService.versionOf(stored.file()))
                        .body(new FileSystemResource(stored.file()));
            }
            if (preview instanceof FilePreview.Picture picture) {
                return ok.contentType(MediaType.parseMediaType(picture.mediaType()))
                        .header(HttpHeaders.CONTENT_DISPOSITION, "attachment").body(picture.bytes());
            }
            if (!(preview instanceof FilePreview.Pdf pdf)) {
                return ok.contentType(MediaType.APPLICATION_JSON).body(preview);
            }
            if (!pdf.missingFonts().isEmpty()) {
                // 이름은 문서가 정한 글이다 — 머리에 그대로 싣지 않는다.
                ok.header(MISSING_FONTS, pdf.missingFonts().stream()
                        .map(name -> UriUtils.encode(name, StandardCharsets.UTF_8)).collect(Collectors.joining(",")));
            }
            // 주소를 바로 열어도 앱의 출처에서 그려지지 않게 내려받기로 준다 — 그리는 것은 화면이다.
            return ok.contentType(MediaType.APPLICATION_PDF).header(HttpHeaders.CONTENT_DISPOSITION, "attachment").body(pdf.bytes());
        } catch (PreviewException e) {
            return refused(e, previews.maxFileBytes());
        }
    }

    static ResponseEntity<?> refused(PreviewException e, long maxBytes) {
        HttpStatus status = switch (e.reason()) {
            case TOO_LARGE -> HttpStatus.PAYLOAD_TOO_LARGE;
            case BUSY -> HttpStatus.TOO_MANY_REQUESTS;
            default -> HttpStatus.UNPROCESSABLE_ENTITY;
        };
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON)
                .body(new ErrorEnvelope(e.reason().code(), e.getMessage(), e.reason() == Reason.BUSY ? Boolean.TRUE : null,
                        e.reason() == Reason.TOO_LARGE
                                ? JsonMappers.DEFAULT.createObjectNode().put("maxBytes", maxBytes) : null));
    }
}
