package com.daquv.quvi.migration.boot;

import java.util.Map;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quvi.dto.savedsql.ParameterOrigin;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.SavedSqlRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.savedsql.SavedSqlBindingService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Saved SQL 행의 작은 값 셋(좌표 바로잡기 표시, 만든 보고서, 파라미터 출처)을 text_store(SQL_BOOKMARK) 칸에서 그 행의 컬럼으로 한 번
 * 옮긴다. 다 옮기면 끝 표시를 남기고 그 뒤 기동은 아무것도 읽지 않는다. 옛 칸은 지우지 않는다 — 행을 지울 때 함께 지워진다.
 *
 * <p>컬럼에 이미 값이 있는 행은 덮지 않는다 — 새 코드가 이 변환보다 먼저 쓴 값이다. 주인 행이 없거나 읽지 못하는 값은 옮기지 않는다.
 *
 * <p>함정: 옛 버전 instance 가 아직 도는 배포에서는 표시가 선 뒤 그 instance 가 옛 칸에 쓴 값이 옮겨지지 못한다. 모든 instance 를
 * 멈추고 새 버전을 올리면 생기지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SavedSqlOwnedColumnsMigration implements ApplicationRunner {

    static final String MARKER_ID = "saved-sql-owned-columns";

    // 옛 text_store 칸의 fieldName — 배포에 저장된 키라 바꾸지 않는다.
    static final String COORDINATE_CHECKED_FIELD = "coordinateChecked";
    static final String MADE_BY_REPORT_FIELD = "madeByReportId";
    static final String PARAMETER_ORIGIN_FIELD = "parameterOrigin";

    private final TextStoreService textStoreService;
    private final StartupCorrections startupCorrections;
    private final SavedSqlRepository savedSqlRepository;
    private final PlatformTransactionManager transactionManager;

    @Override
    public void run(ApplicationArguments args) {
        if (startupCorrections.done(MARKER_ID)) {
            return;
        }
        try {
            Integer moved = new TransactionTemplate(transactionManager).execute(status -> migrate());
            log.info("[SavedSqlOwnedColumns] Saved SQL 의 작은 값 {}개를 행의 컬럼으로 옮김", moved);
        } catch (RuntimeException e) {
            // 표시가 없으니 다음 기동이 다시 시도한다 — 한 트랜잭션이라 옮긴 값도 함께 물러났다.
            log.error("[SavedSqlOwnedColumns] 옮기지 못함 — 다음 기동이 다시 시도한다", e);
        }
    }

    private int migrate() {
        int moved = 0;
        for (String bookmarkId : read(COORDINATE_CHECKED_FIELD).keySet()) {
            Long id = parseId(bookmarkId);
            if (id != null) {
                moved += savedSqlRepository.setCoordinateChecked(id, Boolean.TRUE);
            }
        }
        for (Map.Entry<String, String> e : read(MADE_BY_REPORT_FIELD).entrySet()) {
            Long id = parseId(e.getKey());
            Long reportId = parseId(e.getValue());
            if (id != null && reportId != null) {
                moved += savedSqlRepository.setMadeByReportIdIfAbsent(id, reportId);
            }
        }
        for (Map.Entry<String, String> e : read(PARAMETER_ORIGIN_FIELD).entrySet()) {
            Long id = parseId(e.getKey());
            // 모르는 값은 칸이 없는 것과 같다 — 읽는 쪽도 그렇게 읽었다.
            ParameterOrigin origin = SavedSqlBindingService.parseOrigin(e.getValue());
            if (id != null && origin != null) {
                moved += savedSqlRepository.setParameterOriginIfAbsent(id, origin.name());
            }
        }
        startupCorrections.markDone(MARKER_ID);
        return moved;
    }

    private Map<String, String> read(String field) {
        return textStoreService.readAllByField(TextStoreEntityType.SQL_BOOKMARK, field);
    }

    private static Long parseId(String raw) {
        try {
            return raw == null || raw.isBlank() ? null : Long.valueOf(raw.strip());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
