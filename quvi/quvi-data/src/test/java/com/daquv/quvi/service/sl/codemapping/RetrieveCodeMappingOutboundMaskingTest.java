package com.daquv.quvi.service.sl.codemapping;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.agent.tool.EditingSemanticReadContext;
import com.daquv.quvi.agent.nl2sql.tool.RetrieveCodeMappingHandler;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.entity.CodeMapping;
import com.daquv.quvi.entity.CodeValue;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.MaskFormat;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.CodeAutoValueRepository;
import com.daquv.quvi.repository.CodeCollectionRepository;
import com.daquv.quvi.repository.CodeMappingRepository;
import com.daquv.quvi.repository.CodeValueRepository;
import com.daquv.quvi.service.federation.federationsql.FederationSqlRunner;
import com.daquv.quvi.service.federation.federationsql.StatementSourcePlanner;
import com.daquv.quvi.service.sql.DesignatedOperator;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.sql.access.AccessShaper;
import com.daquv.quvi.service.sql.access.AccessShapingService;
import com.daquv.quvi.service.sql.mask.SensitiveMasker;
import com.daquv.quvi.service.universe.UniverseService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — RetrieveCodeMapping 이 밖으로 나가는 자리(MCP 데이터 표면·agent)에서는 수집 값을 보는 사람의
 * 판정으로 가려 낸다: 값 목록, 이름 후보, 코드값으로 찾은 이름 모두. 수집 쿼리가 Masking 이 걸린 컬럼을 별칭만 바꿔 읽었으면
 * 그 라인리지로 되짚어 가리고, 직접 입력 값은 그대로 둔다. 수집 쿼리의 소스를 정하지 못하면 수집 값을 통째로 가린다. 질의
 * agent 의 같은 도구는 원본을 본다.
 *
 * Rule: DM-O1
 */
@ExtendWith(MockitoExtension.class)
class RetrieveCodeMappingOutboundMaskingTest {

    private static final String VIEWER = "viewer";
    private static final long VERSION_ID = 7L;
    private static final long MAPPING_ID = 3L;
    private static final String QUERY = "SELECT c.cust_nm AS name, c.cust_cd AS code_value FROM customer c";
    private static final DbSource CONNECTION = DbSource.builder().id(10L).dbType(DbType.POSTGRESQL).build();
    private static final ObjectMapper M = new ObjectMapper();

    @Mock private CodeMappingRepository codeMappingRepository;
    @Mock private CodeValueRepository codeValueRepository;
    @Mock private CodeAutoValueRepository codeAutoValueRepository;
    @Mock private CodeMappingStatusService codeMappingStatusService;
    @Mock private SqlExecutor sqlExecutor;
    @Mock private PhysicalSqlGateway physicalSqlGateway;
    @Mock private DesignatedOperator designatedOperator;
    @Mock private ApplicationEventPublisher eventPublisher;
    @Mock private StatementSourcePlanner sourcePlanner;
    @Mock private FederationSqlRunner federationSqlRunner;
    @Mock private CodeCollectionLog collectionLog;
    @Mock private CodeCollectionRepository codeCollectionRepository;
    @Mock private AccessShapingService accessShapingService;
    @Mock private UniverseService universeService;
    @Mock private AccessShaper shaper;

    @InjectMocks
    private CodeMappingCollectionService collectionService;

    private final CodeMappingService codeMappingService = mock(CodeMappingService.class);
    private final CodeMapping customer = CodeMapping.builder().id(MAPPING_ID).universeId(5L).versionId(VERSION_ID)
            .columnHint("CUST_CD").collectionQuery(QUERY).collectionOperatorUserId("operator").build();
    private AgentState state;

