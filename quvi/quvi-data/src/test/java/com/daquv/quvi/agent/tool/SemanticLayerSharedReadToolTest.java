package com.daquv.quvi.agent.tool;

import com.daquv.quvi.agent.nl2sql.tool.GetTableSchemaHandler;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.config.QuviRuntimeConfiguration;
import com.daquv.quvi.dto.setting.Setting;
import com.daquv.quvi.service.sql.SqlServiceFactory;
import com.daquv.quvi.fixture.TestConstants;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.sl.manifest.SemanticService;
import com.daquv.quvi.service.sl.retrieval.ExpressionRetriever;
import com.daquv.quvi.service.sl.retrieval.ExpressionRetrievalApplier;
import com.daquv.quvi.service.sl.retrieval.ExpressionRetrieverLoader;
import com.daquv.quvi.service.sl.retrieval.ExpressionScopeResolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * Purpose:
 * <ul>
 *   <li>invariant — 편집 소비자에게는 조회 응답을 축약하지 않는다. 질문 기준 top-K 좁히기가 걸리면
 *       agent 는 안 보인 expression 을 있는 줄 모른 채 같은 것을 새로 만들므로, 봇 경로는
 *       in-scope 전량을 받는다.</li>
 *   <li>invariant — SL 조회는 호출 시점의 session branch 를 읽는다. 조립 뒤 target branch 가 바뀌면
 *       (fork 승격·사람의 명시 전환) 바뀐 쪽을 읽어야 한다.</li>
 *   <li>refactor-safety — 상세 조회 하나가 element·expression·join 을 한 응답에 담는다.
 *       {@code verify(mock)} 미사용.</li>
 * </ul>
 *
 * Rule: SL-C6, SV-I2
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
public class SemanticLayerSharedReadToolTest {

    private static final Long VERSION_ID = 1L;
    private static final Long OTHER_VERSION_ID = 2L;
    private static final String TABLE = "MIS_PRJ_INFO";
    private static final String OTHER_MODEL = "MIS_EMP_INFO";
    private static final String EXPR = "SUM(amount)";
    private static final String EXPR_2 = "AVG(amount)";
    private static final String JOIN_EXPR =
            "LEFT JOIN MIS_EMP_INFO ON MIS_PRJ_INFO.amount = MIS_EMP_INFO.emp_no";

    // element name "amount" 가 두 expr 에 word-boundary 로 등장 → 둘 다 prefilter 통과.
    // join expr 에 model name 이 단어 경계로 등장 → join 노출.
    private static final String MANIFEST_JSON = "{"
            + "\"semantic_tables\":[{"
            + "  \"name\":\"" + TABLE + "\",\"description\":\"프로젝트 정보\","
            + "  \"columns\":[{\"name\":\"amount\",\"type\":\"number\",\"column\":\"AMT\","
            + "                 \"label\":\"금액\",\"description\":\"수주 금액\"}]"
            + "}],"
            + "\"expressions\":[{\"name\":\"총수주액\",\"expr\":\"" + EXPR + "\"},"
            + "                 {\"name\":\"평균수주액\",\"expr\":\"" + EXPR_2 + "\"}],"
            + "\"join_graph\":{\"edges\":[{"
            + "  \"name\":\"프로젝트-사원\",\"expr\":\"" + JOIN_EXPR + "\"}]}"
            + "}";

    private static final String OTHER_BRANCH_MANIFEST_JSON = "{"
            + "\"semantic_tables\":[{"
            + "  \"name\":\"" + OTHER_MODEL + "\",\"description\":\"사원 정보\","
            + "  \"columns\":[{\"name\":\"emp_no\",\"type\":\"string\",\"column\":\"EMP_NO\"}]"
            + "}],"
            + "\"expressions\":[],\"join_graph\":{\"edges\":[]}}";

    @Mock private SemanticService semanticService;
    @Mock private SqlServiceFactory sqlServiceFactory;
    @Mock private ExpressionScopeResolver scopeResolver;
    @Mock private ExpressionRetrieverLoader retrieverLoader;
    @Mock private ExpressionRetriever retriever;
    @Mock private SettingService settingService;

    private final QuviRuntimeConfiguration config = QuviRuntimeConfiguration.builder()
            .userId("user-1").semanticDialect("postgres").build();

    private GetTableSchemaHandler handler;
    private AgentState agentState;

