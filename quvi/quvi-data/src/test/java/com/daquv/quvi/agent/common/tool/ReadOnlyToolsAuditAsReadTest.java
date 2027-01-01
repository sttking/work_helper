package com.daquv.quvi.agent.common.tool;

import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.audit.AuditActionKind;
import com.daquv.quvi.service.mcp.server.McpAuditLogCatalog;
import com.daquv.quvi.service.mcp.server.McpDataEndpointCatalog;
import com.daquv.quvi.service.mcp.server.McpDataPlaneService;
import com.daquv.quvi.service.mcp.server.McpScreenToolCatalog;
import com.daquv.quvi.service.mcp.server.McpStarterQuestionCatalog;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 대화가 부른 조회 tool 은 Audit Log 에 남지 않고, MCP 로 붙은 바깥 agent 가 부른 것은 "조회" 갈래로
 * 남는다. 조회 목록의 이름은 dispatcher 가 보는 지금 이름이어야 하고(옛 이름은 아무 호출에도 맞지 않는다), 이름이 Get·List 인
 * 내장 tool 은 목록에서 빠지지 않는다.
 *
 * Rule: AU-C3, AU-C5
 */
class ReadOnlyToolsAuditAsReadTest {

    @Test
    void everyReadOnlyToolIsClassifiedAsRead() {
        for (String name : ToolDispatcher.READ_ONLY_TOOLS) {
            // 옛 이름(LoadSkill)은 지금 이름으로 접힌다 — dispatcher 가 남기는 것도 지금 이름이다.
            Optional<ToolName> tool = Arrays.stream(ToolName.values())
                    .filter(t -> ToolName.canonicalKey(t.wire()).equals(ToolName.canonicalKey(name)))
                    .findFirst();
            assertThat(tool).as("내장 tool 이 아닌 조회 이름: " + name).isPresent();
            assertThat(AuditActionKind.of("tool." + tool.get().wire(), null)).as(name).isEqualTo(AuditActionKind.READ);
        }
    }

    @Test
    void everyEntryIsTheCurrentNameTheDispatcherSees() {
        for (String name : ToolDispatcher.READ_ONLY_TOOLS) {
            assertThat(Arrays.stream(ToolName.values()).map(t -> t.wire().toLowerCase(Locale.ROOT)))
                    .as("지금 이름이 아닌 조회 이름: " + name)
                    .contains(name);
        }
    }

    /** 데이터 표면이 밖의 agent 의 조회로 남기는 tool 도 "조회" 다 — 내장 목록 밖이라 따로 잠근다. */
    @Test
    void theDataSurfaceReadToolsAreClassifiedAsRead() {
        for (String name : List.of("ListDataEndpoints", "CallDataEndpoint", "ReadDataEndpoint")) {
            assertThat(McpDataEndpointCatalog.isRead(name)).as("데이터 표면이 조회로 남기는 이름: " + name).isTrue();
            assertThat(AuditActionKind.of("tool." + name, null)).as(name).isEqualTo(AuditActionKind.READ);
        }
    }

    /** 표면이 조회로 치는 이름은 새로 붙은 것도 "그 밖" 으로 떨어지지 않는다 — 고객 데이터를 보이고 내보내는 도구가 여기 있다. */
    @Test
    void everyNameTheDataSurfaceCountsAsAReadIsClassifiedAsRead() {
        List<String> reads = Stream.of(McpDataPlaneService.catalog(), McpScreenToolCatalog.names(),
                        McpStarterQuestionCatalog.names(), McpAuditLogCatalog.names())
                .flatMap(Collection::stream).filter(McpDataPlaneService::isRead).toList();

        assertThat(reads).containsAll(McpScreenToolCatalog.reads());
        assertThat(reads).allSatisfy(name ->
                assertThat(AuditActionKind.of("tool." + name, null)).as(name).isEqualTo(AuditActionKind.READ));
    }

    /** Audit Log 는 고쳐 쓰지 않으므로 걷힌 조회 도구의 지난 줄도 "조회" 로 읽힌다. */
    @Test
    void linesOfRemovedDataSurfaceReadsAreStillReads() {
        assertThat(List.of("ColumnStats", "ExportTable", "SuggestSavedSqlTitle")).allSatisfy(name ->
                assertThat(AuditActionKind.of("tool." + name, null)).as(name).isEqualTo(AuditActionKind.READ));
    }

    /** 데이터 표면의 Audit Log 도구는 기록을 읽을 뿐이다 — 읽기도, 내려받기의 주소를 받는 호출도, 그 주소를 읽는 줄도 "조회" 다. */
    @Test
    void theDataSurfaceAuditLogToolsAreReads() {
        for (String name : McpAuditLogCatalog.names()) {
            assertThat(McpDataPlaneService.isRead(name)).as(name).isTrue();
            assertThat(AuditActionKind.of("tool." + name, "stage=read format=csv bytes=10")).as(name)
                    .isEqualTo(AuditActionKind.READ);
        }
    }

    /** 웹 검색은 공개 웹만 읽는다 — 대화가 부른 검색이 조작으로 남으면 물은 말을 고쳐 쓴 검색어가 대화보다 오래 산다. */
    /** Canvas 를 보는 것은 보이지 않는 사본을 잴 뿐이다 — 대화가 부를 때마다 "기타" 줄이 쌓이면 대화가 든 것의 사본이 된다. */
    @Test
    void noGetOrListToolIsLeftOut() {
        for (ToolName tool : ToolName.values()) {
            if (tool.wire().startsWith("Get") || tool.wire().startsWith("List")) {
                assertThat(ToolDispatcher.isReadOnly(tool.wire())).as(tool.wire()).isTrue();
            }
        }
    }
}
