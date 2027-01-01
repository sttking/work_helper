package com.daquv.quvi.service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quvi.entity.TextStore;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.TextStoreRepository;
import com.daquv.quvi.util.LikePatterns;
import com.daquv.quvi.util.Utf8Text;

import lombok.RequiredArgsConstructor;

/**
 * TextStore CRUD façade. Design intent: this is a chunked text store
 * (VARCHAR(4000) × seq) used as a CLOB-substitute for cross-DBMS portability.
 * Writes are INSERT-only (delete-all-then-insert-fresh) — UPDATE is never used.
 *
 * Hibernate's default save() routes detached entities to merge() which would
 * issue UPDATE. We protect against that two ways:
 *
 *   1. {@link TextStore} implements Persistable.isNew()=true, so Spring Data
 *      always calls persist() (INSERT) instead of merge().
 *   2. The read methods below detach loaded chunks before returning, so a
 *      subsequent write() in the same transaction doesn't see stale managed
 *      entities (which would otherwise cause persist() to throw
 *      EntityExistsException for the same composite key).
 *
 * Callers receive only String/Map values — never the underlying TextStore
 * entities — so the internal detach is invisible to them.
 */
@Service
@RequiredArgsConstructor
public class TextStoreService {

    private final TextStoreRepository repository;
    private static final int MAX_BYTES = 4000;

    // IN-list 한 호출당 element 상한. 넘지 말아야 할 벽은 DBMS 한계다 — Oracle IN-list 1,000개,
    // SQL Server 2,100 parameter, pgjdbc 65,535 bind (id 청크 × field 청크 두 IN-list 를 함께 써도 그 아래).
    // 벽보다 한참 작은 200 인 이유는 plan 캐싱: pgjdbc 가 같은 SQL shape 을 5회 이상 실행하면 server-side
    // prepared statement 의 generic plan 을 캐싱하는데, IN-clause 가 클수록 그 plan 이 다른 파라미터
    // 분포에서 full scan 으로 떨어질 위험이 커진다. data-source-properties.prepareThreshold=0 과 함께 작게 유지한다.
    // public: text_store 밖의 표를 같은 id 목록으로 훑는 호출자(Workflow 정리, 브라우저 채널 text store)가 같은 상한으로 나눈다.
    public static final int IN_CHUNK = 200;

    @PersistenceContext
    private EntityManager entityManager;

    /**
     * Replace all chunks for (entityType, entityId, fieldName) with new ones
     * generated from {@code text}. Delete-then-insert pattern (see class doc).
     */
    @Transactional
    public void write(TextStoreEntityType entityType, String entityId, String fieldName, String text) {
        String typeCode = entityType.code();
        repository.deleteByEntityTypeAndEntityIdAndFieldName(typeCode, entityId, fieldName);
        List<TextStore> chunks = chunk(typeCode, entityId, fieldName, text);
        if (!chunks.isEmpty()) {
            repository.saveAll(chunks);
            flushAndDetach(chunks);
        }
    }

    /**
     * 여러 entity의 동일 fieldName을 한 트랜잭션으로 일괄 갱신.
     * 단일 DELETE-IN + 단일 batch INSERT로 collapse하여 N×(DELETE+INSERT) round-trip 제거.
     * entityIds 가 {@link #IN_CHUNK} 를 넘으면 DELETE 만 자동 분할 — INSERT 는 Hibernate
     * jdbc.batch_size 에 의해 어차피 묶이므로 단일 saveAll 유지.
     */
    @Transactional
    public void writeBatch(TextStoreEntityType entityType, String fieldName, Map<String, String> textByEntityId) {
        if (textByEntityId == null || textByEntityId.isEmpty()) return;
        String typeCode = entityType.code();
        List<String> entityIds = new ArrayList<>(textByEntityId.keySet());
        deleteByEntityIdsAndFieldChunked(typeCode, entityIds, fieldName);
        List<TextStore> allChunks = new ArrayList<>();
        for (Map.Entry<String, String> e : textByEntityId.entrySet()) {
            allChunks.addAll(chunk(typeCode, e.getKey(), fieldName, e.getValue()));
        }
        if (!allChunks.isEmpty()) {
            repository.saveAll(allChunks);
            flushAndDetach(allChunks);
        }
    }

