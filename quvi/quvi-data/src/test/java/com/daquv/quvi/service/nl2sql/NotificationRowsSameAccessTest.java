package com.daquv.quvi.service.nl2sql;

import com.daquv.quvi.dto.nl2sql.Nl2sqlResultPageDto;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.service.approval.PermitService;
import com.daquv.quvi.service.dbbrowse.DbBrowseService;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultStorageService.ItemIndexEntry;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.sql.access.AccessNotices;
import com.daquv.quvi.service.universe.UniverseService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 알림 응답 화면이 근거 표 뒤로 잇는 행은, 여는 사람이 그 답의 문장을 물은 사람과 똑같이 읽으면 그 turn 이
 * 남긴 행을 근거 표 바로 뒤부터 그대로(다시 조회하지 않는다), 아니면 여는 사람의 신원으로 다시 조회한 그 사람의 결과를 처음부터다.
 * 다시 조회한 행은 그 사람에게 건 Access Rule 의 고지와 이름표를 함께 든다.
 */
class NotificationRowsSameAccessTest {

    private static final String OWNER = "owner";
    private static final String READER = "kim";
    private static final String SQL = "SELECT lot_no FROM WIP_LOT_DAILY";
    private static final List<String> NOTICES = AccessNotices.build(true, Set.of());
    private static final List<Map<String, Object>> RULES = List.of(Map.of("table", "Lots", "type", "where"));

    private final Nl2sqlResultStorageService storage = mock(Nl2sqlResultStorageService.class);
    private final DbBrowseService dbBrowseService = mock(DbBrowseService.class);
    private Nl2sqlResultRowsService rows;

    @BeforeEach
    void setUp() {
        UniverseService universeService = mock(UniverseService.class);
        DbSource conn = mock(DbSource.class);
        when(conn.isActive()).thenReturn(true);
        when(universeService.dbConnectionForBinding(1L)).thenReturn(Optional.of(conn));
        when(storage.isOwnedBy("wf-1", READER)).thenReturn(false);
        when(storage.answeredInUniverseOf("wf-1", READER)).thenReturn(true);
        when(storage.ownerOf("wf-1")).thenReturn(Optional.of(OWNER));
        when(storage.readCanonicalSql("wf-1", 0)).thenReturn(SQL);
        when(storage.readItemIndexEntry("wf-1", 0))
                .thenReturn(Optional.of(new ItemIndexEntry(0, true, false, null, false, 406, 1L)));
        when(storage.pageLimit(anyInt())).thenAnswer(inv -> Math.min(inv.<Integer>getArgument(0), 1000));
        when(storage.noticedPage("wf-1", 0, 50, 356)).thenReturn(page("저장된 행", false));
        DbBrowseService.StoredStatement statement = mock(DbBrowseService.StoredStatement.class);
        when(statement.read(eq(0), anyInt(), any())).thenAnswer(inv -> {
            inv.<SqlExecutor.RowBatchHandler>getArgument(2).onBatch(List.<Object[]>of(new Object[]{"다시 조회한 행"}));
            return false;
        });
        when(statement.accessNotices()).thenReturn(NOTICES);
        when(statement.accessRules()).thenReturn(RULES);
        when(dbBrowseService.prepareStoredStatement(any(), eq(READER), anyString(), isNull(), eq(true)))
                .thenReturn(statement);
        rows = new Nl2sqlResultRowsService(storage, universeService, dbBrowseService, mock(PermitService.class));
        UserFixtures.setAuthentication(UserFixtures.createUser(READER), Set.of());
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void 물은_사람과_똑같이_읽으면_남긴_행_그대로다() {
        when(dbBrowseService.readsAlike(any(), eq(SQL), eq(OWNER), eq(READER))).thenReturn(true);

        Nl2sqlResultRowsService.Continued shown = rows.continueAsViewer("wf-1", 0, 50, 356);

        assertThat(shown.rows().get(0)[0]).isEqualTo("저장된 행");
        assertThat(shown.reread()).isFalse();
        assertThat(shown.start()).isEqualTo(50);
        assertThat(shown.accessNotices()).isEmpty();
    }

    @Test
    void 다르게_읽으면_여는_사람의_결과를_처음부터_다시_조회한다() {
        when(dbBrowseService.readsAlike(any(), eq(SQL), eq(OWNER), eq(READER))).thenReturn(false);

        Nl2sqlResultRowsService.Continued shown = rows.continueAsViewer("wf-1", 0, 50, 356);

        assertThat(shown.rows().get(0)[0]).isEqualTo("다시 조회한 행");
        assertThat(shown.reread()).isTrue();
        assertThat(shown.start()).isZero();
        // 여는 사람에게 새로 건 셰이핑의 고지와 이름표가 그 행과 함께 간다 — 근거 표의 것(물은 사람의 판정)으로 대신하지 않는다.
        assertThat(shown.accessNotices()).isEqualTo(NOTICES);
        assertThat(shown.accessRules()).isEqualTo(RULES);
    }

    private static Nl2sqlResultPageDto page(String value, boolean reread) {
        return Nl2sqlResultPageDto.builder()
                .rowCount(406)
                .rows(List.<Object[]>of(new Object[]{value}))
                .requeriedAt(reread ? LocalDateTime.now() : null)
                .build();
    }
}
