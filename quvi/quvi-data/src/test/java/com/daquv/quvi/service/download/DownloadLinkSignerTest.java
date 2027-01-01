package com.daquv.quvi.service.download;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 결과 파일 링크는 quvi-data 가 서명한 그 대상 하나만, 낸 뒤 7일까지만 가리킨다. 대상을 바꾼 링크·다른 키로
 *          서명한 링크·만료된 링크는 열리지 않는다.
 *
 * Rule: AR-C15
 */
class DownloadLinkSignerTest {

    private static final Instant NOW = Instant.parse("2026-10-18T00:00:00Z");
    private static final byte[] KEY = new byte[32];

    private static DownloadLinkSigner at(Instant now, byte[] key) {
        return new DownloadLinkSigner(key, Clock.fixed(now, ZoneOffset.UTC));
    }

    @Test
    void aLinkOpensExactlyWhatWasSigned() {
        DownloadLinkSigner signer = at(NOW, KEY);

        DownloadLinkSigner.Claims rows = signer.verify(signer.rowsToken("wf-1", 2, "xlsx")).orElseThrow();

        assertThat(rows.kind()).isEqualTo(DownloadLinkSigner.KIND_ROWS);
        assertThat(rows.workflowId()).isEqualTo("wf-1");
        assertThat(rows.index()).isEqualTo(2);
        assertThat(rows.format()).isEqualTo("xlsx");
    }

    @Test
    void aWorkspaceLinkOpensExactlyOneFileOfOneWorkspace() {
        DownloadLinkSigner signer = at(NOW, KEY);

        DownloadLinkSigner.Claims c = signer.verify(signer.workspaceToken("u1", "s-1", "outputs/a.xlsx")).orElseThrow();

        assertThat(c.kind()).isEqualTo(DownloadLinkSigner.KIND_WORKSPACE);
        assertThat(c.userId()).isEqualTo("u1");
        assertThat(c.sessionId()).isEqualTo("s-1");
        assertThat(c.file()).isEqualTo("outputs/a.xlsx");
    }

    @Test
    void aLinkWhoseTargetWasEditedDoesNotOpen() {
        DownloadLinkSigner signer = at(NOW, KEY);
        String token = signer.rowsToken("wf-1", 2, "csv");
        String other = signer.rowsToken("wf-2", 2, "csv");
        // 남의 서명에 내 대상을 붙인다
        String spliced = token.substring(0, token.indexOf('.')) + other.substring(other.indexOf('.'));
        String edited = Base64.getUrlEncoder().withoutPadding().encodeToString(
                new String(Base64.getUrlDecoder().decode(token.substring(0, token.indexOf('.'))))
                        .replace("wf-1", "wf-9").getBytes()) + token.substring(token.indexOf('.'));

        assertThat(signer.verify(spliced)).isEmpty();
        assertThat(signer.verify(edited)).isEmpty();
        assertThat(signer.verify("garbage")).isEmpty();
        assertThat(signer.verify(null)).isEmpty();
    }

    @Test
    void aLinkSignedWithAnotherKeyDoesNotOpen() {
        byte[] otherKey = new byte[32];
        otherKey[0] = 1;

        assertThat(at(NOW, KEY).verify(at(NOW, otherKey).rowsToken("wf-1", 0, "csv"))).isEmpty();
    }

    @Test
    void aLinkStaysOpenSevenDaysAndThenCloses() {
        String token = at(NOW, KEY).rowsToken("wf-1", 0, "csv");

        assertThat(at(NOW.plus(Duration.ofDays(7)).minusSeconds(1), KEY).verify(token)).isPresent();
        assertThat(at(NOW.plus(Duration.ofDays(7)), KEY).verify(token)).isEmpty();
    }
}
