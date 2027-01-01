package com.daquv.quvi.controller;

import com.daquv.quvi.config.bootstrap.SeedOwnership;
import com.daquv.quvi.dto.agentcustomcontext.UniverseCustomContextCreateRequest;
import com.daquv.quvi.dto.sl.DescriptionCitationWarning;
import com.daquv.quvi.dto.sl.DescriptionCitationWarning.Kind;
import com.daquv.quvi.dto.sl.SavedWithCitationWarnings;
import com.daquv.quvi.dto.sl.SlColumnDto;
import com.daquv.quvi.dto.sl.SlExpressionDto;
import com.daquv.quvi.dto.sl.SlJoinDto;
import com.daquv.quvi.dto.sl.SlTableDto;
import com.daquv.quvi.entity.AgentCustomContext;
import com.daquv.quvi.entity.AgentCustomContextKind;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticExpression;
import com.daquv.quvi.entity.SemanticJoin;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextService;
import com.daquv.quvi.service.agentcustomcontext.CustomContextScopes;
import com.daquv.quvi.service.agentcustomcontext.SemanticContexts;
import com.daquv.quvi.service.context.ContextVersionResolver;
import com.daquv.quvi.service.agent.ContextScopeService;
import com.daquv.quvi.service.prompt.PromptManagementService;
import com.daquv.quvi.service.responseformat.ResponseFormatManagementService;
import com.daquv.quvi.service.sl.BaseSlIntegrationTest;
import com.daquv.quvi.service.sl.SavedTextCitationWarnings;
import com.daquv.quvi.service.sl.SemanticLayerService;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.tool.NativeToolDefaults;
import com.daquv.quvi.service.tool.ToolManagementService;
import com.daquv.quvi.service.tooltuning.ToolTuningService;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.EnumSet;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.mock;

/**
 * Purpose: invariant — 화면이 테이블·컬럼 설명, Expression·Join 의 주석, Universe 소유 Skill·memory 본문을 저장하면 그 응답이
 * 인용 없이 쓴 이름과 가리킬 대상이 없는 인용을 경고로 싣는다. 저장은 그대로 되고, 글이 저장 전과 같으면 경고하지 않으며,
 * 저장 전 글에 이미 있던 '인용 없이 쓴 이름' 은 다시 경고하지 않는다.
 *
 * Rule: SL-I33
 */
class ScreenSaveCitationWarningsTest extends BaseSlIntegrationTest {

    private static final Integer DB_CONN_ID = 1;

    @Autowired private SemanticLayerService semanticLayerService;
    @Autowired private SavedTextCitationWarnings citationWarnings;
    @Autowired private SlVersionService versionService;
    @Autowired private SemanticTableRepository tableRepository;
    @Autowired private SemanticColumnRepository columnRepository;
    @Autowired private AgentCustomContextService customContextService;
    @Autowired private SemanticContexts semanticContexts;
    @Autowired private CustomContextScopes customContextScopes;
    @Autowired private ObjectMapper objectMapper;

    private SemanticLayerController slController;
    private ContextEditController contextController;
    private SemanticContextController semanticContextController;
    private Long branchId;
    private SemanticTable orders;
    private SemanticColumn custNo;

    @BeforeEach
    void setUp() {
        // 범위 축 판정은 이 주장의 것이 아니다 — 저장과 검사만 실물로 돈다.
        UniverseScopeGuard scopeGuard = mock(UniverseScopeGuard.class);
        slController = new SemanticLayerController(semanticLayerService, null, null, null, null, null, null, null,
                null, null, scopeGuard, null, null, null, citationWarnings);
        contextController = new ContextEditController(mock(PromptManagementService.class),
                mock(ToolManagementService.class), mock(ResponseFormatManagementService.class), customContextService,
                mock(ContextScopeService.class), mock(ContextVersionResolver.class), new SeedOwnership(),
                mock(NativeToolDefaults.class), scopeGuard, mock(ToolTuningService.class), semanticContexts,
                customContextScopes, citationWarnings);
        semanticContextController = new SemanticContextController(customContextService, scopeGuard, citationWarnings);
        UserFixtures.setAuthentication(UserFixtures.createAdminUser(), UserFixtures.OPERATOR_ROLES);

        Long universeId = universeIdFor(DB_CONN_ID);
        versionService.createVersionForUniverse(universeId, "init");
        branchId = versionService.createBranchForUniverse(universeId, "cite-warn", "인용 경고", "tester")
                .getVersionId();
        orders = table("orders");
        SemanticTable customers = table("customers");
        custNo = column(orders, "cust_no");
        column(customers, "cust_no");
    }

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void aTableDescriptionSaveWarnsAndStillSaves() {
        SavedWithCitationWarnings<?> saved = saveTable("[[gone]] 기준으로 customers 와 잇는다");

        assertThat(saved.saved()).isInstanceOf(SemanticTable.class);
        assertThat(((SemanticTable) saved.saved()).getDescription()).isEqualTo("[[gone]] 기준으로 customers 와 잇는다");
        assertThat(saved.descriptionWarnings())
                .extracting(DescriptionCitationWarning::kind, DescriptionCitationWarning::text,
                        DescriptionCitationWarning::suggestions)
                .containsExactly(tuple(Kind.BROKEN, "gone", List.of()),
                        tuple(Kind.UNCITED, "customers", List.of("[[customers]]")));
    }

    @Test
    void aSaveThatLeavesTheTextAsItWasWarnsNothing() {
        saveTable("[[gone]] 기준");

        assertThat(saveTable("[[gone]] 기준").descriptionWarnings()).isEmpty();
    }

