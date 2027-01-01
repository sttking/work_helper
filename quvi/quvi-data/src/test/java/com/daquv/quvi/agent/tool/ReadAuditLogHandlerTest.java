package com.daquv.quvi.agent.tool;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.config.bootstrap.SeedManifest;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.controller.AuditLogController;
import com.daquv.quvi.dto.audit.AuditLogRowDto;
import com.daquv.quvi.entity.AuditLog;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.AuditLogRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.audit.AuditActionKind;
import com.daquv.quvi.service.audit.AuditOrigin;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — agent 가 읽는 Audit Log 는 그 사람이 화면에서 같은 조건으로 읽는 줄과 같다: Universe Admin 은 자기 Universe
 *          사람의 줄만 읽고, 화면을 읽는 역할이 없으면 읽지 못한다. 이어진 같은 줄은 화면처럼 한 줄로 접히되 낱낱의 줄이 남는다. 화면이
 *          조용히 버리는 모르는 범위·갈래·채널은 거절되어 "전부" 로 넓어지지 않고, 도구가 내거는 갈래와 채널은 Audit Log 가 아는 전부다.
 *          quring 의 줄이 든 token id 나 호출 id 로 거르면 그 값과 똑같은 줄만 나오고, 줄은 그 token id 와 대신 부른 client 를 보인다.
 *
 * Rule: AU-C4, AU-C16
 */
class ReadAuditLogHandlerTest extends BaseIntegrationTest {

    // 다른 시험이 만들지 않는 Universe — 행은 시험 transaction 과 함께 걷힌다.
    private static final long MINE = 987_660_001L;
    private static final long THEIRS = 987_660_002L;

    private static final String ADMIN = "rau-admin";
    private static final String COLLEAGUE = "rau-colleague";
    private static final String STRANGER = "rau-stranger";

    @Autowired private AuditLogController controller;
    @Autowired private UserRepository userRepository;
    @Autowired private AuditLogRepository auditLogRepository;

    private ReadAuditLogHandler handler;
    private String tag;

