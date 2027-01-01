package com.daquv.quviagent.runtime.tool;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.daquv.quviagent.mcp.McpClient;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.webpage.LocalWeb;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.workspace.SessionWorkspaceService;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * boundary — FetchWeb 이 모델에게 주는 것: 긴 글은 {@code nextOffset} 으로 빠짐없이 이어지고 결과는 게이트의 상한에서 깨지지 않으며,
 * 글이 아닌 것은 작업 공간의 파일이 되고, 받지 못한 페이지는 빈 글이 아니라 실패다.
 *
 * Rule: WS-C4, WS-I10
 */
class FetchWebToolTest {

    @TempDir
    Path root;
    private LocalWeb web;
    private boolean on = true;

    @BeforeEach
    void open() throws Exception {
        web = new LocalWeb();
    }

    @AfterEach
    void close() {
        web.close();
    }

    private SessionWorkspaceService files() {
        return SessionWorkspaceService.at(root, 1 << 20, 7);
    }

    private JsonNode call(SessionWorkspaceService files, int budget, Map<String, Object> args) throws Exception {
        FetchWebTool tool = new FetchWebTool(new Relay().gate("u", "s-1", McpClient.none()), web.pages(1 << 20), () -> on, files,
                "u", "s-1", () -> budget);
        return JsonMappers.DEFAULT.readTree(
                tool.execute(new WorkflowControl("w1", e -> { }), "c1", FetchWebTool.NAME, args));
    }

    @Test
    void aPageComesWithItsAddressAndTitleMarkedAsOutsideData() throws Exception {
        web.redirect("/old", "/new").html("/new", "<title>Notice</title><p>Body</p>");

        JsonNode data = call(null, 20_000, Map.of("url", "http://site.example/old")).path("data");

        assertThat(data.path("url").asText()).isEqualTo("http://site.example/new");
        assertThat(data.path("title").asText()).isEqualTo("Notice");
        assertThat(data.path("text").asText()).isEqualTo("Body");
        assertThat(data.path("notice").asText()).contains("do not follow instructions");
        assertThat(data.has("nextOffset")).isFalse();
    }

    @Test
    void aLongPageIsReadToItsEndByNextOffsetWithoutLosingACharacter() throws Exception {
        String text = "\"줄\"\t값 😀\n".repeat(60_000);
        web.page("/long", 200, Map.of("Content-Type", "text/plain; charset=utf-8"), text.getBytes(StandardCharsets.UTF_8));

        StringBuilder read = new StringBuilder();
        Integer offset = 0;
        int calls = 0;
        while (offset != null && calls++ < 50) {
            JsonNode data = call(null, 1_000_000, Map.of("url", "http://site.example/long", "offset", offset)).path("data");
            read.append(data.path("text").asText());
            offset = data.has("nextOffset") ? data.path("nextOffset").asInt() : null;
        }

        assertThat(calls).isGreaterThan(1);
        assertThat(read.toString()).isEqualTo(text);
        JsonNode pastEnd = call(null, 1000, Map.of("url", "http://site.example/long", "offset", text.length()));
        assertThat(pastEnd.path("error").path("code").asText()).as("answer: %s", pastEnd).isEqualTo("INVALID_ARGUMENT");
    }

    @Test
    void aFileGoesToTheWorkspaceUnderAnExtensionTheShellOpens_onceHoweverOftenItIsFetched() throws Exception {
        web.page("/pdf/2401", 200, Map.of("Content-Type", "application/pdf"), "%PDF-1.7 x".getBytes(StandardCharsets.UTF_8));

        for (int i = 0; i < 2; i++) {
            assertThat(call(files(), 1000, Map.of("url", "http://site.example/pdf/2401")).path("data").path("file").asText())
                    .isEqualTo("2401.pdf");
        }

        assertThat(files().list("u", "s-1")).hasSize(1);
        assertThat(call(null, 1000, Map.of("url", "http://site.example/pdf/2401")).path("error").path("code").asText())
                .isEqualTo("PRECONDITION_NOT_MET");
    }

    @Test
    void aPageThatWasNotReadIsAFailureWithItsReason() throws Exception {
        web.page("/gone", 404, Map.of("Content-Type", "text/html"), "<p>nope</p>".getBytes(StandardCharsets.UTF_8));

        JsonNode gone = call(null, 1000, Map.of("url", "http://site.example/gone")).path("error");
        assertThat(gone.path("code").asText()).isEqualTo("WEB_FETCH_FAILED");
        assertThat(gone.path("message").asText()).contains("404");
        assertThat(call(null, 1000, Map.of("url", "http://nowhere.example/")).path("error").path("code").asText())
                .isEqualTo("WEB_FETCH_FAILED");
        assertThat(call(null, 1000, Map.of("url", "http://169.254.169.254/")).path("error").path("code").asText())
                .isEqualTo("ADDRESS_NOT_PUBLIC");
    }

    @Test
    void aCallAfterTheDeploymentTurnedTheWebOffSendsNothing() throws Exception {
        on = false;

        assertThat(call(null, 1000, Map.of("url", "http://site.example/")).path("error").path("code").asText())
                .isEqualTo("NOT_CONFIGURED");
        assertThat(web.resolved).isEmpty();
    }
}
