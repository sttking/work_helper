package com.daquv.quvi.service.checkpoint;

import com.daquv.quvi.service.sl.SlTableOwnerService;
import com.daquv.quvi.entity.SlOwnerKind;
import com.daquv.quvi.repository.UniverseConfigRepository;
import com.daquv.quvi.repository.SlTableOwnerRepository;
import com.daquv.quvi.entity.SlTableOwner;
import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.dto.attribute.AttributeMappingDto;
import com.daquv.quvi.dto.dbsource.DbSourceResponseDto;
import com.daquv.quvi.dto.dbsource.ExecuteAsSettingDto;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.McpAuthMode;
import com.daquv.quvi.entity.UniverseConfig;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.sql.access.AttributeMappingService;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.universe.UniverseAssignmentService;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService.EntryView;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService.Op;
import com.daquv.quvi.service.mcp.McpServerJson;
import com.daquv.quvi.service.mcp.McpServerVersionService;
import com.daquv.quvi.service.mcp.McpToolRegistry;
import com.daquv.quvi.service.mcp.webhook.WebhookDefinition;
import com.daquv.quvi.service.sql.ExecuteAsSettingService;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — Resources·Users 의 정의는 배포에 사슬 하나인 Version 으로 남는다. 바꾼 한 건이 그 항목의 전후 모습으로
 * 쌓이고, 처음 기록되는 항목은 그 직전 모습을 출처 모르는 건으로 먼저 남긴다. 되돌리기는 항목 하나를 지난 모습으로 돌려
 * 출처가 붙은 새 건으로 남고, 지금 모습·지운 항목·비밀값만 바뀐 건은 되돌리지 않는다. 되돌리기는 그 항목을 고치는 문의
 * 권한을 그대로 재서, 고치지 못하는 사람은 되돌리지도 못하고 고치는 사람은 되돌린다. 비밀값은 값 없이 바뀐 칸 이름만
 * 남고, 저장된 값과 같은 값을 다시 넣은 것은 남지 않는다. 시점 보기는 그 시점까지의 마지막
 * 모습이다. DB Source 항목과 그 Execute as
 * subject 항목은 기록할 때의 이름이 아니라 카탈로그가 지금 정한 한 줄로 보인다.
 * 되돌린 DB Source 저장이 남긴 경고(빈 catalog)는 되돌리기 응답으로 되돌린 운영자에게 간다.
 *
 * Rule: AR-I14, DB-A7, DB-A10, DB-I9, RV-C1, RV-C2, RV-C3, RV-C5, RV-C6, RV-I1, RV-I2, RV-I3, RV-I4, RV-I5
 */
@DisplayName("Resources Version · Users Version — 항목의 전후 모습이 사슬로 쌓이고 항목 하나씩 되돌린다")
class ResourcesAndUsersVersionTest extends BaseIntegrationTest {

    @Autowired private CheckpointVersionService versions;
    @Autowired private CheckpointRestoreService restoreService;
    @Autowired private ToolPolicyService toolPolicyService;
    @Autowired private DbSourceService dbConnectionService;
    @Autowired private ExecuteAsSettingService executeAsSettingService;
    @Autowired private DbSourceRepository dbConnectionRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private TextStoreService textStoreService;
    @Autowired private UniverseConfigRepository universeConfigRepository;
    @Autowired private AttributeMappingService attributeMappingService;
    @Autowired private UniverseAssignmentService assignmentService;
    @Autowired private UniverseRepository universeRepository;
    @Autowired private SlTableOwnerRepository slTableOwnerRepository;
    @Autowired private SlTableOwnerService slTableOwnerService;
    @Autowired private McpServerVersionService mcpServerVersionService;

