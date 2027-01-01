package com.daquv.quvi.service.nl2sql;

import com.daquv.quvi.config.PublicBaseUrl;
import com.daquv.quvi.migration.boot.Nl2sqlResultOwnedColumnsMigration;
import com.daquv.quvi.service.download.DownloadLinkSigner;
import java.time.Clock;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.nl2sql.Nl2sqlResponse;
import com.daquv.quvi.dto.nl2sql.Nl2sqlResultPageDto;
import com.daquv.quvi.dto.nl2sql.Nl2sqlSqlItem;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.QueryResult;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.Nl2sqlResult;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.Nl2sqlResultRepository;
import com.daquv.quvi.repository.TextStoreRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.atrest.StoredValueCipher;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.atrest.SecretCipher;
import com.daquv.quvi.service.sql.mask.MaskedValueRegistry;
import com.daquv.quvi.service.workflow.TurnAccess;
import com.daquv.quvi.service.workflow.TurnUniverseResolver;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: property — 결과 페이지 한 응답의 행 수 상한·기본값 = inline 임계. 임계 하나만 옮기면 둘 다
 * 따라가고, 상한에 깎여도 요청 offset 이 보존돼 응답 limit 만큼 전진하는 호출자가 행을 겹치거나
 * 빠뜨리지 않는다.
 *
 * <p>임계를 낮춰야 하는 케이스는 {@code @TestPropertySource} 대신 손으로 조립한 인스턴스로 본다 — 프로퍼티
 * 하나 때문에 Spring 컨텍스트 변종을 하나 더 만들면 빌드에 부팅 1회가 붙는다({@code SpringContextBudgetTest}).
 *
 * Rule: CB-C2, NR-I5
 */
class Nl2sqlResultPageLimitTest extends BaseIntegrationTest {

    private static final int TOTAL = 12;
    private static final List<ColumnHeader> N_COLS =
            List.of(new ColumnHeader("n", ColumnType.INTEGER));

    @Autowired
    private Nl2sqlResultStorageService storageService;

    @Autowired
    private Nl2sqlResultRefBuilder refBuilder;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private WorkflowRepository workflowRepository;

    @AfterEach
    void clearAuth() {
        SecurityContextHolder.clearContext();
    }

    /** 요청 limit 이 임계를 넘으면 거절이 아니라 임계로 깎이고, 요청 offset 은 그대로 응답에 실린다. */
    @Test
    void limitAboveThresholdIsClampedToThresholdAndOffsetSurvives() {
        int threshold = 5;
        Nl2sqlResultStorageService service = serviceWithThreshold(threshold, "wf-clamp", "u-clamp");
        authAsMaster("u-clamp");

        Nl2sqlResultPageDto page = service.getPage("wf-clamp", 0, 7, 100);

        assertThat(page.getLimit()).isEqualTo(threshold);
        assertThat(page.getOffset()).isEqualTo(7);
    }

    /**
     * 응답 limit 만큼 전진하는 호출자는 전 행을 정확히 한 번씩 본다. 임계의 배수가 아닌 offset 을
     * 만들려고 페이지 크기를 섞는다 — 요청 offset 을 페이지 번호로 내려 잡으면 여기서 행이 겹친다.
     */
    @Test
    void walkingByResponseLimitCoversEveryRowOnce() {
        String workflowId = seed("wf-page-walk", "u-page-walk");
        authAsMaster("u-page-walk");

        int[] requestedLimits = {5, 3};
        List<Integer> seen = new ArrayList<>();
        int offset = 0;
        for (int i = 0; offset < TOTAL; i++) {
            Nl2sqlResultPageDto page = storageService.getPage(
                    workflowId, 0, offset, requestedLimits[i % requestedLimits.length]);
            assertThat(page.getOffset()).isEqualTo(offset);
            page.getRows().forEach(r -> seen.add(((Number) r[0]).intValue()));
            offset += page.getLimit();
        }

        List<Integer> expected = new ArrayList<>();
        for (int n = 0; n < TOTAL; n++) {
            expected.add(n);
        }
        assertThat(seen).containsExactlyElementsOf(expected);
    }