    /**
     * 같은 entity의 여러 fieldName 을 한 트랜잭션으로 일괄 갱신.
     * NL2SQL 결과처럼 한 workflow 의 sql / columnMetadata / finalAnswer / row:N 다수 row 를
     * 한 번에 저장할 때 사용. Hibernate JDBC batch_size 와 결합되어 N 개 INSERT 가 묶임.
     * fieldNames 가 {@link #IN_CHUNK} 를 넘으면 DELETE 만 자동 분할.
     *
     * <p><b>주의</b>: 호출 직전 같은 (entityType, entityId) 에 대해 광역
     * {@link #deleteByEntity} 가 이미 수행돼 있다면 — 즉 지울 row 가 없음이
     * 보장되면 — {@link #insertBatchFields} 를 쓰는 게 효율적이다 (DELETE-IN
     * round-trip 자체를 제거).
     */
    @Transactional
    public void writeBatchFields(TextStoreEntityType entityType, String entityId,
                                 Map<String, String> textByFieldName) {
        if (textByFieldName == null || textByFieldName.isEmpty()) return;
        String typeCode = entityType.code();
        List<String> fieldNames = new ArrayList<>(textByFieldName.keySet());
        deleteByFieldNamesChunked(typeCode, entityId, fieldNames);
        List<TextStore> allChunks = new ArrayList<>();
        for (Map.Entry<String, String> e : textByFieldName.entrySet()) {
            allChunks.addAll(chunk(typeCode, entityId, e.getKey(), e.getValue()));
        }
        if (!allChunks.isEmpty()) {
            repository.saveAll(allChunks);
            flushAndDetach(allChunks);
        }
    }

    /**
     * {@link #writeBatchFields} 의 INSERT-only 변종. 호출자가 사전에
     * {@link #deleteByEntity} 등으로 (entityType, entityId) 영역을 비웠음을
     * 보장할 때 사용. DELETE-IN round-trip 을 제거하므로 fieldNames.size() 가
     * DB IN-list / bind parameter 한계 (PG 65k, Oracle 1k) 를 넘어도 영향 없음.
     *
     * <p>report refresh 처럼 한 보고서의 모든 dataset row 가 동시에 저장될 때 —
     * fieldNames 가 row 수에 비례해 수만 개로 늘어나는 hot path 의 fallback. row 수와
     * 무관하게 단일 saveAll (Hibernate jdbc.batch_size 에 의해 내부 batched INSERT) 로
     * 떨어진다.
     */
    @Transactional
    public void insertBatchFields(TextStoreEntityType entityType, String entityId,
                                  Map<String, String> textByFieldName) {
        if (textByFieldName == null || textByFieldName.isEmpty()) return;
        String typeCode = entityType.code();
        List<TextStore> allChunks = new ArrayList<>();
        for (Map.Entry<String, String> e : textByFieldName.entrySet()) {
            allChunks.addAll(chunk(typeCode, entityId, e.getKey(), e.getValue()));
        }
        if (!allChunks.isEmpty()) {
            repository.saveAll(allChunks);
            flushAndDetach(allChunks);
        }
    }

    /**
     * 여러 entity × 여러 field 를 DELETE 없이 넣는다. 계약: 그 entityId 들에 기존 행이 없어야 한다 — 방금 발급된
     * id 로 사본을 세울 때 쓴다. 남은 행이 있으면 복합키 충돌로 실패한다(덮어쓰지 않는다).
     */
    @Transactional
    public void insertBatchMultiField(TextStoreEntityType entityType,
                                      Map<String, Map<String, String>> textByEntityIdAndField) {
        if (textByEntityIdAndField == null || textByEntityIdAndField.isEmpty()) return;
        String typeCode = entityType.code();
        List<TextStore> allChunks = new ArrayList<>();
        textByEntityIdAndField.forEach((entityId, byField) -> byField.forEach(
                (fieldName, text) -> allChunks.addAll(chunk(typeCode, entityId, fieldName, text))));
        if (!allChunks.isEmpty()) {
            repository.saveAll(allChunks);
            flushAndDetach(allChunks);
        }
    }

    private List<TextStore> chunk(String entityType, String entityId, String fieldName, String text) {
        List<TextStore> chunks = new ArrayList<>();
        int seq = 0;
        // 조각 나누기는 Utf8Text 한 곳에 둔다 — 브라우저 채널 text store 도 같은 규칙으로 나눈다.
        for (String piece : Utf8Text.splitWithinBytes(text, MAX_BYTES)) {
            chunks.add(TextStore.builder()
                    .entityType(entityType).entityId(entityId).fieldName(fieldName)
                    .seq(seq++).content(piece)
                    .build());
        }
        return chunks;
    }

