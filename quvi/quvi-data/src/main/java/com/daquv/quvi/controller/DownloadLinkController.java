package com.daquv.quvi.controller;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Objects;

import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.download.DownloadLinkSigner;
import com.daquv.quvi.service.nl2sql.Nl2sqlRowsFileService;
import com.daquv.quvi.service.workspace.SessionWorkspaceService;
import com.daquv.quvi.service.workspace.WorkspaceMediaTypes;
import com.daquv.quvi.util.ContentDispositions;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.web.util.matcher.AntPathRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

/**
 * 결과 파일 링크가 여는 자리 — 링크는 대상 하나를 가리키고, 신원은 로그인한 사람(web_quvi 의 위임, 앞단이 없는 배포는 신뢰하는 발급자의 token)이다. 무엇을 내줄지는 그
 * 사람의 권한으로 정한다: 행 파일은 그 답의 Universe 사람에게 그 사람의 권한으로, 작업 공간 파일은 그 공간의 주인에게만,
 * 알림에 실은 작업 공간 파일은 그 알림의 Universe 사람에게.
 */
@RestController
@RequiredArgsConstructor
public class DownloadLinkController {

    public static final RequestMatcher PATH_MATCHER = new AntPathRequestMatcher("/files/**");

    private final DownloadLinkSigner signer;
    private final Nl2sqlRowsFileService rowsFileService;
    private final SessionWorkspaceService workspace;
    private final SettingService settingService;

    @GetMapping("/files/rows/{token}")
    public ResponseEntity<StreamingResponseBody> rows(@PathVariable String token,
            @RequestHeader(value = WorkflowController.CHAT_SCREEN_HEADER, required = false) boolean chatScreen) {
        DownloadLinkSigner.Claims claims = claimsOf(token, DownloadLinkSigner.KIND_ROWS);
        // 질문한 사람이 로그인해 자기 화면에서 연 링크만 그 사람의 Permit 를 본다 — 같은 신원으로 오는 위임 호출은 그 사람의 열람이 아니다.
        return (chatScreen
                ? rowsFileService.fileForAskerAsViewer(claims.workflowId(), claims.index(), claims.format())
                : rowsFileService.fileAsViewer(claims.workflowId(), claims.index(), claims.format())).response();
    }

    /**
     * 작업 공간의 파일 하나 — 링크가 가리킨 그 파일만, 그 공간의 주인에게만. 이름은 링크 안에 서명돼 있어 요청이 바꿀 수 없다.
     */
    @GetMapping("/files/workspace/{token}")
    public ResponseEntity<StreamingResponseBody> workspaceFile(@PathVariable String token) throws IOException {
        DownloadLinkSigner.Claims claims = claimsOf(token, DownloadLinkSigner.KIND_WORKSPACE);
        // 파일은 만든 때 주인의 권한으로 채운 사본이라 다른 사람의 권한으로 다시 읽을 수 없다 — 주인만 받는다.
        if (!claims.userId().equals(AuthContext.getCurrentUserId())) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED);
        }
        Path file = workspace.resolve(claims.userId(), claims.sessionId(), claims.file())
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        return fileResponse(file);
    }

    /**
     * 알림에 실은 작업 공간 파일 — 그 알림의 Universe 사람에게, 보낸 때의 그 파일만. 알림이 이미 부른 사람의 권한으로 본 표를
     * 받는 곳에 보내므로, 같은 알림의 파일도 받는 사람의 권한으로 다시 읽지 않는다.
     */
    @GetMapping("/files/notified/{token}")
    public ResponseEntity<StreamingResponseBody> notifiedFile(@PathVariable String token) throws IOException {
        DownloadLinkSigner.Claims claims = claimsOf(token, DownloadLinkSigner.KIND_NOTIFIED);
        String me = AuthContext.getCurrentUserId();
        if (me == null || !Objects.equals(claims.universeId(), settingService.universeIdOf(me))) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED);
        }
        // 보낸 뒤 다시 쓴 파일은 그 알림이 실은 것이 아니다 — 없는 것과 같다.
        Path file = workspace.resolveExact(claims.userId(), claims.sessionId(), claims.file(), claims.sizeBytes(),
                        claims.modifiedAtMs())
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        return fileResponse(file);
    }

    // 파일을 힙에 올리지 않고 흘린다 — agent 샌드박스의 명령은 쓰기 상한(10MB) 밖에서 같은 볼륨에 쓰고, 알림 링크는 여러 사람이
    // 연다. 흘리는 동안 파일이 사라지면 응답이 끊길 뿐 다른 파일을 내주지 않는다(열기는 링크를 따라가지 않는다).
    private static ResponseEntity<StreamingResponseBody> fileResponse(Path file) throws IOException {
        String name = file.getFileName().toString();
        long size = Files.size(file);
        StreamingResponseBody body = out -> {
            try (InputStream in = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
                in.transferTo(out);
            }
        };
        return ResponseEntity.ok()
                .contentType(WorkspaceMediaTypes.of(name))
                .contentLength(size)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDispositions.attachment(name))
                .body(body);
    }

    private DownloadLinkSigner.Claims claimsOf(String token, String kind) {
        return signer.verify(token).filter(c -> kind.equals(c.kind()))
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_AUTHORIZED));
    }
}