    @BeforeEach
    public void setUp() {
        when(semanticService.findSemanticLayerJsonByVersionId(VERSION_ID)).thenReturn(MANIFEST_JSON);
        when(semanticService.findSemanticLayerJsonByVersionId(OTHER_VERSION_ID))
                .thenReturn(OTHER_BRANCH_MANIFEST_JSON);
        // resolver pass-through — 후보를 그대로 in-scope 로 본다.
        when(scopeResolver.inScopeExpressions(any(), anyList(), anyCollection(), any()))
                .thenAnswer(inv -> inv.getArgument(1));

        // top-K 를 1 로 조여 둔다 — 좁히기가 걸리면 expression 이 하나만 남는 형상.
        when(settingService.loadSetting(anyString()))
                .thenReturn(Setting.builder().expressionTopK(1).build());
        when(retrieverLoader.load(any())).thenReturn(retriever);
        when(retriever.corpusSize()).thenReturn(2);
        when(retriever.searchTopNExprBodies(anyString(), anyInt(), any())).thenReturn(Set.of(EXPR));

        ExpressionRetrievalApplier applier =
                new ExpressionRetrievalApplier(retrieverLoader, scopeResolver, settingService);
        handler = new GetTableSchemaHandler(
                new EditingSemanticReadContext(semanticService, sqlServiceFactory, config), applier);

        agentState = new AgentState();
        agentState.setWorkflowId(TestConstants.WORKFLOW_ID);
        agentState.setNodeId(TestConstants.NODE_ID);
        agentState.setUserId("user-1");
        agentState.setVersionId(VERSION_ID);
    }

    @Test
    @DisplayName("편집 소비자 응답에는 top-K 좁히기가 걸리지 않는다 — in-scope 전량이 온다")
    public void editConsumerGetsAllInScopeExpressions() throws Exception {
        String result = whenSuccess("GetTableSchema", handler.execute(agentState, "GetTableSchema", Map.of("tables", List.of(TABLE))));

        // topK=1 인데 둘 다 남는다 = 좁히기 미적용.
        assertThat(result).contains(EXPR);
        assertThat(result).contains(EXPR_2);
    }

    @Test
    @DisplayName("조회는 호출 시점의 session branch 를 읽는다 — 조립 뒤 바뀐 versionId 를 따른다")
    public void readsBranchPinnedAtCallTime() throws Exception {
        // 같은 handler 인스턴스로, state 의 target branch 만 바꾼다 (fork 승격·명시 전환과 같은 형상).
        agentState.setVersionId(OTHER_VERSION_ID);

        String result = whenSuccess("GetTableSchema", handler.execute(agentState, "GetTableSchema", Map.of("tables", List.of(OTHER_MODEL))));

        assertThat(result).contains(OTHER_MODEL);
        assertThat(result).doesNotContain(EXPR);
    }

    @Test
    @DisplayName("상세 조회 하나가 element·expression·join 을 한 응답에 담는다")
    public void oneResponseCarriesAllThreeFacets() throws Exception {
        String result = whenSuccess("GetTableSchema", handler.execute(agentState, "GetTableSchema", Map.of("tables", List.of(TABLE))));

        assertThat(result).contains(TABLE);       // table
        assertThat(result).contains("amount");    // element
        assertThat(result).contains(EXPR);        // expression
        assertThat(result).contains(JOIN_EXPR);   // join
    }

    @Test
    @DisplayName("scope 가 떨어뜨린 expression 은 노출되지 않는다")
    public void outOfScopeExpressionIsNotExposed() throws Exception {
        when(scopeResolver.inScopeExpressions(eq(VERSION_ID), anyList(), anyCollection(), any()))
                .thenReturn(List.of());

        String result = whenSuccess("GetTableSchema", handler.execute(agentState, "GetTableSchema", Map.of("tables", List.of(TABLE))));

        assertThat(result).doesNotContain(EXPR);
    }

    @Test
    @DisplayName("어느 묶음에도 없는 이름은 unknownTables 로 되돌아온다")
    public void unknownTableNameIsReportedBack() throws Exception {
        String result = whenSuccess("GetTableSchema", handler.execute(agentState, "GetTableSchema", Map.of("tables", List.of("NO_SUCH_MODEL"))));

        assertThat(result).contains("unknownTables");
        assertThat(result).contains("NO_SUCH_MODEL");
    }

    @Test
    @DisplayName("대소문자만 다른 이름엔 등록 이름이 후보로 온다")
    public void caseOnlyTypoIsSuggested() throws Exception {
        String result = whenSuccess("GetTableSchema", handler.execute(agentState, "GetTableSchema",
                Map.of("tables", List.of(TABLE.toLowerCase()))));

        assertThat(result).contains("didYouMean");
        assertThat(result).contains("\"" + TABLE + "\"");
    }

    @Test
    @DisplayName("비운 요청은 빈 성공이 아니라 MISSING_ARGUMENT 다")
    public void emptyRequestIsMissingArgument() throws Exception {
        String result = whenSuccess("GetTableSchema", handler.execute(agentState, "GetTableSchema", Map.of("tables", List.of())));

        assertThat(result).contains("\"success\":false");
        assertThat(result).contains("MISSING_ARGUMENT");
    }

    @Test
    @DisplayName("target branch 가 없으면 조회 전에 precondition 으로 막는다")
    public void missingVersionIsPrecondition() throws Exception {
        agentState.setVersionId(null);

        String result = whenSuccess("GetTableSchema", handler.execute(agentState, "GetTableSchema", Map.of("tables", List.of(TABLE))));

        assertThat(result).contains("\"success\":false");
        assertThat(result).contains("PRECONDITION_NOT_MET");
    }
}
