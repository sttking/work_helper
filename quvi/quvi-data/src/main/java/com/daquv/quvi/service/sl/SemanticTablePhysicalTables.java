package com.daquv.quvi.service.sl;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.entity.UniverseSource;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.UniverseSourceRepository;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * semantic table 이 가리키는 물리 테이블 — {@code (소스, database, schema, table)} 넷이 가른다.
 * 빈 database·schema 는 그 소스의 기본값이고, 이름은 대소문자를 가리지 않는다. DB 제약으로는 이 두 규칙을
 * 표현할 수 없어 유일성은 여기서 진다.
 */
@Component
@RequiredArgsConstructor
public class SemanticTablePhysicalTables {

    private final SemanticTableRepository tableRepository;
    private final UniverseSourceRepository universeSourceRepository;
    private final DbSourceRepository dbConnectionRepository;
    private final InformationSchemaService informationSchemaService;

    /** 비교용 좌표 — 기본값을 채우고 소문자로 눕힌 값이라 저장·표시에 쓰지 않는다. */
    public record Coordinate(Long universeSourceId, String database, String schema, String table) {}

    /** 소스의 기본 database·schema. 한 번의 작업 동안만 들고 있는다 — 소스 설정은 바뀔 수 있다. */
    public final class Defaults {
        private final Map<Long, String[]> bySource = new HashMap<>();

        public Coordinate of(SemanticTable table) {
            return of(table.getUniverseSourceId(), table.getDbName(), table.getSchemaName(), table.getTableName());
        }

        public Coordinate of(Long universeSourceId, String database, String schema, String table) {
            String[] defaults = bySource.computeIfAbsent(universeSourceId, SemanticTablePhysicalTables.this::loadDefaults);
            return new Coordinate(universeSourceId,
                    normalize(isBlank(database) ? defaults[0] : database),
                    normalize(isBlank(schema) ? defaults[1] : schema),
                    normalize(table));
        }
    }

    public Defaults defaults() {
        return new Defaults();
    }

    /**
     * 이 version 에서 그 물리 테이블을 가리키는 semantic table. 빈 database·schema 는 소스의 기본값이다.
     */
    public Optional<SemanticTable> find(Long versionId, Long universeSourceId,
                                        String database, String schema, String table) {
        return findAll(versionId, universeSourceId, database, schema, table).stream().findFirst();
    }

    /** 유일성이 깨졌는지 보려는 호출자용 — 정상인 version 에서는 많아야 하나다. */
    public List<SemanticTable> findAll(Long versionId, Long universeSourceId,
                                       String database, String schema, String table) {
        if (isBlank(table)) return List.of();
        Defaults defaults = defaults();
        Coordinate wanted = defaults.of(universeSourceId, database, schema, table);
        return tableRepository.findAllByVersionIdAndUniverseSourceIdAndTableNameIgnoreCase(
                        versionId, universeSourceId, table).stream()
                .filter(m -> defaults.of(m).equals(wanted))
                .toList();
    }

    private String[] loadDefaults(Long universeSourceId) {
        DbSource conn = universeSourceId == null ? null : universeSourceRepository.findById(universeSourceId)
                .map(UniverseSource::getSourceId)
                .flatMap(dbConnectionRepository::findById)
                .orElse(null);
        if (conn == null) return new String[]{null, null};
        String schema;
        try {
            schema = informationSchemaService.resolveSchema(null, conn);
        } catch (BusinessException e) {
            // introspection 을 모르는 dialect — 기본 schema 를 모르면 빈 값과 적은 값을 서로 다른 것으로 본다.
            schema = null;
        }
        return new String[]{conn.resolveCatalogQualifier(), schema};
    }

    private static String normalize(String value) {
        return isBlank(value) ? null : value.trim().toLowerCase(Locale.ROOT);
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
