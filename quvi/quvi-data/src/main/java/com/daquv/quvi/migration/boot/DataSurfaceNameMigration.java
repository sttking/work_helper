package com.daquv.quvi.migration.boot;

import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Locale;
import java.util.Map;

/**
 * 데이터 표면 이름({@code quvi-nl2sql} → {@code quvi-data})과 저장 질의 도구 이름(SaveQuery 등 → Data Endpoint 도구)이
 * 바뀐 것을 저장된 Tool Policy 에 따라 옮긴다. 다 옮기면 끝났다는 표시를 남기고, 그 뒤 기동은 아무것도 읽지 않는다 — 표시 뒤에
 * 옛 이름과 같은 철자로 저장한 키는 그대로 둔다.
 *
 * <p>함정: 안 옮기면 "읽기만 연다" 같은 운영자의 제한이 말없이 풀린다 — 옛 이름의 정책은 새 이름의 도구에 걸리지 않는다.
 *
 * <p>함정: 옛 버전 instance 가 아직 도는 배포에서는 표시가 남은 뒤 그 instance 가 옛 이름으로 저장한 정책이 옮겨지지 못한다.
 * 모든 instance 를 멈추고 새 버전을 올리면 생기지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DataSurfaceNameMigration implements ApplicationRunner {

    static final String OLD_SURFACE_PREFIX = "quvi-nl2sql:";
    static final String NEW_SURFACE_PREFIX = "quvi-data:";
    static final String MARKER_ID = "data-surface-name";
    private static final Map<String, String> TOOLS = Map.of(
            "savequery", "CreateDataEndpoint",
            "runquery", "CallDataEndpoint",
            "listqueries", "ListDataEndpoints",
            "deletequery", "DeleteDataEndpoint");

    private final ToolPolicyService toolPolicyService;
    private final StartupCorrections startupCorrections;
    private final PlatformTransactionManager transactionManager;

    @Override
    public void run(ApplicationArguments args) {
        if (startupCorrections.done(MARKER_ID)) {
            return;
        }
        try {
            Integer moved = new TransactionTemplate(transactionManager).execute(s -> {
                int rows = toolPolicyService.renameKeys(DataSurfaceNameMigration::renamed);
                startupCorrections.markDone(MARKER_ID);
                return rows;
            });
            if (moved != null && moved > 0) {
                log.info("[DataSurfaceName] Tool Policy {}건을 새 이름으로 옮김", moved);
            }
        } catch (RuntimeException e) {
            // 기동을 멈춘다 — 이대로 뜨면 이 process 가 도는 내내 운영자의 제한이 풀린 채 도구가 불린다.
            // 표시가 없으니 다음 기동이 다시 시도한다.
            throw new IllegalStateException("[DataSurfaceName] Tool Policy 를 새 이름으로 옮기지 못해 기동을 멈춘다", e);
        }
    }

    /** @return 새 이름. 옮길 키가 아니면 null */
    static String renamed(String key) {
        boolean surface = key.regionMatches(true, 0, OLD_SURFACE_PREFIX, 0, OLD_SURFACE_PREFIX.length());
        String tool = surface ? key.substring(OLD_SURFACE_PREFIX.length()) : key;
        String renamedTool = TOOLS.get(tool.toLowerCase(Locale.ROOT));
        if (!surface && renamedTool == null) {
            return null;
        }
        return (surface ? NEW_SURFACE_PREFIX : "") + (renamedTool != null ? renamedTool : tool);
    }
}
