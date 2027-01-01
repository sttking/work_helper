package com.daquv.quvi.service.nl2sql;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.config.PublicBaseUrl;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.QueryResult;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.migration.boot.Nl2sqlResultOwnedColumnsMigration;
import com.daquv.quvi.repository.Nl2sqlResultRepository;
import com.daquv.quvi.repository.TextStoreRepository;
import com.daquv.quvi.service.approval.PermitService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.atrest.StoredValueCipher;
import com.daquv.quvi.service.dbbrowse.DbBrowseService;
import com.daquv.quvi.service.sql.mask.MaskedValueRegistry;
import com.daquv.quvi.service.download.DownloadLinkSigner;
import com.daquv.quvi.service.notification.NotificationContent;
import com.daquv.quvi.service.notification.NotificationDownloadLinks;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.workflow.TurnAccess;
import com.daquv.quvi.service.workflow.TurnUniverseResolver;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: incident — 2026-12-02: 소스(PROXY gateway)가 앞 행만 주고 끊은 항목을 "행 전부" 로 읽는 길(결과 파일 내려받기,
 * MakeDataResponse 의 AskData 표)이 끊긴 사실을 버리고 앞 행을 전체처럼 냈다 — 합계·행 수가 오류 없이 앞 행의 것이 되고 CSV 는
 * 잘림 표시 없이 그 행만 담았다. 소스가 끊은 항목의 행 전부는 거부한다. 내려받기는 스트림을 연 뒤의 예외를 상태 코드로 못 돌려주므로
 * 문장을 읽기 전, 파일을 만드는 호출에서 거부한다. 거부는 저장본과 다시 읽기를 가르기 전이다 — 다시 돌릴 수 없는 항목도 저장본에서
 * 받은 행을 전체처럼 내지 않는다.
 *
 * Rule: NR-C18, PX-C14
 */
class AllRowsRefuseSourceCutTest extends BaseIntegrationTest {

    private static final int WINDOW = 3;
    private static final long SOURCE = 7L;
    private static final String OWNER = "u-cut-owner";
    private static final List<ColumnHeader> N_COLS = List.of(new ColumnHeader("n", ColumnType.INTEGER));

    @Autowired
    private Nl2sqlResultRepository resultRepository;
    @Autowired
    private TextStoreService textStoreService;
    @Autowired
    private TextStoreRepository textStoreRepository;
    @Autowired
    private Nl2sqlResultRowStore rowStore;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private MaskedValueRegistry maskedValueRegistry;
    @Autowired
    private StoredValueCipher storedValueCipher;

    private Nl2sqlResultStorageService storage;
    private TurnUniverseResolver turnUniverse;
    private DbBrowseService dbBrowse;
    private Nl2sqlResultRowsService rows;

    @BeforeEach
    void setUp() {
        turnUniverse = mock(TurnUniverseResolver.class);
        storage = new Nl2sqlResultStorageService(resultRepository, textStoreService, textStoreRepository, rowStore,
                objectMapper, maskedValueRegistry, storedValueCipher, turnUniverse, mock(TurnAccess.class), mock(Nl2sqlResultOwnedColumnsMigration.class));
        ReflectionTestUtils.setField(storage, "inlineThresholdRows", WINDOW);
        UniverseService universes = mock(UniverseService.class);
        DbSource connection = mock(DbSource.class);
        when(connection.isActive()).thenReturn(true);
        when(universes.dbConnectionForBinding(SOURCE)).thenReturn(Optional.of(connection));
        dbBrowse = mock(DbBrowseService.class);
        rows = new Nl2sqlResultRowsService(storage, universes, dbBrowse, mock(PermitService.class));
        UserFixtures.setAuthentication(UserFixtures.createUser(OWNER));
    }

    @AfterEach
    void clearAuth() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void everyRowOfAnItemTheSourceCutIsRefusedBeforeTheStatementIsRead() {
        String workflowId = seed("wf-cut-all", true);

        assertThatThrownBy(() -> rows.allRows(workflowId, 0))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("앞 행만");
        verify(dbBrowse, never()).prepareStoredStatement(any(), anyString(), anyString(), any(), anyBoolean());
    }