    @BeforeEach
    void actAsMaster() {
        var master = UserFixtures.createUser("ck_master_" + suffix());
        userRepository.save(master);
        UserFixtures.setAuthentication(master, UserFixtures.DEPLOYMENT_ADMIN_ROLES);
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("Tool Policy: 바꾼 건마다 쌓이고, 지난 건으로 되돌리면 출처가 붙은 새 건이 서고, 지금 건은 되돌리지 않는다")
    void toolPolicy_isRecordedAndRestoredPerTool() {
        String tool = "CkTool_" + suffix();
        toolPolicyService.put(tool, policy("SL_EDITOR"));
        toolPolicyService.put(tool, policy("SL_EDITOR", "AUDITOR"));

        List<EntryView> rows = entries(VersionChain.RESOURCES, tool);
        assertThat(rows).extracting(r -> r.entry().op()).containsExactly(Op.UPDATE, Op.CREATE);
        EntryView first = rows.get(1);
        assertThat(first.restorable()).isTrue();
        assertThat(rows.get(0).notRestorable()).isEqualTo("current");

        restoreService.restore(VersionChain.RESOURCES, first.entry().id());

        assertThat(toolPolicyService.read().tools().get(tool).roles()).containsExactly("SL_EDITOR");
        EntryView restored = entries(VersionChain.RESOURCES, tool).get(0);
        assertThat(restored.entry().op()).isEqualTo(Op.RESTORE);
        assertThat(restored.entry().restoredFrom()).isEqualTo(first.entry().id());
    }

    @Test
    @DisplayName("Tool Policy 되돌리기도 MCP Gateway 의 검사를 받는다 — 데이터 표면이 내지 않는 tool 의 숨김은 되살리지 않는다")
    void toolPolicyRestore_refusesHidingWhatTheDataSurfaceDoesNotOffer() {
        // 숨김을 걸 때는 데이터 표면이 내던 tool 이 지금은 카탈로그에 없는 모습 — 기록은 아래 층에 바로 써서 세운다.
        String tool = "quvi-data:CkGoneTool_" + suffix();
        toolPolicyService.put(tool, new ToolPolicyService.Policy(List.of(), List.of(), List.of(), null, true));
        toolPolicyService.put(tool, policy("SL_EDITOR"));
        EntryView hidden = entries(VersionChain.RESOURCES, tool).get(1);

        assertThatThrownBy(() -> restoreService.restore(VersionChain.RESOURCES, hidden.entry().id()))
                .isInstanceOf(BusinessException.class);
        assertThat(toolPolicyService.read().policyOf(tool).hidden()).isFalse();
    }

    @Test
    @DisplayName("마지막 건이 아니어도 지금 모습과 같은 건은 되돌리지 않는다 — A→B→A")
    void olderEntryWithCurrentShape_isNotRestorable() {
        String tool = "CkBack_" + suffix();
        toolPolicyService.put(tool, policy("SL_EDITOR"));
        toolPolicyService.put(tool, policy("SL_EDITOR", "AUDITOR"));
        toolPolicyService.put(tool, policy("SL_EDITOR"));

        List<EntryView> rows = entries(VersionChain.RESOURCES, tool);
        assertThat(rows).extracting(r -> r.entry().op()).containsExactly(Op.UPDATE, Op.UPDATE, Op.CREATE);
        assertThat(rows.get(1).restorable()).isTrue();
        assertThat(rows.get(2).notRestorable()).isEqualTo("current");
        assertThatThrownBy(() -> restoreService.restore(VersionChain.RESOURCES, rows.get(2).entry().id()))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("지운 항목은 되살리지 않는다 — 지우기 전 모습은 남는다")
    void deletedItem_isNotResurrected_butItsHistoryStays() {
        String tool = "CkGone_" + suffix();
        toolPolicyService.put(tool, policy("SL_EDITOR"));
        toolPolicyService.remove(tool);

        List<EntryView> rows = entries(VersionChain.RESOURCES, tool);
        assertThat(rows.get(0).entry().op()).isEqualTo(Op.DELETE);
        assertThat(rows.get(0).entry().before()).containsEntry("roles", List.of("SL_EDITOR"));
        assertThat(rows.get(1).notRestorable()).isEqualTo("itemDeleted");
        assertThatThrownBy(() -> restoreService.restore(VersionChain.RESOURCES, rows.get(1).entry().id()))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("DB Source: 비밀번호는 값 없이 바뀐 칸 이름만 남고, 처음 기록이면 출처 모르는 직전 모습이 먼저 선다")
    void dbSourcePassword_isRecordedWithoutItsValue() {
        DbSource conn = dbConnectionRepository.save(DbSource.builder()
                .dbType(DbType.POSTGRESQL).connectionType(ConnectionType.JDBC)
                .host("ck.local").port(5432).databaseName("ck").dbUserId("u").dbUserPw("old-secret")
                .status(DbSource.STATUS_ACTIVE).build());
        DbSource edit = DbSource.builder()
                .dbType(DbType.POSTGRESQL).connectionType(ConnectionType.JDBC)
                .host("ck.local").port(5432).databaseName("ck").dbUserId("u").dbUserPw("new-secret").build();

        dbConnectionService.updateConnection(null, conn.getId(), edit);

        List<EntryView> rows = entriesByKey(VersionChain.RESOURCES, "db:" + conn.getId());
        assertThat(rows).extracting(r -> r.entry().op()).containsExactly(Op.UPDATE, Op.BASELINE);
        assertThat(rows.get(0).entry().secrets()).containsExactly("password");
        assertThat(rows.get(0).notRestorable()).isIn("current", "secretOnly");
        assertThat(rows.get(1).notRestorable()).isEqualTo("current");
        String stored = String.join("", textStoreService.listEntityIdsByPrefix(
                VersionChain.RESOURCES.storeType(), "e-").stream()
                .map(id -> textStoreService.read(VersionChain.RESOURCES.storeType(), id, "body")).toList());
        assertThat(stored).doesNotContain("old-secret").doesNotContain("new-secret");
    }

    @Test
    @DisplayName("DB Source: 비밀번호가 바뀌었는지는 보낸 값이 아니라 저장된 값으로 정한다 — 파일 경로 좌표는 비밀번호를 비운다")
    void dbSourcePasswordChange_followsTheStoredValue() {
        DbSource network = dbConnectionRepository.save(DbSource.builder()
                .dbType(DbType.POSTGRESQL).connectionType(ConnectionType.JDBC)
                .host("ck.local").port(5432).databaseName("ck").dbUserId("u").dbUserPw("old-secret")
                .status(DbSource.STATUS_ACTIVE).build());
        dbConnectionService.updateConnection(null, network.getId(), DbSource.builder()
                .dbType(DbType.DUCKDB).connectionType(ConnectionType.JDBC)
                .databaseName("/srv/data/ck.duckdb").dbUserPw("****").build());

        assertThat(dbConnectionRepository.findById(network.getId()).orElseThrow().getDbUserPw()).isNull();
        assertThat(entriesByKey(VersionChain.RESOURCES, "db:" + network.getId()).get(0).entry().secrets())
                .containsExactly("password");

        DbSource file = dbConnectionRepository.save(DbSource.builder()
                .dbType(DbType.DUCKDB).connectionType(ConnectionType.JDBC)
                .databaseName("/srv/data/ck2.duckdb").status(DbSource.STATUS_ACTIVE).build());
        dbConnectionService.updateConnection(null, file.getId(), DbSource.builder()
                .dbType(DbType.DUCKDB).connectionType(ConnectionType.JDBC)
                .databaseName("/srv/data/ck2.duckdb").dbUserPw("typed-secret").build());

        assertThat(entriesByKey(VersionChain.RESOURCES, "db:" + file.getId())).isEmpty();
    }

    @Test
    @DisplayName("MCP Server·Webhook: 저장된 비밀값과 같은 값을 다시 넣으면 남지 않고, 다른 값이면 바뀐 칸 이름만 남는다")
    void mcpServerSecretReentered_isNotRecorded() {
        String mcpAlias = "ck_mcp_" + suffix();
        Long mcp = mcpServerVersionService.requestRegister(new McpServerVersionService.Request(
                McpServerJson.generate("com.example/" + mcpAlias, "1.0.0", "d", "https://mcp.example.internal/v1"),
                null, null, null, null, mcpAlias, McpAuthMode.OAUTH, "https://idp.example.com", "client-1",
                null, null, null)).id();
        mcpServerVersionService.setOauthClientSecret(mcp, "client-secret-1");
        mcpServerVersionService.setOauthClientSecret(mcp, " client-secret-1 ");
        mcpServerVersionService.setOauthClientSecret(mcp, "client-secret-2");

        assertThat(entriesByKey(VersionChain.RESOURCES, "mcp:" + mcp)).filteredOn(r -> !r.entry().secrets().isEmpty())
                .extracting(r -> r.entry().secrets()).containsExactly(List.of("oauthClientSecret"),
                        List.of("oauthClientSecret"));

        WebhookDefinition definition = new WebhookDefinition("n", "d", "https://hooks.example.com/fire",
                List.of(new WebhookDefinition.Header("Authorization", null, true)), "{}");
        Long webhook = mcpServerVersionService.requestRegister(new McpServerVersionService.Request(null, null, null,
                null, null, "ck_wh_" + suffix(), null, null, null, null, null, definition)).id();
        mcpServerVersionService.setWebhookSecrets(webhook, Map.of("Authorization", "Bearer one"));
        mcpServerVersionService.setWebhookSecrets(webhook, Map.of("authorization", "Bearer one"));
        mcpServerVersionService.setWebhookSecrets(webhook, Map.of("Authorization", "Bearer two"));

        assertThat(entriesByKey(VersionChain.RESOURCES, "mcp:" + webhook))
                .filteredOn(r -> !r.entry().secrets().isEmpty())
                .extracting(r -> r.entry().secrets()).containsExactly(List.of("webhookSecrets"),
                        List.of("webhookSecrets"));
    }

    @Test
    @DisplayName("MCP Server: MCP Server Version 번호는 모습이 아니다 — 같은 정의를 다시 내면 남지 않고, 되돌린 건은 지금 모습이 된다")
    void mcpServerRevisionNumber_isNotPartOfTheShape() {
        String alias = "ck_mcp_" + suffix();
        Long mcp = mcpServerVersionService.requestRegister(mcpRequest(alias, "1.0.0")).id();
        mcpServerVersionService.requestUpdate(mcp, mcpRequest(alias, "2.0.0"));
        mcpServerVersionService.requestUpdate(mcp, mcpRequest(alias, "2.0.0"));

        String key = "mcp:" + mcp;
        List<EntryView> rows = entriesByKey(VersionChain.RESOURCES, key);
        assertThat(rows).extracting(r -> r.entry().after().get("version")).containsExactly("2.0.0", "1.0.0");
        EntryView first = rows.get(1);
        assertThat(first.restorable()).isTrue();

        restoreService.restore(VersionChain.RESOURCES, first.entry().id());

        List<EntryView> after = entriesByKey(VersionChain.RESOURCES, key);
        assertThat(after.get(0).entry().op()).isEqualTo(Op.RESTORE);
        assertThat(after.get(0).entry().after()).containsEntry("version", "1.0.0");
        EntryView firstAgain = after.stream().filter(r -> r.entry().id().equals(first.entry().id())).findFirst()
                .orElseThrow();
        assertThat(firstAgain.notRestorable()).isEqualTo("current");
        assertThatThrownBy(() -> restoreService.restore(VersionChain.RESOURCES, first.entry().id()))
                .isInstanceOf(BusinessException.class);
        assertThat(entriesByKey(VersionChain.RESOURCES, key)).hasSize(after.size());
    }

    @Test
    @DisplayName("MCP Server·Webhook: 번호를 빼고 재도 설명·본문 템플릿만 바꾼 수정은 남고, 되돌리면 그 정의를 다시 요청한다")
    void mcpServerDefinitionOnlyChange_isRecordedAndRestored() {
        String alias = "ck_mcp_" + suffix();
        Long mcp = mcpServerVersionService.requestRegister(mcpRequest(alias, "1.0.0", "first")).id();
        mcpServerVersionService.requestUpdate(mcp, mcpRequest(alias, "1.0.0", "second"));

        String key = "mcp:" + mcp;
        List<EntryView> rows = entriesByKey(VersionChain.RESOURCES, key);
        assertThat(rows).extracting(r -> r.entry().after().get("description")).containsExactly("second", "first");

        restoreService.restore(VersionChain.RESOURCES, rows.get(1).entry().id());

        CheckpointVersionService.Entry restored = entriesByKey(VersionChain.RESOURCES, key).get(0).entry();
        assertThat(restored.op()).isEqualTo(Op.RESTORE);
        assertThat(restored.after()).containsEntry("description", "first");
        assertThat(mcpServerVersionService.detail(mcp).description()).isEqualTo("first");

        String hookAlias = "ck_wh_" + suffix();
        Long webhook = mcpServerVersionService.requestRegister(webhookRequest(hookAlias, "{}")).id();
        mcpServerVersionService.requestUpdate(webhook, webhookRequest(hookAlias, "{\"text\":\"changed\"}"));

        assertThat(entriesByKey(VersionChain.RESOURCES, "mcp:" + webhook))
                .extracting(r -> r.entry().after().get("bodyTemplate"))
                .containsExactly("{\"text\":\"changed\"}", "{}");
    }

    @Test
    @DisplayName("MCP Server 를 alias 가 다른 건으로 되돌리면 그 서버 건만 되돌린 건이고, 따라 옮겨 간 Tool Policy 는 제 생성·삭제로 남는다")
    void mcpServerRestore_marksOnlyTheServerAsRestored_notTheToolPoliciesThatMoveWithIt() {
        String oldAlias = "ck_old_" + suffix();
        String newAlias = "ck_new_" + suffix();
        Long mcp = mcpServerVersionService.requestRegister(mcpRequest(oldAlias, "1.0.0")).id();
        toolPolicyService.put(McpToolRegistry.namespacedName(oldAlias, "search"), policy("SL_EDITOR"));
        mcpServerVersionService.requestUpdate(mcp, mcpRequest(newAlias, "1.0.0"));

        String key = "mcp:" + mcp;
        EntryView first = entriesByKey(VersionChain.RESOURCES, key).get(1);
        restoreService.restore(VersionChain.RESOURCES, first.entry().id());

        CheckpointVersionService.Entry server = entriesByKey(VersionChain.RESOURCES, key).get(0).entry();
        assertThat(server.op()).isEqualTo(Op.RESTORE);
        assertThat(server.restoredFrom()).isEqualTo(first.entry().id());
        CheckpointVersionService.Entry back = entries(VersionChain.RESOURCES,
                McpToolRegistry.namespacedName(oldAlias, "search")).get(0).entry();
        CheckpointVersionService.Entry away = entries(VersionChain.RESOURCES,
                McpToolRegistry.namespacedName(newAlias, "search")).get(0).entry();
        assertThat(back.op()).isEqualTo(Op.CREATE);
        assertThat(away.op()).isEqualTo(Op.DELETE);
        assertThat(back.restoredFrom()).isNull();
        assertThat(away.restoredFrom()).isNull();
    }

    @Test
    @DisplayName("DB Source: 비밀번호가 가는 곳이 지금과 다른 모습은 되돌릴 수 없다고 보이고 거절된다 — 되돌리기는 비밀번호를 싣지 않는다")
    void dbSourceRevertAcrossPasswordDestination_isNotRestorable() {
        DbSource conn = dbConnectionRepository.save(DbSource.builder()
                .dbType(DbType.POSTGRESQL).connectionType(ConnectionType.JDBC)
                .host("ck-a.local").port(5432).databaseName("ck").schemaName("s1").dbUserId("u").dbUserPw("pw-a")
                .status(DbSource.STATUS_ACTIVE).build());
        dbConnectionService.updateConnection(null, conn.getId(), DbSource.builder()
                .dbType(DbType.POSTGRESQL).connectionType(ConnectionType.JDBC)
                .host("ck-a.local").port(5432).databaseName("ck").schemaName("s2").dbUserId("u").dbUserPw("****").build());
        String key = "db:" + conn.getId();
        EntryView sameDestination = entriesByKey(VersionChain.RESOURCES, key).get(1);
        assertThat(sameDestination.entry().after()).containsEntry("schemaName", "s1");
        assertThat(sameDestination.restorable()).isTrue();

        dbConnectionService.updateConnection(null, conn.getId(), DbSource.builder()
                .dbType(DbType.POSTGRESQL).connectionType(ConnectionType.JDBC)
                .host("ck-b.local").port(5432).databaseName("ck").schemaName("s2").dbUserId("u").dbUserPw("pw-b").build());

        List<EntryView> rows = entriesByKey(VersionChain.RESOURCES, key);
        assertThat(rows).extracting(r -> r.entry().op()).containsExactly(Op.UPDATE, Op.UPDATE, Op.BASELINE);
        assertThat(rows.get(1).notRestorable()).isEqualTo("retypePassword");
        assertThat(rows.get(2).notRestorable()).isEqualTo("retypePassword");
        assertThatThrownBy(() -> restoreService.restore(VersionChain.RESOURCES, rows.get(2).entry().id()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("비밀번호");
        assertThat(dbConnectionRepository.findById(conn.getId()).orElseThrow().getHost()).isEqualTo("ck-b.local");
    }

    @Test
    @DisplayName("DB Source: 빈 catalog 의 위임 DB Source 로 되돌리면 저장은 되고, 그 저장의 경고가 되돌리기 응답에 실린다")
    void dbSourceRevertToEmptyCatalog_carriesTheSaveWarning() {
        Long id = dbConnectionService.createConnection(DbSource.builder()
                .dbType(DbType.BIGQUERY).connectionType(ConnectionType.PROXY)
                .host("ck-gw-" + suffix() + ".local").port(8080).schemaName("s1").build()).getId();
        DbSource stored = dbConnectionRepository.findById(id).orElseThrow();
        dbConnectionService.updateConnection(null, id, DbSource.builder()
                .dbType(DbType.BIGQUERY).connectionType(ConnectionType.PROXY)
                .host(stored.getHost()).port(8080).schemaName("s2").build());
        List<EntryView> rows = entriesByKey(VersionChain.RESOURCES, "db:" + id);

        EntryView restored = restoreService.restore(VersionChain.RESOURCES, rows.get(1).entry().id());

        assertThat(dbConnectionRepository.findById(id).orElseThrow().getSchemaName()).isEqualTo("s1");
        assertThat(restored.warnings()).containsExactly(DbSourceResponseDto.WARNING_CATALOG_UNQUALIFIED);
    }

    @Test
    @DisplayName("DB Source: 이력은 기록할 때의 한 줄이 아니라 카탈로그가 지금 정한 한 줄로 그린다")
    void dbSourceHistory_showsTheCatalogsCurrentLine() {
        String host = "ck-line-" + suffix() + ".local";
        Long id = dbConnectionService.createConnection(DbSource.builder()
                .dbType(DbType.POSTGRESQL).connectionType(ConnectionType.JDBC)
                .host(host).port(5432).databaseName("ck").schemaName("s1").dbUserId("u").dbUserPw("pw")
                .build()).getId();
        String key = "db:" + id;
        String recorded = entriesByKey(VersionChain.RESOURCES, key).get(0).entry().label();

        // 같은 좌표의 다른 소스가 생기면 카탈로그는 겹침을 schema 로 가른다 — 앞 소스의 줄이 바뀐다
        dbConnectionService.createConnection(DbSource.builder()
                .dbType(DbType.POSTGRESQL).connectionType(ConnectionType.JDBC)
                .host(host).port(5432).databaseName("ck").schemaName("s2").dbUserId("u").dbUserPw("pw")
                .build());
        String current = dbConnectionService.labelsByConnectionId().get(id);
        assertThat(current).isNotEqualTo(recorded);

        List<EntryView> rows = entriesByKey(VersionChain.RESOURCES, key);
        assertThat(rows).isNotEmpty().allSatisfy(r -> assertThat(r.entry().label()).isEqualTo(current));
        assertThat(versions.detail(VersionChain.RESOURCES, rows.get(0).entry().id()).entry().label())
                .isEqualTo(current);
        assertThat(versions.stateAt(VersionChain.RESOURCES, Instant.now(), null))
                .filteredOn(item -> item.key().equals(key))
                .extracting(CheckpointVersionService.PointItem::label).containsExactly(current);
    }

    @Test
    @DisplayName("Execute as subject: 이력은 그 DB Source 의 지금 한 줄로 부른다 — 기록할 때의 줄이 아니다")
    void executeAsHistory_showsTheCatalogsCurrentLine() {
        String host = "ck-ea-" + suffix() + ".local";
        Long id = dbConnectionService.createConnection(DbSource.builder()
                .dbType(DbType.POSTGRESQL).connectionType(ConnectionType.JDBC)
                .host(host).port(5432).databaseName("ck").schemaName("s1").dbUserId("u").dbUserPw("pw")
                .build()).getId();
        DbSource conn = dbConnectionRepository.findById(id).orElseThrow();
        executeAsSettingService.save(conn, new ExecuteAsSettingDto(true, "{{userId}}", false));
        String key = "db:" + id + ":executeAs";
        String recorded = entriesByKey(VersionChain.RESOURCES, key).get(0).entry().label();

        dbConnectionService.createConnection(DbSource.builder()
                .dbType(DbType.POSTGRESQL).connectionType(ConnectionType.JDBC)
                .host(host).port(5432).databaseName("ck").schemaName("s2").dbUserId("u").dbUserPw("pw")
                .build());
        String current = ExecuteAsSettingService.versionLabel(
                dbConnectionService.labelsByConnectionId().get(id));
        assertThat(current).isNotEqualTo(recorded);

        List<EntryView> rows = entriesByKey(VersionChain.RESOURCES, key);
        assertThat(rows).isNotEmpty().allSatisfy(r -> assertThat(r.entry().label()).isEqualTo(current));
        assertThat(versions.detail(VersionChain.RESOURCES, rows.get(0).entry().id()).entry().label())
                .isEqualTo(current);
        assertThat(versions.stateAt(VersionChain.RESOURCES, Instant.now(), null))
                .filteredOn(item -> item.key().equals(key))
                .extracting(CheckpointVersionService.PointItem::label).containsExactly(current);
    }

    @Test
    @DisplayName("사람을 지우면 그 사람이 오너였던 Semantic Table Owner 마다 그 사람을 뺀 모습이 남는다")
    void deletingAUser_recordsEachSemanticTableOwnerItemWithoutThem() {
        String leaving = "ck_owner_" + suffix();
        String staying = "ck_stay_" + suffix();
        userRepository.save(UserFixtures.createUser(leaving));
        String table = "t_owned_" + suffix();
        for (String owner : List.of(leaving, staying)) {
            slTableOwnerRepository.save(SlTableOwner.builder().universeId(1L).universeSourceId(1L).tableName(table)
                    .userId(owner).kind(SlOwnerKind.BUSINESS).createdBy("ck").build());
        }

        slTableOwnerService.purgeForUserDeletion(leaving);

        List<EntryView> rows = versions.list(VersionChain.RESOURCES, null, 0, 200).items().stream()
                .filter(e -> e.entry().kind() == VersionItemKind.TABLE_OWNER && e.entry().key().contains(table))
                .toList();
        assertThat(rows).isNotEmpty();
        assertThat(rows.get(0).entry().before().get("owners").toString()).contains(leaving).contains(staying);
        assertThat(rows.get(0).entry().after().get("owners").toString()).doesNotContain(leaving).contains(staying);
    }

    @Test
    @DisplayName("시점 보기는 그 시점까지의 마지막 모습이다")
    void stateAt_isTheLastStateUpToThatMoment() throws InterruptedException {
        String tool = "CkPoint_" + suffix();
        toolPolicyService.put(tool, policy("SL_EDITOR"));
        Thread.sleep(5);
        Instant between = Instant.now();
        Thread.sleep(5);
        toolPolicyService.put(tool, policy("AUDITOR"));

        assertThat(versions.stateAt(VersionChain.RESOURCES, between, "toolPolicy"))
                .filteredOn(p -> p.key().equals("tool:" + tool))
                .singleElement().satisfies(p -> assertThat(p.state()).containsEntry("roles", List.of("SL_EDITOR")));
        assertThat(versions.stateAt(VersionChain.RESOURCES, Instant.now(), "toolPolicy"))
                .filteredOn(p -> p.key().equals("tool:" + tool))
                .singleElement().satisfies(p -> assertThat(p.state()).containsEntry("roles", List.of("AUDITOR")));
    }

    @Test
    @DisplayName("Request Attribute 이름 mapping: 받는 이름 하나가 항목 하나이고, 되돌리면 그 이름만 돌아간다")
    void attributeMapping_isRecordedAndRestoredPerSourceName() {
        String dept = "ck_dept_" + suffix();
        String groups = "ck_groups_" + suffix();
        attributeMappingService.save(new AttributeMappingDto(List.of(
                new AttributeMappingDto.Entry(dept, "deptCd", false))));
        attributeMappingService.save(new AttributeMappingDto(List.of(
                new AttributeMappingDto.Entry(dept, "orgCd", false),
                new AttributeMappingDto.Entry(groups, "groups", true))));

        List<EntryView> rows = entriesByKey(VersionChain.RESOURCES, AttributeMappingService.versionKey(dept));
        assertThat(rows).extracting(r -> r.entry().op()).containsExactly(Op.UPDATE, Op.CREATE);
        assertThat(entriesByKey(VersionChain.RESOURCES, AttributeMappingService.versionKey(groups)))
                .extracting(r -> r.entry().op()).containsExactly(Op.CREATE);

        restoreService.restore(VersionChain.RESOURCES, rows.get(1).entry().id());

        // 매핑을 읽어 확인하지 않는다 — 읽으면 rollback 뒤에도 서비스의 한 벌에 이 test 의 매핑이 남는다.
        EntryView restored = entriesByKey(VersionChain.RESOURCES, AttributeMappingService.versionKey(dept)).get(0);
        assertThat(restored.entry().op()).isEqualTo(Op.RESTORE);
        assertThat(restored.entry().after()).containsEntry("attributeName", "deptCd");
        assertThat(entriesByKey(VersionChain.RESOURCES, AttributeMappingService.versionKey(groups))).hasSize(1);
        assertThat(universeConfigRepository.findById(UniverseConfig.DEPLOYMENT_ROW_ID).orElseThrow().getAttributeMapping())
                .contains("\"deptCd\"").contains("\"" + groups + "\"").doesNotContain("orgCd");
    }

    @Test
    @DisplayName("Assignment Condition: 조건을 고치지 못하는 Auditor 는 자기 Universe 의 조건도 되돌리지 못한다")
    void assignmentConditionRestore_needsTheRoleThatEditsIt() {
        Long universe = universeRepository.save(Universe.builder().name("ck-assign-" + suffix()).build()).getUniverseId();
        String older = "{{ckDept}} IN ('" + suffix() + "')";
        String current = "{{ckDept}} IN ('" + suffix() + "')";
        User admin = UserFixtures.createUser("ck_assign_admin_" + suffix());
        admin.assignUniverse(universe);
        userRepository.save(admin);
        UserFixtures.setAuthentication(admin, UserFixtures.OPERATOR_ROLES);
        assignmentService.save(universe, older);
        assignmentService.save(universe, current);
        EntryView first = entriesByKey(VersionChain.RESOURCES, "assignment:" + universe).get(1);

        User auditor = UserFixtures.createUser("ck_assign_auditor_" + suffix());
        auditor.assignUniverse(universe);
        userRepository.save(auditor);
        QuviUserDetails details = new QuviUserDetails(auditor, Set.of(QuviRole.AUDITOR));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));

        assertThatThrownBy(() -> restoreService.restore(VersionChain.RESOURCES, first.entry().id()))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getExceptionMessage()).isEqualTo(ExceptionMessage.NOT_AUTHORIZED));
        assertThat(assignmentService.conditionOf(universe)).isEqualTo(current);
    }

    @Test
    @DisplayName("Assignment Condition: 조건을 쓰는 Access Admin 은 그것을 되돌리고, 고치지 못하는 Tool Policy 는 되돌리지 못한다")
    void assignmentConditionRestore_isOpenToTheAccessAdminWhoEditsIt() {
        Long universe = universeRepository.save(Universe.builder().name("ck-assign-aa-" + suffix()).build()).getUniverseId();
        String older = "{{ckDept}} IN ('" + suffix() + "')";
        String current = "{{ckDept}} IN ('" + suffix() + "')";
        assignmentService.save(universe, older);
        assignmentService.save(universe, current);
        EntryView firstCondition = entriesByKey(VersionChain.RESOURCES, "assignment:" + universe).get(1);
        String tool = "CkAaTool_" + suffix();
        toolPolicyService.put(tool, policy("SL_EDITOR"));
        toolPolicyService.put(tool, policy("SL_EDITOR", "AUDITOR"));
        EntryView firstPolicy = entries(VersionChain.RESOURCES, tool).get(1);

        User accessAdmin = UserFixtures.createUser("ck_assign_aa_" + suffix());
        userRepository.save(accessAdmin);
        QuviUserDetails details = new QuviUserDetails(accessAdmin, Set.of(QuviRole.ACCESS_ADMIN));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));

