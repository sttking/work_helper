package com.daquv.quvi.service.nl2sql;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.config.PublicBaseUrl;
import com.daquv.quvi.dto.nl2sql.Nl2sqlResponse;
import com.daquv.quvi.service.download.DownloadLinkSigner;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Purpose: invariant — orchestrator 가 만든 파일은 응답이 나갈 때 그 사람·그 대화·그 파일 하나만 여는 서명 링크를 얻고, 링크를 만드는 데 쓴
 *          사람과 대화 식별자는 응답 본문에 실리지 않는다.
 */
class Nl2sqlMadeFilesLinkTest {

    // ':' 는 base64url 토큰에 나오지 않는다 — 서명 토큰 안에서 우연히 맞아 "새지 않았다" 확인이 실패하는 일이 없다.
    private static final String OWNER = "owner:1";
    private static final String SESSION = "sess:1";

    private final DownloadLinkSigner signer = new DownloadLinkSigner(new byte[32], Clock.systemUTC());

    @Test
    void eachMadeFileGetsALinkToItself_andTheOwnerNeverLeavesInTheBody() throws Exception {
        Nl2sqlResultRefBuilder builder = new Nl2sqlResultRefBuilder(signer, new PublicBaseUrl("https://quvi.example.com/"));
        Nl2sqlResponse response = new Nl2sqlResponse();
        response.setFiles(List.of(new Nl2sqlResponse.MadeFile("a.xlsx", 10, null, OWNER, SESSION)));

        builder.apply(response);

        Nl2sqlResponse.MadeFile file = response.getFiles().get(0);
        assertThat(file.url()).startsWith("https://quvi.example.com/files/workspace/");
        DownloadLinkSigner.Claims c = signer.verify(file.url().substring(file.url().lastIndexOf('/') + 1)).orElseThrow();
        assertThat(c.kind()).isEqualTo(DownloadLinkSigner.KIND_WORKSPACE);
        assertThat(c.userId()).isEqualTo(OWNER);
        assertThat(c.sessionId()).isEqualTo(SESSION);
        assertThat(c.file()).isEqualTo("outputs/a.xlsx");
        String body = new ObjectMapper().writeValueAsString(response);
        assertThat(body).contains("a.xlsx").contains("\"url\"").doesNotContain(OWNER).doesNotContain(SESSION);
    }
}
