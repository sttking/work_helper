package com.daquv.quviagent.announcement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;

import com.daquv.quviagent.contract.AnnouncementsApi;
import com.daquv.quviagent.group.GroupRows;
import com.daquv.quviagent.identity.TestPeople;
import com.daquv.quviagent.permission.TestPermissions;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * invariant — the console's Announcement is read by everyone signed in and written only by a holder of its Permission (System
 * Admin from the start), each write leaving one Audit Log line without the words; the live one and the update history
 * answer in quvi-data's shape; and at most one Announcement is live.
 *
 * Rule: ANN-C1, ANN-I1, ANN-I2
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestPeople.Identity.class)
class AnnouncementApiTest {

    private static final String SAM = "Bearer t|sam";
    private static final String BO = "Bearer t|bo";
    private static final String ADA = "Bearer t|ada";
    private static final AtomicLong NANOS = new AtomicLong();

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ObjectMapper json;
    @Autowired
    private Announcements announcements;

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM quring_text_store WHERE entity_type = 'announcement'");
        jdbc.update("DELETE FROM quring_audit_log");
        TestPermissions.clear(jdbc);
        TestPermissions.role(jdbc, "sam", "SYSTEM_ADMIN");
        TestPermissions.grantAll(jdbc, "sam");
        TestPermissions.grant(jdbc, "ada", AnnouncementPermissions.ANNOUNCEMENT_WRITE);
        TestPermissions.account(jdbc, "bo");
        // 캐시가 앞 시험의 목록을 들고 있지 않게 — 부를 때마다 TTL 이 지난 것으로 본다. 시계는 시험 사이에도 앞으로만 간다.
        announcements.nanoClock = () -> NANOS.addAndGet(TimeUnit.MILLISECONDS.toNanos(Announcements.CACHE_MILLIS + 1));
    }

    private MockHttpServletResponse send(String method, String path, String auth, String body) throws Exception {
        var request = method.equals("GET") ? get(path) : post(path).contentType(MediaType.APPLICATION_JSON)
                .content(body == null ? "{}" : body);
        if (auth != null) {
            request.header(HttpHeaders.AUTHORIZATION, auth);
        }
        return mvc.perform(request).andReturn().getResponse();
    }

    private JsonNode body(MockHttpServletResponse response) throws Exception {
        return json.readTree(response.getContentAsString());
    }

    private void assertShape(Class<?> type, JsonNode body) throws Exception {
        assertThat(json.readTree(json.writeValueAsString(json.treeToValue(body, type)))).isEqualTo(body);
    }

    private static String at(Instant instant) {
        return instant.truncatedTo(ChronoUnit.SECONDS).toString();
    }

    @Test
    void everyoneSignedInReadsTheLiveOneAndTheUpdateHistoryInQuvisShape() throws Exception {
        assertThat(send("GET", "/api/announcement", null, null).getStatus()).isEqualTo(401);
        assertThat(send("GET", "/api/announcement/updates", null, null).getStatus()).isEqualTo(401);
        assertThat(body(send("GET", "/api/announcement", BO, null))).as("none live").isEqualTo(json.readTree("{}"));

        long notes = body(send("POST", "/api/admin/announcement-groups", SAM,
                "{\"name\":\"Release notes\",\"collectInUpdates\":true}")).path("id").asLong();
        long other = body(send("POST", "/api/admin/announcement-groups", SAM, "{\"name\":\"Maintenance\"}"))
                .path("id").asLong();
        Instant now = Instant.now();
        String end = at(now.plus(1, ChronoUnit.HOURS));
        MockHttpServletResponse live = send("POST", "/api/admin/announcements", SAM, "{\"groupId\":" + notes
                + ",\"level\":\"warning\",\"message\":\"  Updated tonight  \",\"endsAt\":\"" + end + "\"}");
        assertThat(live.getStatus()).isEqualTo(200);
        assertShape(AnnouncementsApi.AnnouncementItem.class, body(live));
        send("POST", "/api/admin/announcements", SAM, "{\"groupId\":" + notes + ",\"message\":\"Later\",\"startsAt\":\""
                + at(now.plus(2, ChronoUnit.HOURS)) + "\"}");
        send("POST", "/api/admin/announcements", SAM, "{\"groupId\":" + other + ",\"message\":\"Not collected\","
                + "\"startsAt\":\"" + at(now.plus(3, ChronoUnit.HOURS)) + "\"}");

        JsonNode current = body(send("GET", "/api/announcement", BO, null));
        assertShape(AnnouncementsApi.Announcement.class, current);
        assertThat(current.path("message").asText()).isEqualTo("Updated tonight");
        assertThat(current.path("level").asText()).isEqualTo("warning");
        assertThat(current.path("expiresAt").asText()).isEqualTo(end);
        assertThat(current.path("updatedAt").asText()).isEqualTo(body(live).path("updatedAt").asText());
        assertThat(current.has("updatedBy")).as("the banner names nobody").isFalse();

        JsonNode updates = body(send("GET", "/api/announcement/updates", BO, null));
        assertShape(AnnouncementsApi.UpdateNoteList.class, updates);
        assertThat(updates.path("items")).as("only a collected group's, and not the scheduled one").hasSize(1);
        assertThat(updates.path("items").get(0).path("groupName").asText()).isEqualTo("Release notes");
        assertThat(updates.path("items").get(0).path("message").asText()).isEqualTo("Updated tonight");

        // 그룹을 지우면 그 공지는 남되 업데이트 내역에서 빠진다.
        assertThat(send("POST", "/api/admin/announcement-groups/" + notes + "/delete", SAM, null).getStatus())
                .isEqualTo(204);
        assertThat(body(send("GET", "/api/announcement/updates", BO, null)).path("items")).isEmpty();
        assertThat(body(send("GET", "/api/announcement", BO, null)).path("message").asText())
                .isEqualTo("Updated tonight");
    }

    /** Rule: PID-I43 */
    @Test
    void aMemberOfAGroupThatTurnedAnnouncementsOffReadsNeitherTheLiveOneNorTheHistory() throws Exception {
        GroupRows.clear(jdbc);
        long guests = GroupRows.group(jdbc, "Guests");
        GroupRows.member(jdbc, guests, "bo");
        GroupRows.restrict(jdbc, guests, "FEATURE_OFF", "ANNOUNCEMENTS");
        try {
            for (String path : List.of("/api/announcement", "/api/announcement/updates")) {
                assertThat(send("GET", path, BO, null).getStatus()).as(path).isEqualTo(403);
                assertThat(send("GET", path, ADA, null).getStatus()).as(path).isEqualTo(200);
            }
            assertThat(body(send("GET", "/api/me", BO, null)).path("featuresOff").toString())
                    .isEqualTo("[\"ANNOUNCEMENTS\"]");
            assertThat(body(send("GET", "/api/me", ADA, null)).has("featuresOff")).isFalse();
        } finally {
            GroupRows.clear(jdbc);
        }
    }

    @Test
    void onlyAHolderOfThePermissionListsOrWritesAndEveryWriteIsOneAuditLine() throws Exception {
        for (String[] call : List.of(new String[] {"GET", "/api/admin/announcements"},
                new String[] {"POST", "/api/admin/announcements"}, new String[] {"POST", "/api/admin/announcements/1"},
                new String[] {"POST", "/api/admin/announcements/1/end"},
                new String[] {"POST", "/api/admin/announcements/1/delete"},
                new String[] {"GET", "/api/admin/announcement-groups"},
                new String[] {"POST", "/api/admin/announcement-groups"},
                new String[] {"POST", "/api/admin/announcement-groups/1"},
                new String[] {"POST", "/api/admin/announcement-groups/1/delete"})) {
            assertThat(send(call[0], call[1], null, "{\"message\":\"x\",\"name\":\"x\"}").getStatus())
                    .as(call[1]).isEqualTo(401);
            MockHttpServletResponse refused = send(call[0], call[1], BO, "{\"message\":\"x\",\"name\":\"x\"}");
            assertThat(refused.getStatus()).as(call[1]).isEqualTo(403);
            assertThat(body(refused).path("code").asText()).isEqualTo("auth.forbidden");
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_audit_log WHERE verb = 'PERMISSION_REFUSED'"
                + " AND actor = 'bo' AND target = 'quring.announcement.write'", Integer.class)).isEqualTo(9);
        assertThat(body(send("GET", "/api/announcement", BO, null))).as("nothing was written").isEqualTo(json.readTree("{}"));

        // Custom Role 로 받은 사람도 쓴다.
        long group = body(send("POST", "/api/admin/announcement-groups", ADA, "{\"name\":\"Ops\"}")).path("id").asLong();
        assertThat(send("POST", "/api/admin/announcement-groups/" + group, ADA, "{\"name\":\"Ops 2\"}").getStatus())
                .isEqualTo(200);
        long id = body(send("POST", "/api/admin/announcements", ADA, "{\"message\":\"Now\"}")).path("id").asLong();
        assertThat(send("POST", "/api/admin/announcements/" + id, ADA, "{\"message\":\"Now, changed\"}").getStatus())
                .isEqualTo(200);
        assertThat(send("POST", "/api/admin/announcements/" + id + "/end", ADA, null).getStatus()).isEqualTo(200);
        assertThat(send("POST", "/api/admin/announcements/" + id + "/delete", ADA, null).getStatus()).isEqualTo(204);
        assertThat(send("POST", "/api/admin/announcement-groups/" + group + "/delete", ADA, null).getStatus())
                .isEqualTo(204);
        assertThat(send("POST", "/api/admin/announcements/" + id + "/delete", ADA, null).getStatus())
                .as("a write that does nothing").isEqualTo(404);
        assertShape(AnnouncementsApi.AnnouncementRowList.class, body(send("GET", "/api/admin/announcements", SAM, null)));
        assertShape(AnnouncementsApi.AnnouncementGroupList.class,
                body(send("GET", "/api/admin/announcement-groups", SAM, null)));

        assertThat(jdbc.queryForList("SELECT target || ' ' || reason FROM quring_audit_log"
                + " WHERE verb = 'ANNOUNCEMENT_CHANGED' AND actor = 'ada' AND allowed = 1 ORDER BY logged_at", String.class))
                .as("a write that did nothing leaves no line").containsExactlyInAnyOrder(
                        "announcement-group:" + group + " create", "announcement-group:" + group + " update",
                        "announcement:" + id + " create", "announcement:" + id + " update", "announcement:" + id + " end",
                        "announcement:" + id + " delete", "announcement-group:" + group + " delete");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_audit_log WHERE reason LIKE '%Now%'"
                + " OR target LIKE '%Now%'", Integer.class)).as("the words are not in the log").isZero();
    }

    @Test
    void twoAnnouncementsAreNeverLiveAtOnce() throws Exception {
        Instant now = Instant.now();
        long first = body(send("POST", "/api/admin/announcements", SAM, "{\"message\":\"First\",\"endsAt\":\""
                + at(now.plus(2, ChronoUnit.HOURS)) + "\"}")).path("id").asLong();
        MockHttpServletResponse overlapping = send("POST", "/api/admin/announcements", SAM,
                "{\"message\":\"Second\",\"startsAt\":\"" + at(now.plus(1, ChronoUnit.HOURS)) + "\"}");
        assertThat(overlapping.getStatus()).isEqualTo(409);
        assertThat(body(overlapping).path("code").asText()).isEqualTo("announcement.conflict");
        assertThat(body(overlapping).path("message").asText()).contains("#" + first);
        assertThat(body(send("GET", "/api/admin/announcements", SAM, null)).path("items")).hasSize(1);

        assertThat(send("POST", "/api/admin/announcements", SAM, "{\"message\":\"Third\",\"startsAt\":\""
                + at(now.plus(2, ChronoUnit.HOURS)) + "\"}").getStatus()).as("a span starting at the end").isEqualTo(200);
        MockHttpServletResponse bad = send("POST", "/api/admin/announcements", SAM,
                "{\"message\":\"x\",\"level\":\"danger\"}");
        assertThat(bad.getStatus()).isEqualTo(400);
        assertThat(body(bad).path("code").asText()).isEqualTo("announcement.invalidValue");
        assertThat(send("POST", "/api/admin/announcements", SAM, "{\"message\":\"   \"}").getStatus()).isEqualTo(400);
        assertThat(send("POST", "/api/admin/announcements", SAM, "{\"message\":\"x\",\"groupId\":99}").getStatus())
                .isEqualTo(404);
    }
}