        restoreService.restore(VersionChain.RESOURCES, firstCondition.entry().id());
        assertThat(assignmentService.conditionOf(universe)).isEqualTo(older);
        EntryView restored = entriesByKey(VersionChain.RESOURCES, "assignment:" + universe).get(0);
        assertThat(restored.entry().op()).isEqualTo(Op.RESTORE);

        assertThatThrownBy(() -> restoreService.restore(VersionChain.RESOURCES, firstPolicy.entry().id()))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getExceptionMessage()).isEqualTo(ExceptionMessage.NOT_AUTHORIZED));
    }

    @Test
    @DisplayName("비어 있던 항목의 첫 변경은 출처 모르는 모습을 남기지 않는다 — 좌표만 든 Model Owner, 꺼진 Execute as 도 비어 있다")
    void firstChangeOfAnItemThatWasEmptyLeavesNoUnknownOriginShape() {
        Map<String, Object> noOwner = VersionState.of("sourceId", 3L, "tableName", "orders", "owners", List.of());
        Map<String, Object> oneOwner = VersionState.of("sourceId", 3L, "tableName", "orders",
                "owners", List.of(VersionState.of("userId", "kim", "kind", "PERSON")));
        versions.record(new VersionItem(VersionItemKind.TABLE_OWNER, "owner:rv-c5", "orders", 1L), noOwner, oneOwner);

        Map<String, Object> off = VersionState.of("enabled", false, "roleTemplate", null, "lowercase", false);
        Map<String, Object> on = VersionState.of("enabled", true, "roleTemplate", "r_{user}", "lowercase", true);
        versions.record(new VersionItem(VersionItemKind.EXECUTE_AS, "executeAs:rv-c5", "db", null), off, on);

        assertThat(entriesByKey(VersionChain.RESOURCES, "owner:rv-c5")).extracting(r -> r.entry().op())
                .containsExactly(Op.UPDATE);
        assertThat(entriesByKey(VersionChain.RESOURCES, "executeAs:rv-c5")).extracting(r -> r.entry().op())
                .containsExactly(Op.UPDATE);

        // 주인이 있던 Model Owner 의 첫 기록은 그 모습을 출처 모르는 것으로 먼저 세운다
        versions.record(new VersionItem(VersionItemKind.TABLE_OWNER, "owner:rv-c5-held", "orders", 1L), oneOwner, noOwner);
        assertThat(entriesByKey(VersionChain.RESOURCES, "owner:rv-c5-held")).extracting(r -> r.entry().op())
                .containsExactly(Op.UPDATE, Op.BASELINE);
    }

    @Test
    @DisplayName("쪽만 읽는 목록·거른 목록·한 건 보기가 같은 건에 같은 번호와 되돌릴 수 있는지를 단다")
    void pagedList_filteredList_andDetail_agreeOnNumberAndRestorability() {
        String tool = "CkPage_" + suffix();
        toolPolicyService.put(tool, policy("SL_EDITOR"));
        toolPolicyService.put(tool, policy("SL_EDITOR", "AUDITOR"));
        toolPolicyService.put(tool, policy("AUDITOR"));

        CheckpointVersionService.Page whole = versions.list(VersionChain.RESOURCES, null, 0, 200);
        EntryView newest = versions.list(VersionChain.RESOURCES, null, 0, 1).items().get(0);
        EntryView second = versions.list(VersionChain.RESOURCES, null, 1, 1).items().get(0);
        assertThat(versions.list(VersionChain.RESOURCES, null, 0, 1).total()).isEqualTo(whole.total());
        assertThat(newest.entry().id()).isEqualTo(whole.items().get(0).entry().id());
        assertThat(second.entry().id()).isEqualTo(whole.items().get(1).entry().id());

        List<EntryView> paged = entries(VersionChain.RESOURCES, tool);
        List<EntryView> filtered = versions.list(VersionChain.RESOURCES,
                        new CheckpointVersionService.Filter(null, tool, null, null, null), 0, 200).items();
        assertThat(filtered).extracting(EntryView::number)
                .containsExactlyElementsOf(paged.stream().map(EntryView::number).toList());
        assertThat(filtered).extracting(EntryView::notRestorable).containsExactly("current", null, null);
        assertThat(paged).extracting(EntryView::notRestorable).containsExactly("current", null, null);
        for (EntryView row : paged) {
            EntryView one = versions.detail(VersionChain.RESOURCES, row.entry().id());
            assertThat(one.number()).isEqualTo(row.number());
            assertThat(one.notRestorable()).isEqualTo(row.notRestorable());
        }
        assertThat(paged.get(0).number()).isEqualTo("r" + whole.total());
        assertThatThrownBy(() -> versions.detail(VersionChain.RESOURCES, "i-" + suffix()))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("바꾼 사람까지 찾는 글은 항목 이름이나 계정 어느 쪽에 맞아도 그 건을 찾고, 그렇게 묻지 않은 글은 항목만 본다")
    void queryFindingActors_matchesItemOrActor() {
        String tool = "CkWho_" + suffix();
        toolPolicyService.put(tool, policy("SL_EDITOR"));
        String actor = entries(VersionChain.RESOURCES, tool).get(0).entry().actor();
        assertThat(actor).isNotBlank();

        assertThat(keysFound(actor.toUpperCase(Locale.ROOT), true)).contains("tool:" + tool);
        assertThat(keysFound(tool, true)).containsOnly("tool:" + tool);
        assertThat(keysFound(actor, false)).doesNotContain("tool:" + tool);
    }

    private List<String> keysFound(String query, boolean findsActor) {
        return versions.list(VersionChain.RESOURCES,
                        new CheckpointVersionService.Filter(null, query, null, null, null, null, findsActor), 0, 200)
                .items().stream().map(e -> e.entry().key()).toList();
    }

    @Test
    @DisplayName("되돌릴 수 있는 종류마다 되돌리는 쪽이 있다")
    void everyRestorableKindHasARestorer() {
        assertThat(Arrays.stream(VersionItemKind.values()).filter(VersionItemKind::restorable))
                .allMatch(restoreService::covers);
    }

    private List<EntryView> entries(VersionChain chain, String tool) {
        return entriesByKey(chain, "tool:" + tool);
    }

    private List<EntryView> entriesByKey(VersionChain chain, String key) {
        return versions.list(chain, null, 0, 200).items().stream()
                .filter(e -> e.entry().key().equals(key)).toList();
    }

    private static ToolPolicyService.Policy policy(String... roles) {
        return new ToolPolicyService.Policy(List.of(roles), List.of(), List.of(), null);
    }

    private static McpServerVersionService.Request mcpRequest(String alias, String version) {
        return mcpRequest(alias, version, "d");
    }

    private static McpServerVersionService.Request mcpRequest(String alias, String version, String description) {
        return new McpServerVersionService.Request(
                McpServerJson.generate("com.example/" + alias, version, description, "https://mcp.example.internal/v1"),
                null, null, null, null, alias, null, null, null, null, null, null);
    }

    private static McpServerVersionService.Request webhookRequest(String alias, String bodyTemplate) {
        WebhookDefinition definition = new WebhookDefinition("n", "d", "https://hooks.example.com/fire", List.of(),
                bodyTemplate);
        return new McpServerVersionService.Request(null, null, null, null, null, alias, null, null, null, null, null,
                definition);
    }

    private static String suffix() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