    @Test
    void theFileOfAnItemTheSourceCutIsRefusedWhereTheFileIsMade() {
        String workflowId = seed("wf-cut-file", true);
        Nl2sqlRowsFileService files = new Nl2sqlRowsFileService(rows);

        assertThatThrownBy(() -> files.file(workflowId, 0, Nl2sqlRowsFileService.CSV))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("앞 행만");
        assertThatThrownBy(() -> files.file(workflowId, 0, Nl2sqlRowsFileService.XLSX))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void aCutItemThatCannotRunAgainIsRefusedRatherThanWrittenFromTheRowsReceived() {
        String workflowId = seed("wf-cut-unrunnable", null, true);
        Nl2sqlRowsFileService files = new Nl2sqlRowsFileService(rows);

        assertThatThrownBy(() -> rows.allRows(workflowId, 0))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("앞 행만");
        assertThatThrownBy(() -> files.file(workflowId, 0, Nl2sqlRowsFileService.CSV))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("앞 행만");
    }

    @Test
    void theFullReadOfAnItemTheSourceCutIsRefusedBeforeTheStoredRowsOrAReread() {
        String unrunnable = seed("wf-cut-full-unrunnable", null, true);
        String rerunnable = seed("wf-cut-full-rerunnable", SOURCE, true);

        assertThatThrownBy(() -> rows.readAllRows(unrunnable, 0, OWNER, null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("앞 행만");
        assertThatThrownBy(() -> rows.readAllRows(rerunnable, 0, OWNER, null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("앞 행만");
        verify(dbBrowse, never()).readStoredStatement(any(), anyString(), anyString(), any(), anyInt(), anyInt(),
                anyBoolean(), any());
    }

    @Test
    void aColleaguesLinkToAnItemTheSourceCutIsRefusedAndNotOffered() {
        String workflowId = seed("wf-cut-link", true);
        UserFixtures.setAuthentication(UserFixtures.createUser("u-cut-colleague"));
        when(turnUniverse.answeredWhere(workflowId, "u-cut-colleague")).thenReturn(true);

        assertThat(rows.openableAsViewer(workflowId, 0)).isFalse();
        assertThatThrownBy(() -> rows.allRowsAsViewer(workflowId, 0))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("앞 행만");
        verify(dbBrowse, never()).prepareStoredStatement(any(), anyString(), anyString(), any(), anyBoolean());
    }

    @Test
    void aNotificationCarriesNoRowsLinksForAnItemTheSourceCut() {
        NotificationDownloadLinks links = new NotificationDownloadLinks(signer(), rows, null, new PublicBaseUrl("http://q"));

        NotificationContent.Downloads cut = links.rows(seed("wf-cut-mail", true), 0);
        assertThat(cut.rowsXlsx()).isNull();
        assertThat(cut.rowsCsv()).isNull();

        NotificationContent.Downloads whole = links.rows(seed("wf-whole-mail", false), 0);
        assertThat(whole.rowsXlsx()).startsWith("http://q/files/rows/");
        assertThat(whole.rowsCsv()).startsWith("http://q/files/rows/");
    }

    private static DownloadLinkSigner signer() {
        DownloadLinkSigner signer = mock(DownloadLinkSigner.class);
        when(signer.rowsToken(anyString(), anyInt(), anyString())).thenReturn("token");
        return signer;
    }

    @Test
    void anItemTheSourceDidNotCutIsStillReadWhole() {
        String workflowId = seed("wf-whole-all", false);
        when(turnUniverse.answeredWhere(workflowId, OWNER)).thenReturn(true);

        assertThat(rows.openableAsViewer(workflowId, 0)).isTrue();
        List<Integer> out = new ArrayList<>();
        rows.allRows(workflowId, 0).stream(columns -> { },
                page -> page.forEach(row -> out.add(((Number) row[0]).intValue())));
        assertThat(out).containsExactly(0, 1, 2);
    }

    private String seed(String workflowId, boolean sourceTruncated) {
        return seed(workflowId, SOURCE, sourceTruncated);
    }

    private String seed(String workflowId, Long source, boolean sourceTruncated) {
        List<Object[]> data = new ArrayList<>();
        for (int n = 0; n < WINDOW; n++) {
            data.add(new Object[]{n});
        }
        QueryResult item = new QueryResult("SELECT n FROM t", List.of(), new SqlResult(N_COLS, data, sourceTruncated));
        item.setExecIndex(0);
        item.setUniverseSourceId(source);
        item.setSourceTruncated(sourceTruncated);
        storage.saveItem(workflowId, OWNER, item);
        storage.finalizeTurn(workflowId, OWNER,
                new Nl2sqlResultStorageService.TurnRecord(null, List.of(), List.of(item)));
        return workflowId;
    }
}
