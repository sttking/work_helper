package com.daquv.quvi.service.savedsql;

import java.nio.charset.StandardCharsets;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.dto.savedsql.SavedSqlSaveRequest;
import com.daquv.quvi.entity.SavedSql;
import com.daquv.quvi.entity.SavedSqlSource;
import com.daquv.quvi.repository.SavedSqlRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.dbbrowse.DbBrowseService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.signal.SignalEventRecorder;
import com.daquv.quvi.service.universe.UniverseShareGate;
import com.daquv.quvi.service.user.UserNameService;
import com.daquv.quvi.service.federation.federationsql.StatementSourcePlanner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: boundary — 저장 SQL 이름은 컬럼 폭(255)을 글자가 아니라 UTF-8 바이트로 맞춰 자른다. Oracle 은
 * {@code VARCHAR2(n)} 을 바이트로 재서, 255자로 자른 한글 이름은 Oracle 배포에서만 저장 때 DB 오류로 떨어진다.
 */
class SavedSqlTitleWidthIsBytesTest {

    @Test
    @DisplayName("긴 한글 이름은 UTF-8 255 바이트 안으로 잘려 저장되고, 글자를 쪼개지 않는다")
    void aLongKoreanTitleIsCutToTheColumnWidthInBytes() {
        SavedSql bookmark = SavedSql.builder().userId("user1").universeId(1L).title("old")
                .source(SavedSqlSource.USER).build();
        SavedSqlRepository repository = mock(SavedSqlRepository.class);
        when(repository.findByBookmarkIdAndUserId(1L, "user1")).thenReturn(Optional.of(bookmark));
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf("user1")).thenReturn(1L);
        SavedSqlService service = new SavedSqlService(repository, mock(UserNameService.class),
                mock(TextStoreService.class), settings, mock(UniverseShareGate.class),
                mock(DbSourceService.class), mock(SignalEventRecorder.class), mock(WorkflowRepository.class),
                mock(SelfStandingSqlGuard.class),
                mock(SavedSqlBindingService.class),
                mock(DbBrowseService.class), mock(StatementSourcePlanner.class));

        // 255자 — 글자로는 폭 안이지만 UTF-8 로는 765 바이트다.
        service.update(1L, new SavedSqlSaveRequest("가".repeat(255), "SELECT 1", null, null, null, null), "user1");

        assertThat(bookmark.getTitle().getBytes(StandardCharsets.UTF_8)).hasSizeLessThanOrEqualTo(SavedSql.MAX_TITLE);
        assertThat(bookmark.getTitle()).isEqualTo("가".repeat(85));
    }
}
