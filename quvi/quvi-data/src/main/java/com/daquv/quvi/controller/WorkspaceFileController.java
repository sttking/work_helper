package com.daquv.quvi.controller;

import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.workspace.SessionWorkspaceService;
import com.daquv.quvi.util.ContentDispositions;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 답 아래 파일 칩의 내려받기 — 칩이 실은 session·이름·크기·수정 시각을 그대로 받아 그 파일의 바이트를 준다.
 *
 * <p>작업 공간은 {@code X-Quvi-User-Id} 의 사람 아래에서만 찾는다 — 남의 session id 를 넣어도 자기 디렉토리에서
 * 찾으므로 없다. 크기·시각이 다르면(같은 이름으로 다시 썼거나 지워졌으면) 없는 것과 같은 404 다. 언제나 내려받기로만
 * 준다(attachment·nosniff) — agent 가 쓴 html 이 앱 origin 에서 열리면 로그인 session 에 닿는다.
 */
@Slf4j
@RestController
@RequestMapping("/internal/quvibot/files")
@RequiredArgsConstructor
public class WorkspaceFileController {

    private final SessionWorkspaceService workspace;

    @GetMapping
    public ResponseEntity<byte[]> download(@RequestParam String sessionId, @RequestParam String name,
                                           @RequestParam long size, @RequestParam long modifiedAt) {
        String userId = AuthContext.getCurrentUserId();
        try {
            Path file = workspace.resolveExact(userId, sessionId, name, size, modifiedAt)
                    .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
            return ResponseEntity.ok()
                    .header(HttpHeaders.CONTENT_DISPOSITION, ContentDispositions.attachment(file.getFileName().toString()))
                    .header("X-Content-Type-Options", "nosniff")
                    .cacheControl(CacheControl.noStore())
                    .contentType(MediaType.APPLICATION_OCTET_STREAM)
                    .body(Files.readAllBytes(file));
        } catch (IOException e) {
            log.warn("workspace download failed: sessionId={}, name={}: {}", sessionId, name, e.toString());
            throw new BusinessException(ExceptionMessage.NOT_FOUND);
        }
    }
}