    @BeforeEach
    void aMappingWithACollectedAndAManualValue() {
        UserFixtures.setAuthentication(UserFixtures.createUser(VIEWER), QuviRole.expand(Set.of(QuviRole.SL_MAINTAINER)));
        state = new AgentState();
        state.setUserId(VIEWER);
        state.setVersionId(VERSION_ID);
        // 시험마다 쓰는 길이 달라 엄격한 stub 검사에서 뺀다.
        lenient().when(codeMappingService.findMapping(VERSION_ID, "CUST_CD")).thenReturn(Optional.of(customer));
        lenient().when(codeMappingService.entriesOf(VERSION_ID, customer)).thenReturn(Map.of(
                "직접 입력", List.of("M01"), "홍길동", List.of("C001")));
        lenient().when(codeMappingService.search(eq(VERSION_ID), eq(customer), anyString(), anyInt())).thenReturn(List.of(
                new CodeRetriever.SearchResult("홍길동", List.of("C001"), 0.9, 1),
                new CodeRetriever.SearchResult("직접 입력", List.of("M01"), 0.2, 2)));
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private void custNmMaskedForUsers() {
        when(codeValueRepository.findByCodeMappingIdAndNameIn(eq(MAPPING_ID), any())).thenReturn(List.of(
                CodeValue.builder().codeMappingId(MAPPING_ID).name("직접 입력").codeValue("M01").build()));
        when(sourcePlanner.plan(QUERY, "operator", 5L, VERSION_ID)).thenReturn(new StatementSourcePlanner.Single(CONNECTION));
        when(accessShapingService.shaperForConnection(CONNECTION, VIEWER)).thenReturn(Optional.of(shaper));
        when(shaper.userCatalog()).thenReturn(new SensitiveMasker.Catalog(
                Map.of("cust_nm", MaskFormat.FULL), Set.of("cust_nm", "cust_cd")));
    }

    private JsonNode outbound(Map<String, Object> args) throws Exception {
        RetrieveCodeMappingHandler handler = new RetrieveCodeMappingHandler(() -> codeMappingService,
                new EditingSemanticReadContext(null, null, null), collectionService::pairsForCurrentViewer);
        return M.readTree(handler.execute(state, RetrieveCodeMappingHandler.TOOL_NAME, args)).path("data");
    }

    private static Map<String, String> entries(JsonNode data) {
        Map<String, String> out = new TreeMap<>();
        data.path("entries").forEach(e -> out.put(e.path("codeValues").get(0).asText(), e.path("name").asText()));
        return out;
    }

    @Test
    void everyEntryGoesOutWithTheCollectedNameMasked_andTheManualOneAsWritten() throws Exception {
        custNmMaskedForUsers();

        assertThat(entries(outbound(Map.of("columnHint", "CUST_CD"))))
                .containsExactlyInAnyOrderEntriesOf(Map.of("C001", "***", "M01", "직접 입력"));
    }

    @Test
    void searchCandidatesGoOutMasked() throws Exception {
        custNmMaskedForUsers();

        JsonNode candidates = outbound(Map.of("columnHint", "CUST_CD", "query", "홍")).path("candidates");

        assertThat(candidates.get(0).path("name").asText()).isEqualTo("***");
        assertThat(candidates.get(0).path("codeValues").toString()).isEqualTo("[\"C001\"]");
        assertThat(candidates.get(1).path("name").asText()).isEqualTo("직접 입력");
    }

    @Test
    void namesFoundByCodeValueGoOutMasked() throws Exception {
        custNmMaskedForUsers();

        JsonNode codes = outbound(Map.of("columnHint", "CUST_CD", "codeValues", List.of("C001", "M01"))).path("codes");

        assertThat(codes.get(0).path("codeValue").asText()).isEqualTo("C001");
        assertThat(codes.get(0).path("names").toString()).isEqualTo("[\"***\"]");
        assertThat(codes.get(1).path("names").toString()).isEqualTo("[\"직접 입력\"]");
    }

    @Test
    void aCollectionQueryWhoseSourceCannotBeFoundMasksEveryCollectedValue() throws Exception {
        when(codeValueRepository.findByCodeMappingIdAndNameIn(eq(MAPPING_ID), any())).thenReturn(List.of(
                CodeValue.builder().codeMappingId(MAPPING_ID).name("직접 입력").codeValue("M01").build()));
        when(sourcePlanner.plan(anyString(), any(), any(), any()))
                .thenThrow(new IllegalArgumentException("읽는 테이블이 없다"));

        assertThat(entries(outbound(Map.of("columnHint", "CUST_CD"))))
                .containsExactlyInAnyOrderEntriesOf(Map.of("***", "***", "M01", "직접 입력"));
    }

    @Test
    void theQueryAgentsOwnToolSeesTheOriginal() throws Exception {
        RetrieveCodeMappingHandler agentTool = new RetrieveCodeMappingHandler(() -> codeMappingService,
                new EditingSemanticReadContext(null, null, null));

        JsonNode data = M.readTree(agentTool.execute(state, RetrieveCodeMappingHandler.TOOL_NAME,
                Map.of("columnHint", "CUST_CD"))).path("data");

        assertThat(entries(data)).containsExactlyInAnyOrderEntriesOf(Map.of("C001", "홍길동", "M01", "직접 입력"));
    }
}