    @Test
    void aSaveThatChangesOtherWordsDoesNotRepeatAnUncitedNameTheTextAlreadyHad() {
        saveTable("[[gone]] 기준으로 customers 와 잇는다");

        assertThat(saveTable("[[gone]] 기준으로 customers 와 잇는다. orders 도 본다").descriptionWarnings())
                .extracting(DescriptionCitationWarning::kind, DescriptionCitationWarning::text)
                .containsExactly(tuple(Kind.BROKEN, "gone"), tuple(Kind.UNCITED, "orders"));
    }

    @Test
    void aColumnDescriptionIsCheckedWithoutItsOwnName() {
        SlColumnDto dto = new SlColumnDto();
        dto.setName("cust_no");
        dto.setVisibility(ColumnVisibility.INCLUDED);
        dto.setDescription("cust_no 는 customers 의 번호");

        Object data = slController.updateColumn(custNo.getColumnId(), branchId, dto, false).getBody().getData();

        assertThat(((SavedWithCitationWarnings<?>) data).descriptionWarnings())
                .extracting(DescriptionCitationWarning::kind, DescriptionCitationWarning::text)
                .containsExactly(tuple(Kind.UNCITED, "customers"));
    }

    @Test
    void expressionAndJoinCommentsAreCheckedWhenTheyChange() {
        SavedWithCitationWarnings<SemanticExpression> created = slController.createExpression(branchId,
                new SlExpressionDto("주문수", "COUNT(orders.cust_no) /* [[gone]] 의 건수 */", false)).getBody().getData();
        assertThat(created.descriptionWarnings()).extracting(DescriptionCitationWarning::kind).containsExactly(Kind.BROKEN);

        SavedWithCitationWarnings<SemanticExpression> renamed = slController.updateExpression(
                created.saved().getExpressionId(), branchId, new SlExpressionDto("주문건수", null, null))
                .getBody().getData();
        assertThat(renamed.descriptionWarnings()).isEmpty();

        SavedWithCitationWarnings<SemanticJoin> join = slController.createJoin(branchId,
                new SlJoinDto("주문_고객", "orders.cust_no = customers.cust_no /* orders 와 [[customers]] */"))
                .getBody().getData();
        assertThat(join.descriptionWarnings())
                .extracting(DescriptionCitationWarning::kind, DescriptionCitationWarning::text)
                .containsExactly(tuple(Kind.UNCITED, "orders"));
    }

    @Test
    void aUniverseOwnedBodySaveWarnsAndACitedMemoryIsNamedAsOne() {
        customContextService.create(AgentCustomContextKind.MEMORY,
                "월마감", null, "본문", null, branchId, EnumSet.of(AgentType.NL2SQL),
                EnumSet.of(NodeType.SQL_AGENT));
        AgentCustomContext item = contextController.createCustomContext(branchId,
                new UniverseCustomContextCreateRequest(AgentCustomContextKind.MEMORY, "고르기", null, "본문", null, null,
                        EnumSet.of(NodeType.SCHEMA_LINKING))).getBody().getData().saved();

        List<DescriptionCitationWarning> warnings = contextController.updateCustomContext(item.getId(), branchId,
                Map.of("body", "[[월마감]] 과 [[gone]] 을 따른다")).getBody().getData().descriptionWarnings();

        assertThat(warnings).extracting(DescriptionCitationWarning::kind, DescriptionCitationWarning::text)
                .containsExactly(tuple(Kind.MEMORY, "월마감"), tuple(Kind.BROKEN, "gone"));
    }

    @Test
    void aSemanticContextBodySaveWarns() {
        SavedWithCitationWarnings<AgentCustomContext> created = semanticContextController.create(branchId,
                new UniverseCustomContextCreateRequest(AgentCustomContextKind.SKILL, "주문 보기", "주문을 볼 때",
                        "orders 를 센다", null, null, null)).getBody().getData();

        assertThat(created.descriptionWarnings())
                .extracting(DescriptionCitationWarning::kind, DescriptionCitationWarning::text)
                .containsExactly(tuple(Kind.UNCITED, "orders"));
    }

    @Test
    void theSavedFieldsStayWhereTheScreenReadsThemAndNoWarningAddsNoField() {
        JsonNode warned = objectMapper.valueToTree(saveTable("[[gone]] 기준"));
        assertThat(warned.get("name").asText()).isEqualTo("orders");
        assertThat(warned.get("tableId").asLong()).isEqualTo(orders.getTableId());
        assertThat(warned.get("descriptionWarnings").get(0).get("kind").asText()).isEqualTo("BROKEN");

        JsonNode clean = objectMapper.valueToTree(saveTable("[[customers]] 와 잇는다"));
        assertThat(clean.has("descriptionWarnings")).isFalse();
        assertThat(clean.get("description").asText()).isEqualTo("[[customers]] 와 잇는다");
    }

    private SavedWithCitationWarnings<?> saveTable(String description) {
        SlTableDto dto = new SlTableDto();
        dto.setName("orders");
        dto.setTableName("orders");
        dto.setDescription(description);
        return (SavedWithCitationWarnings<?>) slController.updateTable(orders.getTableId(), branchId, dto, false)
                .getBody().getData();
    }

    private SemanticTable table(String name) {
        return tableRepository.save(SemanticTable.builder()
                .versionId(branchId)
                .universeSourceId(universeSourceIdFor(DB_CONN_ID))
                .name(name)
                .tableName(name)
                .build());
    }

    private SemanticColumn column(SemanticTable owner, String name) {
        return columnRepository.save(SemanticColumn.builder()
                .versionId(branchId)
                .tableId(owner.getTableId())
                .name(name)
                .column(name)
                .type("varchar")
                .visibility(ColumnVisibility.INCLUDED)
                .build());
    }
}