    /**
     * lazy 항목의 ref 가 광고하는 pageSize 는 자기 설정 없이 inline 임계를 따른다 — 광고값이 페이지
     * 상한보다 크면 호출자는 약속보다 적게 받는다.
     */
    @Test
    void advertisedPageSizeFollowsThresholdWithoutItsOwnSetting() {
        int threshold = storageService.getInlineThresholdRows();
        List<Object[]> rows = new ArrayList<>();
        for (int n = 0; n <= threshold; n++) {
            rows.add(new Object[]{n});
        }
        Nl2sqlSqlItem item = Nl2sqlSqlItem.builder().index(0).executableSql("SELECT n FROM t")
                .carrier(new SqlResult(N_COLS, rows)).rowCount(rows.size()).rowsStored(true).build();
        Nl2sqlResponse response = Nl2sqlResponse.builder().workflowId("wf-page-advertise")
                .sqls(new ArrayList<>(List.of(item))).build();

        refBuilder.apply(response);

        Nl2sqlSqlItem.Result result = response.getSqls().get(0).getResult();
        assertThat(result.ref()).isNotNull();
        assertThat(result.ref().pageSize()).isEqualTo(threshold);
    }

    /** 임계보다 큰 page-size 를 따로 설정한 배포는 뜨지 않는다. */
    @Test
    void pageSizeAboveThresholdFailsStartup() {
        Nl2sqlResultRefBuilder builder = new Nl2sqlResultRefBuilder(new DownloadLinkSigner(new byte[32], Clock.systemUTC()), new PublicBaseUrl(""));
        ReflectionTestUtils.setField(builder, "thresholdRows", 100);
        ReflectionTestUtils.setField(builder, "defaultPageSize", 1000);

        assertThatThrownBy(builder::checkPageSizeWithinThreshold)
                .isInstanceOf(IllegalStateException.class);
    }

    /**
     * 임계만 다른 storage service — 행은 읽지 않는다(상한·offset 은 메타에서 갈리므로 store 왕복이
     * 필요 없다). 스텁 기본값이 빈 행 목록을 주므로 페이지는 메타만 담고 돌아온다.
     */
    private Nl2sqlResultStorageService serviceWithThreshold(int threshold, String workflowId,
                                                            String userId) {
        Nl2sqlResultRepository resultRepository = mock(Nl2sqlResultRepository.class);
        when(resultRepository.findByWorkflowId(anyString())).thenReturn(Optional.of(
                Nl2sqlResult.builder().workflowId(workflowId).userId(userId).build()));
        TextStoreService textStore = mock(TextStoreService.class);
        when(textStore.read(eq(TextStoreEntityType.NL2SQL_RESULT), anyString(), eq("exec:index")))
                .thenReturn("[{\"i\":0,\"ok\":true,\"documentIndex\":false,\"dependent\":false,\"rowCount\":"
                        + TOTAL + "}]");

        Nl2sqlResultStorageService service = new Nl2sqlResultStorageService(
                resultRepository, textStore, mock(TextStoreRepository.class), mock(Nl2sqlResultRowStore.class),
                objectMapper, new MaskedValueRegistry(), new StoredValueCipher(SecretCipher.disabled()),
                mock(TurnUniverseResolver.class), mock(TurnAccess.class), mock(Nl2sqlResultOwnedColumnsMigration.class));
        ReflectionTestUtils.setField(service, "inlineThresholdRows", threshold);
        return service;
    }

    private String seed(String workflowId, String userId) {
        List<Object[]> rows = new ArrayList<>();
        for (int n = 0; n < TOTAL; n++) {
            rows.add(new Object[]{n});
        }
        QueryResult item = new QueryResult("SELECT n FROM t", List.of(), new SqlResult(N_COLS, rows));
        item.setExecIndex(0);
        workflowRepository.save(Workflow.builder()
                .workflowId(workflowId).userId(userId)
                .workflowStart(LocalDateTime.now()).workflowStatus(WorkflowStatus.completed)
                .build());
        storageService.finalizeTurn(workflowId, userId,
                new Nl2sqlResultStorageService.TurnRecord(null, List.of(), List.of(item)));
        return workflowId;
    }

    private static void authAsMaster(String userId) {
        UserFixtures.setAuthentication(UserFixtures.createUser(userId), UserFixtures.DEPLOYMENT_ADMIN_ROLES);
    }
}
