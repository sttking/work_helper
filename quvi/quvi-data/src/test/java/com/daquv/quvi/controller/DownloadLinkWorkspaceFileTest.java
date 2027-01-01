package com.daquv.quvi.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.service.download.DownloadLinkSigner;
import com.daquv.quvi.service.nl2sql.Nl2sqlRowsFileService;
import com.daquv.quvi.service.workspace.SessionWorkspaceService;

/**
 * Purpose: invariant — 작업 공간 링크는 서명된 그 사람·그 대화의 그 파일 하나만, 로그인한 그 공간의 주인에게만 내준다. 링크를
 *          쥔 다른 사람·행 링크로는 열리지 않고, 파일이 지워졌으면 없는 것과 같다. 알림에 실은 파일의 링크는 그 알림의
 *          Universe 사람에게 보낸 때의 그 파일만 내준다 — 다른 Universe 사람에게는 닫혀 있고, 뒤에 다시 쓴 파일이면 없는 것과 같다.
 *
 * Rule: AR-C15
 */
class DownloadLinkWorkspaceFileTest {

    @TempDir
    Path root;

    private final DownloadLinkSigner signer = new DownloadLinkSigner(new byte[32], Clock.systemUTC());

    @BeforeEach
    void signIn() {
        UserFixtures.setAuthentication(UserFixtures.createUser("u"));
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    private final SettingService settings = mock(SettingService.class);

    private DownloadLinkController controller(SessionWorkspaceService ws) {
        return new DownloadLinkController(signer, mock(Nl2sqlRowsFileService.class), ws,
                settings);
    }

    private static String bodyOf(ResponseEntity<StreamingResponseBody> r) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        r.getBody().writeTo(out);
        return out.toString(StandardCharsets.UTF_8);
    }

    @Test
    void theLinkGivesBackThatFileWithItsNameAndType() throws Exception {
        SessionWorkspaceService ws = SessionWorkspaceService.at(root, 1024 * 1024, 7);
        ws.write("u", "s-1", "monthly report.xlsx", "x".getBytes(StandardCharsets.UTF_8));
        ws.write("u", "s-1", "other.csv", "no".getBytes(StandardCharsets.UTF_8));

        ResponseEntity<StreamingResponseBody> r = controller(ws).workspaceFile(signer.workspaceToken("u", "s-1", "outputs/monthly report.xlsx"));

        assertThat(bodyOf(r)).isEqualTo("x");
        assertThat(r.getHeaders().getContentLength()).isEqualTo(1);
        assertThat(r.getHeaders().getContentType().toString()).contains("spreadsheetml");
        assertThat(r.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION)).startsWith("attachment");
    }

    @Test
    void someoneElseHoldingTheLinkDoesNotGetTheFile() throws Exception {
        SessionWorkspaceService ws = SessionWorkspaceService.at(root, 1024 * 1024, 7);
        ws.write("u", "s-1", "a.xlsx", "x".getBytes(StandardCharsets.UTF_8));
        String link = signer.workspaceToken("u", "s-1", "outputs/a.xlsx");
        UserFixtures.setAuthentication(UserFixtures.createUser("colleague"));

        assertThatThrownBy(() -> controller(ws).workspaceFile(link)).isInstanceOf(BusinessException.class);
    }

    @Test
    void aRowsLinkOrAnotherWorkspaceDoesNotOpenIt() {
        SessionWorkspaceService ws = SessionWorkspaceService.at(root, 1024 * 1024, 7);

        assertThatThrownBy(() -> controller(ws).workspaceFile(signer.rowsToken("wf-1", 0, "csv")))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> controller(ws).workspaceFile(signer.workspaceToken("u", "s-1", "outputs/gone.xlsx")))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void aLinkNeverReachesOutsideItsOwnWorkspace() throws Exception {
        SessionWorkspaceService ws = SessionWorkspaceService.at(root, 1024 * 1024, 7);
        ws.write("victim", "s-9", "secret.csv", "secret".getBytes(StandardCharsets.UTF_8));

        assertThatThrownBy(() -> controller(ws)
                .workspaceFile(signer.workspaceToken("u", "s-1", "../../victim/s-9/outputs/secret.csv")))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void aNotifiedFileOpensForThatUniverse_asItWasSent() throws Exception {
        SessionWorkspaceService ws = SessionWorkspaceService.at(root, 1024 * 1024, 7);
        SessionWorkspaceService.Entry e = ws.write("u", "s-1", "a.xlsx", "x".getBytes(StandardCharsets.UTF_8));
        String link = signer.notifiedToken(7L, "u", "s-1", e.name(), e.sizeBytes(), e.modifiedAt().toEpochMilli());
        when(settings.universeIdOf("colleague")).thenReturn(7L);
        when(settings.universeIdOf("outsider")).thenReturn(8L);

        UserFixtures.setAuthentication(UserFixtures.createUser("colleague"));
        assertThat(bodyOf(controller(ws).notifiedFile(link))).isEqualTo("x");

        UserFixtures.setAuthentication(UserFixtures.createUser("outsider"));
        assertThatThrownBy(() -> controller(ws).notifiedFile(link)).isInstanceOf(BusinessException.class);

        UserFixtures.setAuthentication(UserFixtures.createUser("colleague"));
        ws.write("u", "s-1", "a.xlsx", "rewritten".getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> controller(ws).notifiedFile(link)).isInstanceOf(BusinessException.class);
    }
}
