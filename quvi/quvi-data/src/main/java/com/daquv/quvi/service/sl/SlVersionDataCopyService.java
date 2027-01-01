package com.daquv.quvi.service.sl;

import com.daquv.quvi.entity.RetrievalConfig;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticExpression;
import com.daquv.quvi.entity.SemanticJoin;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.RetrievalConfigRepository;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextService;
import com.daquv.quvi.service.tooltuning.ToolTuningService;
import com.daquv.quvi.service.prompt.PromptManagementService;
import com.daquv.quvi.service.responseformat.ResponseFormatManagementService;
import com.daquv.quvi.service.sl.SlVersionCopyRegistry.Entry;
import com.daquv.quvi.service.sl.SlVersionCopyRegistry.Policy;
import com.daquv.quvi.service.decision.DecisionExampleVersionService;
import com.daquv.quvi.service.decoding.DecodingRuleVersionService;
import com.daquv.quvi.service.document.DocumentVersionService;
import com.daquv.quvi.service.sl.codemapping.CodeMappingVersionService;
import com.daquv.quvi.service.sl.retrieval.RetrievalConfigService;
import com.daquv.quvi.service.eval.EvalCaseVersionService;
import com.daquv.quvi.service.tool.ToolManagementService;

import jakarta.persistence.Column;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;