    @Transactional(readOnly = true)
    public String read(TextStoreEntityType entityType, String entityId, String fieldName) {
        List<TextStore> chunks = repository
                .findByEntityTypeAndEntityIdAndFieldNameOrderBySeqAsc(entityType.code(), entityId, fieldName);
        if (chunks.isEmpty()) return null;
        String result = chunks.stream().map(TextStore::getContent).collect(Collectors.joining());
        detachAll(chunks);
        return result;
    }

    /**
     * {@link #read} 를 <b>최신 커밋 기준으로</b> 하고 그 조각들에 락을 건다 — 읽은 값을 바꿔 다시 적는 호출자가 낡은
     * 스냅숏(REPEATABLE READ) 위에 쓰지 않게. 락은 호출 트랜잭션이 끝날 때까지 간다. 값이 없으면 잠글 행도 없으니 그때의
     * 직렬화는 호출자가 부모 행 락으로 진다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public String readLocked(TextStoreEntityType entityType, String entityId, String fieldName) {
        List<TextStore> chunks = repository.lockChunks(entityType.code(), entityId, fieldName);
        if (chunks.isEmpty()) return null;
        String result = chunks.stream().map(TextStore::getContent).collect(Collectors.joining());
        detachAll(chunks);
        return result;
    }

    /**
     * {@link #readLocked} 의 배타 락 — 읽은 값을 보고 같은 칸에 {@link #write} 할 수도 있는 호출자용. 락은 호출 트랜잭션이
     * 끝날 때까지 간다. 값이 없으면 잠글 행도 없다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public String readForUpdate(TextStoreEntityType entityType, String entityId, String fieldName) {
        List<TextStore> chunks = repository.lockChunksForUpdate(entityType.code(), entityId, fieldName);
        if (chunks.isEmpty()) return null;
        String result = chunks.stream().map(TextStore::getContent).collect(Collectors.joining());
        detachAll(chunks);
        return result;
    }

    /**
     * 있는지를 <b>최신 커밋 기준으로</b> 묻고 그 조각들에 공유 락을 건다 — 있다고 보고 쓰기를 건너뛰는 호출자가
     * 그 사이 다른 트랜잭션이 지우지 못하게 한다. 락은 호출 트랜잭션이 끝날 때까지 간다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean existsLocked(TextStoreEntityType entityType, String entityId, String fieldName) {
        List<TextStore> chunks = repository.lockChunks(entityType.code(), entityId, fieldName);
        detachAll(chunks);
        return !chunks.isEmpty();
    }

    /** 본문 없이 유무만 — 큰 필드를 화면이 펼치기 전에 묻는 자리. */
    @Transactional(readOnly = true)
    public boolean exists(TextStoreEntityType entityType, String entityId, String fieldName) {
        return repository.existsByEntityTypeAndEntityIdAndFieldName(
                entityType.code(), entityId, fieldName);
    }

    @Transactional
    public void deleteByEntity(TextStoreEntityType entityType, String entityId) {
        repository.deleteByEntityTypeAndEntityId(entityType.code(), entityId);
    }

    /**
     * 한 entity 의 field 를 최대 {@code limit} 개 지우고 지운 개수를 돌려준다 — 0 이면 비었다.
     * 수백만 행인 entity 를 {@link #deleteByEntity} 한 문장으로 지우면 그동안 같은 테이블의 다른 쓰기가 줄을
     * 서므로, 호출자가 이 메서드를 조각마다 커밋하며 반복한다.
     */
    @Transactional
    public int deleteFieldsSlice(TextStoreEntityType entityType, String entityId, int limit) {
        List<String> fieldNames = repository.findFieldNames(entityType.code(), entityId, PageRequest.of(0, limit));
        deleteByFieldNamesChunked(entityType.code(), entityId, fieldNames);
        return fieldNames.size();
    }

    /**
     * entity_id 가 {@code prefix} 로 시작하는 모든 row 를 단일 statement 로 삭제. entity_id 가
     * 합성 키인 namespace 전용이며, prefix 에는 구분자까지 실어야 한다("12" 는 120 도 지운다).
     */
    @Transactional
    public void deleteByEntityIdPrefix(TextStoreEntityType entityType, String prefix) {
        if (prefix == null || prefix.isBlank()) return;
        repository.deleteByEntityTypeAndEntityIdPrefix(entityType.code(), LikePatterns.keyPrefix(prefix));
    }

