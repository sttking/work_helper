package com.daquv.quvi.service.columnprofile;

import org.springframework.stereotype.Component;

import com.daquv.quvi.dto.query.SqlExecutionOption;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.service.columnprofile.ColumnProfileTargets.Location;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.service.sql.access.AccessShaping;
import com.daquv.quvi.service.sql.access.AccessShapingService;
import com.daquv.quvi.service.sql.access.RequestAttributeContext;
import com.daquv.quvi.service.sql.mask.SensitiveMasker;
import com.daquv.quvi.service.universe.UniverseService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Column Profile 의 값이 이 사람이 그 column 을 스스로 조회해 원본으로 다 볼 수 있는 것인가. profile 은 Operator 의 권한으로 모은
 * 것이라, 값을 사람의 client 로 내보내는 자리는 먼저 이것을 묻는다.
 *
 * <p>계약: 값을 모은 그 문장에 이 사람의 Access Rule 이 하나라도 걸리거나(거부·행 제한·열 제한) 그 column 이 이 사람에게 가려지면
 * 아니다. 판정하지 못해도 아니다. 일부만 볼 수 있는 사람에게 일부만 내지 않는다 — 모자란 목록은 있는 값을 누른다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ColumnValueReach {

    private final UniverseService universeService;
    private final AccessShapingService accessShapingService;
    private final InformationSchemaService informationSchemaService;

    public boolean readableInFull(String userId, Location location) {
        try {
            DbSource connection = universeService.dbConnectionForBinding(location.universeSourceId()).orElse(null);
            if (connection == null) {
                return false;
            }
            String sql = ProfilingStatement.of(connection, location,
                    informationSchemaService.resolveSchema(null, connection)).valuesSql();
            AccessShaping shaping = accessShapingService.shapeForConnection(sql, connection, userId,
                    SqlExecutionOption.EXECUTE, "column-values", RequestAttributeContext.current());
            if (shaping.rejected() || shaping.applied()) {
                return false;
            }
            SensitiveMasker.Catalog masks = accessShapingService.shaperForConnection(connection, userId)
                    .map(shaper -> shaper.userCatalog()).orElse(null);
            return !SensitiveMasker.touchesSensitive(masks, sql, null);
        } catch (RuntimeException e) {
            log.warn("Column Profile 값을 볼 수 있는지 판정하지 못해 내지 않는다: {}", e.getClass().getSimpleName());
            return false;
        }
    }
}