    @BeforeEach
    void twoUniverses() {
        handler = new ReadAuditLogHandler(controller);
        userRepository.save(userIn(ADMIN, MINE));
        userRepository.save(userIn(COLLEAGUE, MINE));
        userRepository.save(userIn(STRANGER, THEIRS));
        tag = "rau-" + System.nanoTime();
        line(COLLEAGUE, "POST /x", tag + "-colleague", true, null);
        line(STRANGER, "POST /x", tag + "-stranger", true, null);
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void aUniverseAdminReadsTheLinesTheScreenShowsIt() throws Exception {
        actAs(ADMIN, Set.of(QuviRole.UNIVERSE_ADMIN));

        JsonNode data = call("view", "all", "target", tag).path("data").path("body");

        assertThat(targets(data)).containsExactly(tag + "-colleague").isEqualTo(screenTargets());
        assertThat(data.path("totalElements").asLong()).isEqualTo(1L);
    }

    @Test
    void aPersonWhoCannotReadTheScreenIsRefused() throws Exception {
        actAs(ADMIN, QuviRole.expand(Set.of(QuviRole.SL_MAINTAINER)));

        assertThat(call("view", "all", "target", tag).path("error").path("code").asText())
                .isEqualTo(ToolResponse.NOT_AUTHORIZED);
    }

    @Test
    void consecutiveSameLinesFoldIntoOneAndKeepEachLine() throws Exception {
        for (int i = 0; i < 3; i++) {
            line(STRANGER, "login", tag + "-password", false, "bad credentials");
        }
        line(STRANGER, "login", tag + "-password", true, null);
        actAs(ADMIN, Set.of(QuviRole.AUDITOR));

        JsonNode data = call("view", "all", "target", tag + "-password").path("data").path("body");

        JsonNode lines = data.path("lines");
        assertThat(lines).hasSize(2);
        assertThat(lines.get(0).path("allowed").asBoolean()).isTrue();
        assertThat(lines.get(0).has("count")).isFalse();
        assertThat(lines.get(1).path("count").asInt()).isEqualTo(3);
        assertThat(lines.get(1).path("repeats")).hasSize(2);
        assertThat(data.path("totalElements").asLong()).isEqualTo(4L);
    }

    @Test
    void aTokenIdOrARequestIdFindsExactlyTheLinesThatCarryIt() throws Exception {
        String token = tag + "-jti";
        auditLogRepository.save(AuditLog.builder().actor(COLLEAGUE).action("tool.AskData").target(tag + "-first")
                .allowed(true).requestId(tag + "-call-1").tokenId(token).actingClient("quring").build());
        auditLogRepository.save(AuditLog.builder().actor(COLLEAGUE).action("tool.ExecuteSql").target(tag + "-second")
                .allowed(true).requestId(tag + "-call-2").tokenId(token).actingClient("quring").build());
        auditLogRepository.save(AuditLog.builder().actor(COLLEAGUE).action("tool.ExecuteSql").target(tag + "-other")
                .allowed(true).requestId(tag + "-call-3").tokenId(token + "-x").build());
        actAs(ADMIN, Set.of(QuviRole.AUDITOR));

        JsonNode byToken = call("view", "all", "tokenId", token).path("data").path("body");
        JsonNode byCall = call("view", "all", "requestId", tag + "-call-2").path("data").path("body");

        assertThat(targets(byToken)).containsExactlyInAnyOrder(tag + "-first", tag + "-second");
        assertThat(targets(byCall)).containsExactly(tag + "-second");
        JsonNode line = byCall.path("lines").get(0);
        assertThat(line.path("tokenId").asText()).isEqualTo(token);
        assertThat(line.path("actingClient").asText()).isEqualTo("quring");
        assertThat(line.path("requestId").asText()).isEqualTo(tag + "-call-2");
    }

    @Test
    void anActionPrefixKeepsOnlyTheLinesWhoseActionStartsWithIt() throws Exception {
        auditLogRepository.save(AuditLog.builder().actor(COLLEAGUE).action("tool.AskData").target(tag + "-ask")
                .allowed(true).build());
        auditLogRepository.save(AuditLog.builder().actor(COLLEAGUE).action("tool.ExecuteSql").target(tag + "-sql")
                .allowed(false).reason("blocked").build());
        auditLogRepository.save(AuditLog.builder().actor(COLLEAGUE).action("login").target(tag + "-login")
                .allowed(true).build());
        actAs(ADMIN, Set.of(QuviRole.AUDITOR));

        JsonNode every = call("view", "all", "actionPrefix", "tool.", "target", tag).path("data").path("body");
        JsonNode one = call("view", "all", "actionPrefix", "tool.Ask", "target", tag).path("data").path("body");

        assertThat(targets(every)).containsExactlyInAnyOrder(tag + "-ask", tag + "-sql");
        assertThat(targets(one)).containsExactly(tag + "-ask");
        assertThat(one.path("lines").get(0).path("action").asText()).isEqualTo("tool.AskData");
    }

    @Test
    void anUnknownViewKindOrChannelIsRefusedNotWidened() throws Exception {
        actAs(ADMIN, Set.of(QuviRole.AUDITOR));

        for (JsonNode r : List.of(call("view", "blocked"), call("actionKind", "LOGINS"), call("channel", "browser"),
                call("from", "yesterday"))) {
            assertThat(r.path("error").path("code").asText()).isEqualTo(ToolResponse.INVALID_ARGUMENT);
        }
    }

    @Test
    void theToolAdvertisesEveryActionKindAndChannel() throws Exception {
        JsonNode properties = JsonMappers.DEFAULT.readTree(SeedManifest.readSeededToolParameters().get("ReadAuditLog"))
                .path("properties");

        assertThat(texts(properties.path("actionKind").path("enum")))
                .containsExactlyElementsOf(Arrays.stream(AuditActionKind.values()).map(Enum::name).toList());
        assertThat(texts(properties.path("channel").path("enum"))).containsExactlyElementsOf(AuditOrigin.CHANNELS);
    }

    @SuppressWarnings("unchecked")
    private List<String> screenTargets() {
        Map<String, Object> body = controller.read(null, null, tag, null, null, null, null, null, null, null, "all", null, 0,
                50, null).getBody().getData();
        return ((List<AuditLogRowDto>) body.get("rows")).stream().map(AuditLogRowDto::target).toList();
    }

    private JsonNode call(Object... kv) throws Exception {
        Map<String, Object> args = new HashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            args.put((String) kv[i], kv[i + 1]);
        }
        return JsonMappers.DATE_AS_STRING.readTree(whenSuccess("ReadAuditLog", handler.execute(new AgentState(), "ReadAuditLog", args)));
    }

    private static List<String> targets(JsonNode data) {
        List<String> out = new ArrayList<>();
        data.path("lines").forEach(l -> out.add(l.path("target").asText()));
        return out;
    }

    private static List<String> texts(JsonNode array) {
        List<String> out = new ArrayList<>();
        array.forEach(n -> out.add(n.asText()));
        return out;
    }

    private void line(String actor, String action, String target, boolean allowed, String reason) {
        auditLogRepository.save(AuditLog.builder()
                .actor(actor).action(action).target(target).allowed(allowed).reason(reason).build());
    }

    private void actAs(String userId, Set<QuviRole> roles) {
        UserFixtures.setAuthentication(userRepository.findLive(userId).orElseThrow(), roles);
    }

    private static User userIn(String userId, Long universeId) {
        User user = User.builder().userId(userId).userPwd("").userNm(userId).build();
        user.assignUniverse(universeId);
        return user;
    }
}
