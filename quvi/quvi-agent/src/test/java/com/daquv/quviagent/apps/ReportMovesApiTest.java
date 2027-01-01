package com.daquv.quviagent.apps;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;

import com.daquv.quviagent.contract.AppsApi;
import com.daquv.quviagent.group.GroupRows;
import com.daquv.quviagent.identity.TestPeople;
import com.daquv.quviagent.permission.TestPermissions;
import com.daquv.quviagent.support.Ids;

/**
 * invariant — an old report address opens the app the report was moved to for a person who sees that app, and for anyone
 * else answers exactly as a report never moved: whether a report they cannot open was moved, and to which app, is not told.
 *
 * Rule: QAP-C11
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestPeople.Identity.class)
class ReportMovesApiTest {

    private static final String PREFIX = "Bearer https://idp.example/realm|";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private AppStore store;
    @Autowired
    private AppUploads uploads;
    @Autowired
    private QuringReportMoveRepository moves;

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM quring_report_move");
        jdbc.update("DELETE FROM quring_app_share_target");
        jdbc.update("DELETE FROM quring_app_share_group");
        jdbc.update("DELETE FROM quring_app");
        jdbc.update("DELETE FROM quring_text_store WHERE entity_type = 'app_bundle'");
        jdbc.update("DELETE FROM quring_app_bundle");
        TestPermissions.clear(jdbc);
        GroupRows.clear(jdbc);
        for (String id : List.of("ada", "bo")) {
            TestPermissions.account(jdbc, id);
            GroupRows.reach(jdbc, id, 1L);
        }
    }

    private MockHttpServletResponse ask(String reportId, String person) throws Exception {
        var request = get("/api/report-moves/" + reportId);
        if (person != null) {
            request.header(HttpHeaders.AUTHORIZATION, PREFIX + person);
        }
        return mvc.perform(request).andReturn().getResponse();
    }

    private void moved(long reportId, QuringReportMove.Outcome outcome, String appId) {
        moves.saveAndFlush(QuringReportMove.builder().moveId(Ids.newLong()).reportId(reportId).ownerId("ada")
                .reportTitle("Monthly sales").outcome(outcome).appId(appId)
                .movedAt(LocalDateTime.of(2026, 12, 18, 0, 0)).build());
    }

    private void adasApp(String id) {
        AppUploads.Prepared prepared = uploads.prepare(id, new AppsApi.AppInput(id, "Monthly sales", null, null, null,
                null, Map.of("index.html", "<p>hi</p>"), null, null, null));
        store.putBundle(prepared.bundle());
        store.createOwned(prepared.manifest(), prepared.bundle().hash(), "ada");
    }

    @Test
    void theOwnerOfAMovedReportIsAnsweredItsApp() throws Exception {
        adasApp("report-7");
        moved(7L, QuringReportMove.Outcome.CONVERTED, "report-7");

        MockHttpServletResponse res = ask("7", "ada");

        assertThat(res.getStatus()).isEqualTo(200);
        assertThat(res.getContentAsString()).contains("\"appId\":\"report-7\"");
    }

    @Test
    void someoneWhoDoesNotSeeTheAppIsAnsweredAsIfTheReportWasNeverMoved() throws Exception {
        adasApp("report-7");
        moved(7L, QuringReportMove.Outcome.CONVERTED, "report-7");

        MockHttpServletResponse others = ask("7", "bo");
        MockHttpServletResponse never = ask("8", "bo");

        assertThat(others.getStatus()).isEqualTo(404);
        assertThat(others.getContentAsString()).doesNotContain("report-7").isEqualTo(never.getContentAsString());
    }

    @Test
    void aFailedMoveOrAMalformedIdIsNotMovedAndNoSignInIsRefused() throws Exception {
        moved(9L, QuringReportMove.Outcome.FAILED, null);

        assertThat(ask("9", "ada").getStatus()).isEqualTo(404);
        assertThat(ask("x1", "ada").getStatus()).isEqualTo(404);
        assertThat(ask("7", null).getStatus()).isEqualTo(401);
    }
}