    /** 계약: {@code toEntityId} 에 행이 없어야 한다 — 있으면 복합키 충돌로 실패한다. */
    @Transactional
    public int moveEntity(TextStoreEntityType entityType, String fromEntityId, String toEntityId) {
        return repository.moveEntity(entityType.code(), fromEntityId, toEntityId);
    }

    /** 계약: 대상 칸에 행이 없어야 한다 — 있으면 복합키 충돌로 실패한다. */
    @Transactional
    public int moveField(TextStoreEntityType entityType, String entityId, String fieldName,
                         TextStoreEntityType toEntityType, String toEntityId, String toFieldName) {
        return repository.moveField(entityType.code(), entityId, fieldName,
                toEntityType.code(), toEntityId, toFieldName);
    }

    /** 한 entity 의 {@code prefix} 로 시작하는 field 이름 — 본문을 읽지 않는다. prefix 에 LIKE wildcard 를 넣지 않는다. */
    @Transactional(readOnly = true)
    public List<String> fieldNamesWithPrefix(TextStoreEntityType entityType, String entityId, String prefix) {
        return repository.findFieldNamesWithPrefix(entityType.code(), entityId, prefix, Pageable.unpaged());
    }

    /** 계약: {@code toEntityId} 에 행이 없어야 한다 — 있으면 복합키 충돌로 실패한다. */
    @Transactional
    public int copyEntity(TextStoreEntityType entityType, String fromEntityId, String toEntityId) {
        return repository.copyEntity(entityType.code(), fromEntityId, toEntityId);
    }

    /**
     * 이 종류에서 entity_id 가 {@code prefix} 로 시작하는 것 전부. 대소문자는 DB collation 을 따른다 — 가리지 않는 DB
     * 에서는 {@code kim:} 이 {@code KIM:x} 도 돌려주므로, 사람 id 처럼 대소문자로 갈리는 키는 받은 뒤 다시 가른다.
     */
    @Transactional(readOnly = true)
    public List<String> listEntityIdsByPrefix(TextStoreEntityType entityType, String prefix) {
        return repository.findDistinctEntityIdsByPrefix(entityType.code(), LikePatterns.keyPrefix(prefix));
    }

    /**
     * field 를 가진 entity_id 를 {@code after} 다음부터 정렬 순서로 최대 {@code limit} 개 — 본문을 읽지 않는다.
     * 계약: {@code after} 는 null·빈 문자열이 아니다(Oracle 은 빈 문자열을 NULL 로 읽어 비교가 비어 버린다).
     */
    @Transactional(readOnly = true)
    public List<String> listEntityIdsWithField(TextStoreEntityType entityType, String fieldName,
                                               String after, int limit) {
        return repository.findEntityIdsAfter(entityType.code(), fieldName, after, PageRequest.of(0, limit));
    }

    /** 지운 행이 있었으면 true — 같은 field 를 여럿이 함께 지울 때 한 쪽만 true 를 받는다. */
    @Transactional
    public boolean deleteByField(TextStoreEntityType entityType, String entityId, String fieldName) {
        return repository.deleteByEntityTypeAndEntityIdAndFieldName(entityType.code(), entityId, fieldName) > 0;
    }

    /**
     * 한 entity 에서 field_name 이 prefix 로 시작하는 모든 row 를 단일 statement 로 삭제.
     * (예: NL2SQL streaming spill 의 exec:&lt;i&gt;:row:* namespace 통째 비우기.)
     */
    @Transactional
    public void deleteByFieldPrefix(TextStoreEntityType entityType, String entityId, String prefix) {
        repository.deleteByEntityTypeAndEntityIdAndFieldNamePrefix(entityType.code(), entityId,
                LikePatterns.keyPrefix(prefix));
    }

    /**
     * 한 entity 에서 field_name prefix 매치 row 를 field 별로 결합해 읽는다 — 이름이 인덱스를 품는
     * namespace 를 통째로 훑는 자리용(어떤 인덱스가 있는지 미리 모른다).
     */
    @Transactional(readOnly = true)
    public Map<String, String> readByFieldPrefix(TextStoreEntityType entityType, String entityId,
                                                 String prefix) {
        return joinChunks(repository.findContentTuplesByFieldNamePrefix(entityType.code(), entityId,
                LikePatterns.keyPrefix(prefix)));
    }