import com.daquv.quvi.service.agent.WiringVersioning;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 한 SL version 의 내용을 다른 version 으로 옮긴다 — branch fork / merge / partialMerge / revert 의 공통 경로.
 *
 * <p><b>논리 id 는 보존된다.</b> 모든 SL 행이 {@code (논리 id, version_id)} 로 키되므로 복사본은 원본과
 * 같은 id 를 그대로 든다. 그래서 자식의 부모 포인터를 다시 엮을 필요가 없고, 이 서비스에 id 매핑
 * 자료구조가 하나도 없다 — id 를 다시 엮는 remap 은 자식 복사 누락의 공통 원인이었다.
 *
 * <p><b>복사할 테이블 목록은 {@link SlVersionCopyRegistry} 가 소유한다.</b> 여기에 테이블 이름을 직접
 * 적지 말 것 — 목록이 코드 안에 흩어지면 새 테이블이 빠져도 아무도 모른다.
 *
 * <p>복사 중 id 를 한 건도 발급하지 않으므로 {@code nextval} 왕복이 없고 문장이 순수 ANSI 다.
 * 본문(description 등)도 앱으로 읽어 오지 않고 문장 하나로 옮긴다 — text_store 키가 {@code {versionId}:{id}}
 * 라 문자열 결합이 필요한데, 그 문법이 벤더마다 갈리므로 그 문장만 HQL({@code concat}·{@code cast})로 써서
 * dialect 가 벤더 문법으로 바꾸게 한다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SlVersionDataCopyService {

    private final EntityManager entityManager;
    private final RetrievalConfigRepository retrievalConfigRepository;
    private final RetrievalConfigService retrievalConfigService;
    private final PromptManagementService promptManagementService;
    private final ToolManagementService toolManagementService;
    private final ResponseFormatManagementService responseFormatManagementService;
    private final AgentCustomContextService agentCustomContextService;
    private final WiringVersioning wiringVersioning;
    private final CodeMappingVersionService codeMappingVersionService;
    private final DocumentVersionService documentVersionService;
    private final DecodingRuleVersionService decodingRuleVersionService;
    private final DecisionExampleVersionService decisionExampleVersionService;
    private final EvalCaseVersionService evalCaseVersionService;
    private final VersionSettingService versionSettingService;
    private final ToolTuningService toolTuningService;

    private static final String DESCRIPTION_FIELD = "description";

    @Transactional
    public void copyVersionData(Long fromVersionId, Long toVersionId) {
        SlDiffMemo.forget(toVersionId);
        // 아래는 전부 bulk 문장(native·HQL DML)이라 persistence context 를 보지 않는다. 대상 version 행이 아직
        // 안 나간 상태로 INSERT 가 돌면 version FK 에 걸린다.
        entityManager.flush();

        Map<String, Integer> copied = new LinkedHashMap<>();

        for (Entry entry : SlVersionCopyRegistry.ENTRIES) {
            if (entry.policy() != Policy.SQL) continue;
            copied.put(tableOf(entry.entity()), copyRows(entry, fromVersionId, toVersionId));
        }

        copyTextRows(TextStoreEntityType.GRAPH_COLUMN, DESCRIPTION_FIELD,
                SemanticColumn.class, "columnId", fromVersionId, toVersionId);
        copyTextRows(TextStoreEntityType.EXPRESSION, SemanticExpression.EXPR_FIELD,
                SemanticExpression.class, "expressionId", fromVersionId, toVersionId);
        copyTextRows(TextStoreEntityType.JOIN, SemanticJoin.EXPR_FIELD,
                SemanticJoin.class, "joinId", fromVersionId, toVersionId);
        copyTextRows(TextStoreEntityType.GRAPH_TABLE, TableSourceCommentHelper.FIELD,
                SemanticTable.class, "tableId", fromVersionId, toVersionId);

        copied.put("quvi_retrieval_config", copyRetrievalConfig(fromVersionId, toVersionId));

        log.info("Version data copied: from={} to={}, {}", fromVersionId, toVersionId, copied);
    }

    /**
     * {@code INSERT INTO t (cols) SELECT cols(version_id 자리는 대상 version) FROM t WHERE version_id = ?}.
     *
     * <p>컬럼 목록을 엔티티 매핑에서 뽑는 이유: 손으로 적으면 컬럼이 늘 때마다 여기가 조용히 뒤처지고,
     * 그 컬럼만 복사에서 빠진다. {@code @Transient} 는 자연히 빠지고 매핑되지 않은 레거시 컬럼도
     * 대상이 아니다 — JPA 가 쓰지 않는 값을 복사가 옮길 이유가 없다.
     */
    private int copyRows(Entry entry, Long fromVersionId, Long toVersionId) {
        return entityManager.createNativeQuery(copyStatement(entry))
                .setParameter(1, toVersionId)
                .setParameter(2, fromVersionId)
                .executeUpdate();
    }

    /**
     * 본문은 행이 아니라 text_store 에 산다. 논리 id 가 보존되므로 대상 키는 원본 키의 version 만 바꾼 것이다 —
     * 원본 SL 행과 이어 붙여 키를 문장 안에서 만들고, chunk 행을 seq 째 그대로 옮긴다.
     *
     * <p>키를 원본 SL 행에서 만드는 이유: {@code entity_id LIKE '{from}:%'} 로 고르면 원본 SL 행이 없는 본문까지
     * 옮기고, 비-C collation 에서는 LIKE 가 PK 인덱스를 못 타 그 type 의 본문 전체(모든 version 몫)를 훑는다.
     * 등호 조인이라 원본 키마다 PK 를 찾아 들어간다.
     */
    private void copyTextRows(TextStoreEntityType type, String fieldName, Class<?> sourceEntity, String idAttribute,
                              Long fromVersionId, Long toVersionId) {
        String id = "cast(s." + idAttribute + " as String)";
        String source = sourceEntity.getSimpleName() + " s";
        String sourceWhere = "s.versionId = :fromVersionId";
        // 대상 version 은 새로 만든 것이라 비어 있는 게 보통이지만, 남은 행이 있으면 INSERT 가 PK 에 걸린다.
        entityManager.createQuery("delete from TextStore t where t.entityType = :type and t.fieldName = :field"
                        + " and t.entityId in (select concat(:toPrefix, " + id + ") from " + source
                        + " where " + sourceWhere + ")")
                .setParameter("type", type.code())
                .setParameter("field", fieldName)
                .setParameter("toPrefix", SlTextStoreKey.prefix(toVersionId))
                .setParameter("fromVersionId", fromVersionId)
                .executeUpdate();
        entityManager.createQuery("insert into TextStore (entityType, entityId, fieldName, seq, content)"
                        + " select t.entityType, concat(:toPrefix, " + id + "), t.fieldName, t.seq, t.content"
                        + " from " + source + ", TextStore t where " + sourceWhere
                        + " and t.entityType = :type and t.fieldName = :field"
                        + " and t.entityId = concat(:fromPrefix, " + id + ")")
                .setParameter("type", type.code())
                .setParameter("field", fieldName)
                .setParameter("toPrefix", SlTextStoreKey.prefix(toVersionId))
                .setParameter("fromPrefix", SlTextStoreKey.prefix(fromVersionId))
                .setParameter("fromVersionId", fromVersionId)
                .executeUpdate();
    }

    /**
     * retrieval weight override — version-scoped sparse row 라 안 옮기면 merge 로 새 main 이 생길
     * 때마다 튜닝 결과가 조용히 default 로 되돌아간다(auto-tune 은 active main 에 쓰므로 소실되는 쪽이
     * 언제나 운영 중인 값이다). global(version_id IS NULL) 은 fall-through 로 이미 공유되므로 대상이
     * 아니다.
     *
     * <p>여기만 엔티티를 거치는 이유는 PK 가 복합이 아니라서다 — {@code config_id} 를 그대로 넣으면
     * 충돌한다. 자연키가 {@code (domain, config_key)} 라 재발급이 무해하고 가리키는 자식도 없다.
     */
    private int copyRetrievalConfig(Long fromVersionId, Long toVersionId) {
        List<RetrievalConfig> sources = retrievalConfigRepository.findByVersionId(fromVersionId);
        if (sources.isEmpty()) return 0;
        List<RetrievalConfig> copies = new ArrayList<>(sources.size());
        for (RetrievalConfig source : sources) {
            copies.add(RetrievalConfig.builder()
                    .versionId(toVersionId)
                    .domain(source.getDomain())
                    .configKey(source.getConfigKey())
                    .configValue(source.getConfigValue())
                    .build());
        }
        retrievalConfigRepository.saveAll(copies);
        // repository 직접 쓰기라 RetrievalConfigService.set 이 하던 무효화가 빠져 있다.
        retrievalConfigService.invalidateVersion(toVersionId);
        return copies.size();
    }

    /**
     * context 네 종(prompt·tool·response format·전역 규칙)을 원본 version 에서 대상 version 으로 복사한다.
     *
     * <p>이들도 커밋마다 자기 행을 갖는 branch 방식이므로, Branch 생성뿐 아니라
     * <b>새 main 커밋을 만드는 경로도 이것을 불러야 한다</b> — 안 부르면 그 커밋의 prompt 가 0 건이
     * 되어 그 version 으로 도는 Agent이 선다.
     */
    @Transactional
    public void copyContextToVersion(Long fromVersionId, Long toVersionId) {
        SlDiffMemo.forget(toVersionId);
        promptManagementService.forkToScope(fromVersionId, toVersionId);
        toolManagementService.forkToScope(fromVersionId, toVersionId);
        responseFormatManagementService.forkToScope(fromVersionId, toVersionId);
        // 규칙도 프롬프트에 실리는 텍스트라 같은 시점에 복사한다 — 두 scope 모두, 전역 소유만.
        agentCustomContextService.forkToScope(fromVersionId, toVersionId);
        // 배선(node 배선·agentTypes)은 위 행들을 이름으로 가리킨다 — 같은 시점의 것이 같이 가야 한다.
        wiringVersioning.forkToScope(fromVersionId, toVersionId);
        // Code Mapping 도 행이 새 id 를 받는 복사라 같은 자리다 — 지난 main 커밋도 사본을 들어야 revert 가 비우지 않는다.
        codeMappingVersionService.forkToScope(fromVersionId, toVersionId);
        // Document Query 와 쓴 Document 항목도 사람이 쓴 것이라 커밋마다 사본을 든다 — 문서 자체는 version 들이 함께 쓴다.
        documentVersionService.forkToScope(fromVersionId, toVersionId);
        // Decoding Rule 도 사람이 쓴 정의라 커밋마다 사본을 든다 — 규칙이 쓰는 값(Column Profile)은 version 밖이다.
        decodingRuleVersionService.forkToScope(fromVersionId, toVersionId);
        // Training Example 도 사람이 고른 정답이라 커밋마다 쓰는 예제의 id 를 든다 — 본문은 복사하지 않는다.
        decisionExampleVersionService.forkToScope(fromVersionId, toVersionId);
        // Eval Case 도 새 main 커밋을 만드는 모든 경로가 지나는 이 자리에서 복사한다 — 빠지면 그 커밋의 채점 기준이 0 건이다.
        evalCaseVersionService.copyToVersion(fromVersionId, toVersionId);
        // LLM·agent·채점 기본값도 커밋마다 자기 사본을 든다 — 빠지면 그 커밋으로 도는 질의가 제품 기본값으로 떨어진다.
        versionSettingService.forkToScope(fromVersionId, toVersionId);
        toolTuningService.forkToScope(fromVersionId, toVersionId);
        log.info("Context copied: {} -> {}", fromVersionId, toVersionId);
    }

    /**
     * 한 테이블의 복사 문장. {@code ?1} = 대상 version, {@code ?2} = 원본 version.
     *
     * <p>순수 ANSI 다 — id 를 발급하지 않으므로 {@code nextval} 이 들어갈 자리가 없고, 벤더별 시퀀스
     * 문법 문제가 발생하지 않는다. 문자열을 조립하지만 값은 전부 파라미터라 주입 표면도 없다
     * (테이블·컬럼 이름은 엔티티 매핑에서 온다).
     */
    static String copyStatement(Entry entry) {
        String table = tableOf(entry.entity());
        List<String> columns = mappedColumns(entry.entity());

        StringBuilder select = new StringBuilder();
        for (String column : columns) {
            if (select.length() > 0) select.append(", ");
            select.append("version_id".equals(column) ? "?1" : column);
        }
        return "INSERT INTO " + table + " (" + String.join(", ", columns) + ")"
                + " SELECT " + select + " FROM " + table + " WHERE version_id = ?2"
                + (entry.extraWhere() == null ? "" : " AND " + entry.extraWhere());
    }

    static String tableOf(Class<?> entity) {
        Table table = entity.getAnnotation(Table.class);
        if (table == null || table.name().isEmpty()) {
            throw new IllegalStateException("No @Table(name) on " + entity.getSimpleName());
        }
        return table.name();
    }

    /** 엔티티가 실제로 읽고 쓰는 컬럼 — 선언 순서를 유지해 INSERT/SELECT 가 짝을 이룬다. */
    static List<String> mappedColumns(Class<?> entity) {
        List<String> columns = new ArrayList<>();
        for (Field field : entity.getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers()) || field.isSynthetic()) continue;
            if (field.isAnnotationPresent(Transient.class)) continue;
            Column column = field.getAnnotation(Column.class);
            if (column == null || column.name().isEmpty()) continue;
            columns.add(column.name());
        }
        if (!columns.contains("version_id")) {
            throw new IllegalStateException(entity.getSimpleName() + " has no version_id column");
        }
        return columns;
    }
}
