package com.daquv.quvi.service.notification;

import com.daquv.quvi.config.PublicBaseUrl;
import com.daquv.quvi.service.download.DownloadLinkSigner;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultRowsService;
import com.daquv.quvi.service.nl2sql.Nl2sqlRowsFileService;
import com.daquv.quvi.service.workspace.SessionWorkspaceService;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.UUID;

/**
 * 알림 메일 끝에 다는 파일 링크 — 근거 답의 행 전부와, agent 가 만든 파일. 링크는 대상만 가리키고, 여는 사람은 로그인한 그
 * Universe 사람이어야 한다(결과 파일 링크와 같다).
 */
@Component
public class NotificationDownloadLinks {

    private final DownloadLinkSigner signer;
    private final Nl2sqlResultRowsService rowsService;
    private final SessionWorkspaceService workspace;
    private final String baseUrl;

    public NotificationDownloadLinks(DownloadLinkSigner signer, Nl2sqlResultRowsService rowsService,
                                     SessionWorkspaceService workspace,
                                     PublicBaseUrl publicBaseUrl) {
        this.signer = signer;
        this.rowsService = rowsService;
        this.workspace = workspace;
        this.baseUrl = publicBaseUrl.value();
    }

    /**
     * 근거 답의 행 전부를 받는 링크. 다시 돌릴 수 없는 답이면 링크 없이 — 그런 답은 물은 사람만 받는데, 메일은 받는 사람마다
     * 링크를 숨길 수 없어 대부분에게 열리지 않는 링크가 된다. 소스가 앞 행만 준 답도 링크 없이 — 누구에게나 거부된다.
     */
    public NotificationContent.Downloads rows(String workflowId, int index) {
        if (!rowsService.rereadable(workflowId, index) || rowsService.sourceCut(workflowId, index)) {
            return new NotificationContent.Downloads(null, null, null, null);
        }
        return new NotificationContent.Downloads(
                baseUrl + "/files/rows/" + signer.rowsToken(workflowId, index, Nl2sqlRowsFileService.XLSX),
                baseUrl + "/files/rows/" + signer.rowsToken(workflowId, index, Nl2sqlRowsFileService.CSV), null, null);
    }

    /**
     * 부른 쪽이 보낸 파일의 사본을 부른 사람 이름의 작업 공간에 두고 그것을 여는 링크를 낸다. 보낼 때마다 새 자리라 뒤의 어떤 쓰기도
     * 이미 나간 링크의 파일을 바꾸지 않는다.
     *
     * @throws IllegalArgumentException 쓸 수 없는 이름, 상한 초과, 작업 공간을 끈 배포
     */
    public File keepFile(Long universeId, String userId, String name, byte[] bytes) {
        if (!workspace.isActive()) {
            throw new IllegalArgumentException("this deployment keeps no files");
        }
        String sessionId = "notified-" + UUID.randomUUID();
        try {
            SessionWorkspaceService.Entry e = workspace.write(userId, sessionId, name, bytes);
            return new File(fileName(e.name()), baseUrl + "/files/notified/" + signer.notifiedToken(universeId, userId,
                    sessionId, e.name(), e.sizeBytes(), e.modifiedAt().toEpochMilli()), sessionId);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** 아무에게도 링크가 나가지 않은 사본을 지운다. */
    public void discardFile(String userId, File file) {
        workspace.deleteSession(userId, file.sessionId());
    }

    private static String fileName(String path) {
        return path.substring(path.lastIndexOf('/') + 1);
    }

    /** @param sessionId 사본이 놓인 작업 공간 — {@link #discardFile} 이 지울 자리 */
    public record File(String name, String url, String sessionId) {
    }
}
