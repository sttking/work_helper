package com.daquv.quvi.service.mcp.server;

import java.util.List;
import java.util.Set;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sl.SqlSourceRouter;
import com.daquv.quvi.service.sl.SqlTableResolver;
import com.daquv.quvi.service.sl.manifest.SemanticLayerLoader;
import com.daquv.quvi.service.sl.manifest.SemanticNames;
import com.daquv.quvi.service.sl.manifest.SemanticService;

import lombok.RequiredArgsConstructor;

/**
 * 화면 도구가 받은 테이블 이름(그 사람의 테이블 목록이 보인 Semantic Layer 이름)을 DB 의 자리로 푼다 — 소스는 ExecuteSql 이 문장의
 * 소스를 정하는 {@link SqlSourceRouter} 가, DB 의 이름은 그 Semantic Table 이 든다. 그 사람 Universe 의 main 으로 푼다(데이터 표면의
 * 다른 도구와 같다).
 *
 * <p>계약: 받는 것은 Semantic Layer 이름뿐이다 — DB 의 이름으로 쓴 테이블은 없는 테이블이다. 인자로 소스나 DB 이름을 받지 않는 것과
 * 같은 이유다(MSF-SC2). 푼 소스가 그 사람 Universe 의 것인지는 읽는 쪽({@code DbBrowseService})이 다시 잰다.
 */
@Component
@ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
@RequiredArgsConstructor
public class McpScreenTables {

    private final SettingService settingService;
    private final SlVersionService slVersionService;
    private final SqlSourceRouter sqlSourceRouter;
    private final SqlTableResolver sqlTableResolver;
    private final SemanticService semanticService;

    /**
     * @param universeSourceId 테이블이 있는 소스
     * @param schema           DB 의 schema — 없으면 그 소스의 기본 schema
     * @param table            DB 의 테이블 이름
     */
    public record Target(Long universeSourceId, String schema, String table, String semanticTable, SemanticNames names) {

        /**
         * 컬럼 이름 — Semantic Layer 이름이면 DB 의 이름으로, 아니면 쓴 그대로다(미리보기 표의 머리는 DB 의 이름이다). 그 테이블에
         * 실재하는지는 읽는 쪽이 카탈로그로 잰다.
         */
        public String column(String written) {
            if (written == null) {
                return null;
            }
            String semantic = names.column(semanticTable, written);
            if (semantic == null || !semantic.equalsIgnoreCase(written.trim())) {
                return written;
            }
            String physical = names.physicalColumn(semanticTable, semantic);
            return physical == null ? semantic : physical;
        }
    }

    /** @throws BusinessException 그 사람의 Semantic Layer 에 없는 이름이면 REST 의 없는 테이블과 같은 거절 */
    public Target resolve(String userId, String name) {
        Long universeId = settingService.universeIdOf(userId);
        Long versionId = universeId == null ? null
                : slVersionService.findMainVersionForUniverse(universeId).map(LayerVersion::getVersionId).orElse(null);
        if (versionId == null) {
            throw unknown(name);
        }
        SemanticNames names = SemanticNames.of(new SemanticLayerLoader(userId, semanticService, versionId)
                .loadSemanticLayer());
        String semantic = names.table(name);
        // names.table 은 DB 의 이름으로도 푼다 — 화면 도구는 목록의 이름만 받는다.
        if (semantic == null || !semantic.equalsIgnoreCase(name.trim())) {
            throw unknown(name);
        }
        SqlSourceRouter.Route route = sqlSourceRouter.route(versionId, Set.of(semantic));
        if (route.rejected()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, route.rejectReason());
        }
        if (!route.resolved()) {
            throw unknown(name);
        }
        List<SemanticTable> candidates = sqlTableResolver.resolveTables(versionId, Set.of(semantic)).candidates()
                .getOrDefault(semantic, List.of());
        SemanticTable table = candidates.stream()
                .filter(t -> route.universeSourceId().equals(t.getUniverseSourceId()) && semantic.equalsIgnoreCase(t.getName()))
                .findFirst()
                .orElseThrow(() -> unknown(name));
        return new Target(route.universeSourceId(), table.getSchemaName(), table.getTableName(), semantic, names);
    }

    // REST 가 없는 테이블에 내는 것과 같은 거절이다(DbBrowseService#requireColumns).
    private static BusinessException unknown(String name) {
        return new BusinessException(ExceptionMessage.NOT_FOUND, "테이블을 찾을 수 없습니다: " + name);
    }
}
