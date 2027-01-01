package com.daquv.quvi.service.report;

import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.savedsql.SavedSqlBindingService;
import com.daquv.quvi.service.federation.federationsql.StatementSourcePlanner;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultStorageService;
import org.springframework.beans.factory.ObjectProvider;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.lenient;

/**
 * 소스를 정할 근거가 없는 {@link ReportDatasetSource} — Universe 가 없어 유도도 바로잡기도 서지 않고, Saved SQL 이 없는 데이터셋은
 * {@code dbConnectionService} 의 기본 좌표로 간다. 실행 좌표가 관심이 아닌 보고서 테스트가 쓴다.
 */
final class ReportDatasetSourceStubs {

    private ReportDatasetSourceStubs() {
    }

    static ReportDatasetSource defaultingTo(DbSourceService dbConnectionService) {
        return defaultingTo(dbConnectionService, mock(SavedSqlBindingService.class));
    }

    /** Saved SQL 이 있는 데이터셋은 {@code savedSqlBindingService} 가 돌려주는 좌표로 간다. */
    static ReportDatasetSource defaultingTo(DbSourceService dbConnectionService,
                                            SavedSqlBindingService savedSqlBindingService) {
        // Mockito 는 Long 반환 mock 에 0 을 돌려준다 — "유도 안 됨" 은 null 로 명시한다.
        StatementSourcePlanner planner = mock(StatementSourcePlanner.class);
        lenient().when(planner.deriveBinding(any(), any(), any())).thenReturn(null);
        return new ReportDatasetSource(mock(Nl2sqlResultStorageService.class), mock(SettingService.class),
                mock(UniverseService.class), planner, dbConnectionService, savedSqlBindingService, mock(ObjectProvider.class));
    }
}
