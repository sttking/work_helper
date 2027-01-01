package com.daquv.quvi.controller;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.RequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.daquv.quvi.exception.GlobalExceptionHandler;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.service.workspace.SessionWorkspaceService;

/**
 * Purpose: invariant — 답 아래 파일 칩은 가리키던 그 파일이 그대로일 때만 내려받히고, 같은 이름으로 다시 쓴 뒤의 옛 칩·지워진
 *          파일·남의 session 은 없는 것과 같은 404 다(서버 오류 500 이 아니다).
 *

 */
class FileChipDownloadStatusTest {

    @TempDir
    Path root;

    private SessionWorkspaceService ws;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        ws = SessionWorkspaceService.at(root, 1024 * 1024, 7);
        mvc = MockMvcBuilders.standaloneSetup(new WorkspaceFileController(ws))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        UserFixtures.setAuthentication(UserFixtures.createUser("u"));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void aChipForTheCurrentFileDownloadsIt_andAStaleOrMissingOneIs404() throws Exception {
        SessionWorkspaceService.Entry e = ws.write("u", "s-1", "result.csv", "v1".getBytes(StandardCharsets.UTF_8));
        long at = e.modifiedAt().toEpochMilli();

        mvc.perform(chip("s-1", e.name(), e.sizeBytes(), at))
                .andExpect(status().isOk())
                .andExpect(content().bytes(Files.readAllBytes(root.resolve("u/s-1/" + e.name()))));

        mvc.perform(chip("s-1", e.name(), e.sizeBytes() + 1, at)).andExpect(status().isNotFound());
        mvc.perform(chip("s-1", e.name(), e.sizeBytes(), at - 1000)).andExpect(status().isNotFound());
        mvc.perform(chip("s-2", e.name(), e.sizeBytes(), at)).andExpect(status().isNotFound());
        mvc.perform(chip("s-1", "outputs/gone.csv", 1, at)).andExpect(status().isNotFound());
    }

    private static RequestBuilder chip(String session, String name, long size, long at) {
        return get("/internal/quvibot/files")
                .param("sessionId", session)
                .param("name", name)
                .param("size", String.valueOf(size))
                .param("modifiedAt", String.valueOf(at));
    }
}