    /**
     * {@link #readByFieldPrefix} 와 같되 field 를 이름 길이 → 이름 순으로 돌려준다 — {@code row:N} 처럼 끝이 숫자 인덱스인
     * field 가 숫자 순서({@code row:2} 가 {@code row:10} 앞)로 온다. 반환 map 의 순회 순서가 이 순서다.
     */
    @Transactional(readOnly = true)
    public Map<String, String> readByFieldPrefixInIndexOrder(TextStoreEntityType entityType, String entityId,
                                                             String prefix) {
        return joinChunks(repository.findContentTuplesByFieldNamePrefixInIndexOrder(entityType.code(), entityId,
                LikePatterns.keyPrefix(prefix)));
    }

    /** entityIds 가 {@link #IN_CHUNK} 를 넘으면 분할 호출. 반환 map 의 순서는 호출 순서를 따르지 않는다. */
    @Transactional(readOnly = true)
    public Map<String, String> readBatch(TextStoreEntityType entityType, List<String> entityIds, String fieldName) {
        if (entityIds == null || entityIds.isEmpty()) return Collections.emptyMap();
        List<TextStore> rows = new ArrayList<>();
        forEachChunk(entityIds, ids -> {
            List<TextStore> chunks = repository.findByEntityTypeAndEntityIdInAndFieldNameOrderByEntityIdAscSeqAsc(
                    entityType.code(), ids, fieldName);
            detachAll(chunks);
            rows.addAll(chunks);
        });
        return joinChunks(rows, TextStore::getEntityId, TextStore::getContent);
    }

    /** entityType 의 한 field 를 가진 모든 entity — 전수 조회라 entity 수가 작게 유지되는 타입에만 쓴다. */
    @Transactional(readOnly = true)
    public Map<String, String> readAllByField(TextStoreEntityType entityType, String fieldName) {
        return joinChunks(repository.findContentTuplesByFieldName(entityType.code(), fieldName));
    }

    /** 본문 없이 존재 여부만 — 발화 상세 outline 이 아코디언을 접은 채 그릴 때 쓴다. */
    @Transactional(readOnly = true)
    public Set<String> existsBatch(TextStoreEntityType entityType, List<String> entityIds, String fieldName) {
        if (entityIds == null || entityIds.isEmpty()) return Collections.emptySet();
        Set<String> found = new HashSet<>();
        forEachChunk(entityIds, ids ->
                found.addAll(repository.findEntityIdsWithFieldPresent(entityType.code(), ids, fieldName)));
        return found;
    }

    @Transactional(readOnly = true)
    public Map<String, Map<String, String>> readBatchMultiField(
            TextStoreEntityType entityType, List<String> entityIds, List<String> fieldNames) {
        if (entityIds == null || entityIds.isEmpty()) return Collections.emptyMap();
        if (fieldNames == null || fieldNames.isEmpty()) return Collections.emptyMap();
        // entity 는 한 id 청크에만 들어가므로 (entity, field) 한 쌍의 행은 한 호출에서만 온다.
        // 결과는 Object[] projection 으로 받아 Hibernate per-entity hydrate 를 건너뛴다 —
        // 대량 (10k+) field 조회 시 entity 생성 + session attach 비용이 커서.
        Map<String, List<Object[]>> rowsByEntity = new LinkedHashMap<>();
        forEachChunk(entityIds, ids -> forEachChunk(fieldNames, fields -> {
            for (Object[] row : repository.findContentTuplesByEntityIdInAndFieldNameIn(
                    entityType.code(), ids, fields)) {
                rowsByEntity.computeIfAbsent((String) row[0], k -> new ArrayList<>()).add(row);
            }
        }));
        Map<String, Map<String, String>> result = new LinkedHashMap<>(rowsByEntity.size());
        rowsByEntity.forEach((entityId, rows) ->
                result.put(entityId, joinChunks(rows, row -> (String) row[1], row -> (String) row[2])));
        return result;
    }

