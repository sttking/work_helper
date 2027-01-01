package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.sl.BranchListResponse;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.service.sl.SlVersionService;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — a Branch named on a data connection's URL or in StartEvalRun resolves to one open Branch or none:
 * a name written exactly as a Branch's wins, a name that matches one Branch only when case is ignored resolves to it, and
 * a name that matches several only when case is ignored is refused with their exact names rather than read as the first.
 * A later request whose URL spells the name differently is another connection's.
 *
 * Rule: MSF-ID15
 */
class ABranchIsNamedExactlyOrRefusedTest {

    private static final Long UNIVERSE = 1L;
    private static final Set<QuviRole> CURATOR = Set.of(QuviRole.SL_EDITOR);

    @Test
    void anExactSpellingWinsOverOneThatDiffersInCase() {
        McpBranchRead read = over(branch(20L, "Fix-Sales"), branch(21L, "fix-sales"));

        assertThat(read.resolve("fix-sales", UNIVERSE, CURATOR).pin().versionId()).isEqualTo(21L);
        assertThat(read.resolve("Fix-Sales", UNIVERSE, CURATOR).pin().versionId()).isEqualTo(20L);
    }

    @Test
    void severalMatchesThatDifferOnlyInCaseAreRefusedByName() {
        McpBranchRead read = over(branch(20L, "Fix-Sales"), branch(21L, "fix-sales"));

        McpBranchRead.Resolution r = read.resolve("FIX-SALES", UNIVERSE, CURATOR);

        assertThat(r.pin()).isNull();
        assertThat(r.refusal()).contains("'Fix-Sales'").contains("'fix-sales'").contains("exactly");
    }

    @Test
    void aSingleMatchIgnoringCaseResolves() {
        McpBranchRead read = over(branch(20L, "fix-sales"));

        assertThat(read.resolve("FIX-SALES", UNIVERSE, CURATOR).pin().name()).isEqualTo("fix-sales");
    }

    @Test
    void aLaterUrlSpelledDifferentlyIsAnotherConnection() {
        McpSession session = new McpSession("s1", McpSurface.DATA, "u1", UNIVERSE, 0L);
        session.readBranch(new McpBranchRead.Pin(21L, "fix-sales"), "fix-sales");

        assertThat(McpBranchRead.sameConnection(session, url("fix-sales"))).isTrue();
        assertThat(McpBranchRead.sameConnection(session, url("FIX-SALES"))).isFalse();
        assertThat(McpBranchRead.sameConnection(session, new MockHttpServletRequest("POST", "/mcp/data"))).isFalse();
    }

    private static MockHttpServletRequest url(String branch) {
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/mcp/data");
        req.setQueryString("branch=" + branch);
        req.addParameter("branch", branch);
        return req;
    }

    private static McpBranchRead over(LayerVersion... open) {
        SlVersionService versions = mock(SlVersionService.class);
        when(versions.listBranchesForUniverse(eq(UNIVERSE), any()))
                .thenReturn(BranchListResponse.builder().branches(List.of(open)).build());
        return new McpBranchRead(versions);
    }

    private static LayerVersion branch(Long id, String name) {
        LayerVersion v = mock(LayerVersion.class);
        when(v.getVersionId()).thenReturn(id);
        when(v.getBranchName()).thenReturn(name);
        when(v.getUniverseId()).thenReturn(UNIVERSE);
        when(v.getStatus()).thenReturn(LayerVersionStatus.ACTIVE);
        return v;
    }
}
