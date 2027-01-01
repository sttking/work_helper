package com.daquv.quvi.migration.boot;

import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.entity.PromptMain;
import com.daquv.quvi.entity.ResponseFormatMain;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.repository.PromptMainRepository;
import com.daquv.quvi.repository.ResponseFormatMainRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.agent.ContextScopeKind;
import com.daquv.quvi.service.agent.ContextScopeService;
import com.daquv.quvi.service.sl.SlVersionQueryService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;

/**
 * prompt·response format 의 agentTypes 를 version 행의 조인 테이블에서 Universe 단위 저장소({@link ContextScopeService})로
 * 한 번 옮긴다. 값을 옮기는 것이라 changeset 이 아니라 앱 러너다 — 옛 테이블은 남고 안 읽힌다.
 *
 * <p>Universe·종류마다 키가 없을 때만 돈다. <b>active main 의 행 전부</b>를 이름으로 적되 태그가 없던
 * 행은 빈 set 으로 적는다 — 그래야 뒤이어 도는 seed 가 "이름이 없다" 고 보고 릴리스 기본값으로 덮지
 * 않는다(그 행이 universal 이었던 것은 이 배포의 선택이다). 그래서 {@link com.daquv.quvi.config.bootstrap.SeedLoader}
 * 보다 먼저 돌아야 하고, 그 클래스도 시드 전에 여기를 한 번 더 부른다.
 *
 * <p>옛 조인 테이블이 없는 배포(신규 설치·테스트 DB)에서는 태그 없이 이름만 적는다.
 */
@Slf4j
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
@RequiredArgsConstructor
public class ContextScopeMigration implements ApplicationRunner {

    private final UniverseRepository universeRepository;
    private final SlVersionQueryService versionQueryService;
    private final ContextScopeService contextScopeService;
    private final PromptMainRepository promptMainRepository;
    private final ResponseFormatMainRepository responseFormatMainRepository;
    private final DataSource dataSource;
    private final PlatformTransactionManager transactionManager;

    @PersistenceContext
    private EntityManager entityManager;

    @Override
    public void run(ApplicationArguments args) {
        // this.migrate 는 프록시를 지나지 않아 @Transactional 이 걸리지 않는다 — 두 종류를 한 트랜잭션으로 묶으려면 여기서 연다.
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        for (Universe universe : universeRepository.findAll()) {
            Long universeId = universe.getUniverseId();
            try {
                tx.executeWithoutResult(status -> migrate(universeId));
            } catch (RuntimeException e) {
                // 한 Universe 의 실패가 다른 Universe 의 이행과 기동을 막지 않는다 — SeedLoader 가 시드 전에 같은 이행을 다시 부른다.
                log.error("[ContextScope] universeId={} 옮기지 못함", universeId, e);
            }
        }
    }

    /** 멱등 — 키가 이미 있는 종류는 건너뛴다. main 이 없는 Universe 는 적을 이름이 없어 건너뛴다. */
    @Transactional
    public void migrate(Long universeId) {
        LayerVersion main = versionQueryService.findMainVersion(universeId).orElse(null);
        if (main == null) {
            return;
        }
        Long versionId = main.getVersionId();
        migrateKind(ContextScopeKind.PROMPT, universeId,
                names(promptMainRepository.findByVersionId(versionId), PromptMain::getPromptName),
                "quvi_prompt_pipeline_type", "prompt_id", "quvi_prompt_main", "prompt_name", versionId);
        migrateKind(ContextScopeKind.RESPONSE_FORMAT, universeId,
                names(responseFormatMainRepository.findByVersionId(versionId), ResponseFormatMain::getFormatName),
                "quvi_response_format_pipeline_type", "response_format_id",
                "quvi_response_format_main", "format_name", versionId);
    }

    private void migrateKind(ContextScopeKind kind, Long universeId, Map<String, Set<AgentType>> scopes,
                             String joinTable, String joinColumn, String mainTable, String nameColumn,
                             Long versionId) {
        if (contextScopeService.legacyExists(kind, universeId)) {
            return;
        }
        int tagged = 0;
        if (tableExists(joinTable)) {
            // ANSI 조인 하나 — 옛 매핑은 엔티티에서 걷혔으므로 native 로만 읽을 수 있다.
            @SuppressWarnings("unchecked")
            List<Object[]> rows = entityManager.createNativeQuery(
                    "SELECT m." + nameColumn + ", p.pipeline_type FROM " + joinTable + " p"
                            + " JOIN " + mainTable + " m ON m.id = p." + joinColumn
                            + " WHERE m.version_id = ?1")
                    .setParameter(1, versionId)
                    .getResultList();
            for (Object[] row : rows) {
                String name = (String) row[0];
                String type = (String) row[1];
                if (name == null || type == null || type.isBlank()) continue;
                Set<AgentType> read = AgentType.fromStored(type);
                // 모르는 태그는 옮기지 않는다
                if (read.isEmpty()) continue;
                scopes.computeIfAbsent(name, k -> EnumSet.noneOf(AgentType.class)).addAll(read);
                tagged++;
            }
        }
        contextScopeService.legacyReplaceAll(kind, universeId, scopes);
        log.info("[ContextScope] migrated {}: universeId={} names={} tags={}",
                kind, universeId, scopes.size(), tagged);
    }

    private static <T> Map<String, Set<AgentType>> names(List<T> rows, Function<T, String> name) {
        Map<String, Set<AgentType>> out = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (T row : rows) {
            String n = name.apply(row);
            if (n != null && !n.isBlank()) out.putIfAbsent(n, EnumSet.noneOf(AgentType.class));
        }
        return out;
    }

    /**
     * 식별자 케이스는 DBMS 마다 갈린다(PostgreSQL 소문자·Oracle/H2 대문자) — 둘 다 물어본다. 이 연결의 catalog·schema 안에서만 찾는다:
     * 같은 인스턴스의 옆 schema 에 옛 테이블이 남아 있다고 이 schema 에 있는 것은 아니고, 그 위에 이어지는 조인은 이 schema 를 읽다 실패해
     * 기동을 멈춘다.
     */
    private boolean tableExists(String table) {
        try (Connection conn = dataSource.getConnection()) {
            DatabaseMetaData meta = conn.getMetaData();
            for (String candidate : List.of(table, table.toUpperCase(Locale.ROOT))) {
                try (ResultSet rs = meta.getTables(conn.getCatalog(), conn.getSchema(), candidate, new String[] {"TABLE"})) {
                    if (rs.next()) return true;
                }
            }
            return false;
        } catch (Exception e) {
            log.warn("[ContextScope] 옛 테이블 존재 확인 실패 — 태그 없이 이름만 옮긴다: {} ({})",
                    table, e.toString());
            return false;
        }
    }
}