    /**
     * entityIds 의 각 entity 에서 prefix·suffix 가 맞는 field 의 본문을 읽는다. 결과는 entityId → (fieldName → 본문)이고,
     * 맞는 field 가 없는 entity 는 빠진다. prefix·suffix 에 LIKE wildcard 문자를 넣지 않는다.
     */
    @Transactional(readOnly = true)
    public Map<String, Map<String, String>> readBatchByFieldPrefixAndSuffix(
            TextStoreEntityType entityType, List<String> entityIds, String prefix, String suffix) {
        if (entityIds == null || entityIds.isEmpty()) return Collections.emptyMap();
        Map<String, List<Object[]>> rowsByEntity = new LinkedHashMap<>();
        forEachChunk(entityIds, ids -> {
            for (Object[] row : repository.findContentTuplesByEntityIdInAndFieldNamePrefixAndSuffix(
                    entityType.code(), ids, prefix, suffix)) {
                rowsByEntity.computeIfAbsent((String) row[0], k -> new ArrayList<>()).add(row);
            }
        });
        Map<String, Map<String, String>> result = new LinkedHashMap<>(rowsByEntity.size());
        rowsByEntity.forEach((entityId, rows) ->
                result.put(entityId, joinChunks(rows, row -> (String) row[1], row -> (String) row[2])));
        return result;
    }

    @Transactional
    public void deleteByEntityIds(TextStoreEntityType entityType, List<String> entityIds) {
        if (entityIds == null || entityIds.isEmpty()) return;
        deleteByEntityIdsChunked(entityType.code(), entityIds);
    }

    private void deleteByEntityIdsChunked(String entityType, List<String> entityIds) {
        forEachChunk(entityIds, ids -> repository.deleteByEntityTypeAndEntityIdIn(entityType, ids));
    }

    private void deleteByEntityIdsAndFieldChunked(String entityType, List<String> entityIds,
                                                   String fieldName) {
        forEachChunk(entityIds, ids ->
                repository.deleteByEntityTypeAndEntityIdInAndFieldName(entityType, ids, fieldName));
    }

    private void deleteByFieldNamesChunked(String entityType, String entityId,
                                            List<String> fieldNames) {
        forEachChunk(fieldNames, fields ->
                repository.deleteByEntityTypeAndEntityIdAndFieldNameIn(entityType, entityId, fields));
    }

    private static <T> void forEachChunk(List<T> items, Consumer<List<T>> action) {
        for (int i = 0; i < items.size(); i += IN_CHUNK) {
            // subList 는 view — action 이 끝난 뒤에야 다음 청크로 넘어가므로, action 이 붙잡아 두지만 않으면 안전.
            action.accept(items.subList(i, Math.min(i + IN_CHUNK, items.size())));
        }
    }

    // 행은 key 안에서 seq 순으로 와야 한다 — 도착 순서대로 이어 붙인다.
    private static <T> Map<String, String> joinChunks(List<T> rows, Function<T, String> key,
                                                      Function<T, String> content) {
        Map<String, StringBuilder> acc = new LinkedHashMap<>();
        for (T row : rows) {
            acc.computeIfAbsent(key.apply(row), k -> new StringBuilder()).append(content.apply(row));
        }
        Map<String, String> out = new LinkedHashMap<>(acc.size());
        acc.forEach((k, sb) -> out.put(k, sb.toString()));
        return out;
    }

    private static Map<String, String> joinChunks(List<Object[]> tuples) {
        return joinChunks(tuples, row -> (String) row[0], row -> (String) row[1]);
    }

    /**
     * write 계열이 방금 persist 한 chunk 를 session 에서 떼어낸다 — 클래스 doc 규칙 2(read 쪽 detach)를
     * write 쪽에도 적용하는 것. 벌크 DELETE 는 persistence context 를 비우지 않으므로, detach 하지
     * 않으면 <b>같은 트랜잭션에서 같은 (entityType, entityId, fieldName) 를 다시 write</b> 할 때
     * session 에 남은 이 인스턴스와 새 chunk 의 복합키가 충돌해 persist() 가 터진다
     * (DuplicateKeyException: "a different object with the same identifier value").
     * write 의 계약은 무조건 replace 이므로 재진입 가능해야 한다.
     *
     * <p>detach 전에 flush 가 필요하다 — pending INSERT 상태에서 detach 하면 그 INSERT 가 취소된다.
     * 커밋 시점에 어차피 일어날 flush 를 앞당기는 것뿐이고, batch 는 flush 안에서 그대로 묶인다.
     */
    private void flushAndDetach(List<TextStore> chunks) {
        if (chunks.isEmpty()) return;
        entityManager.flush();
        detachAll(chunks);
    }

    private void detachAll(List<TextStore> chunks) {
        for (TextStore c : chunks) {
            entityManager.detach(c);
        }
    }
}
