package com.daquv.quvi.service;

import com.daquv.quvi.entity.TextStore;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.TextStoreRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — `TextStoreService` 의 핵심 invariant 다발 (gold standard test, CLAUDE.md
 *          "Long text/binary fields" 정책의 코드 레벨 잠금):
 *
 *          (A) **UTF-8 byte-boundary chunking** (4000-byte split):
 *             - 한글 / emoji 같은 multi-byte 문자가 codepoint *중간* 에서 분리되면 prod 에
 *               잘못된 인코딩 영속화. 본 테스트가 codepoint boundary 보존 + concat 시 원본
 *               복원 잠금 (write_korean / write_emojiAtBoundary).
 *             - ASCII 작은 텍스트 → 단일 chunk (불필요한 split 차단).
 *
 *          (B) **delete-then-insert pattern**:
 *             - write/writeBatch 는 기존 row 전부 delete 후 새 chunk insert. 두 단계가 atomic.
 *             - null/empty text → delete 만 하고 saveAll 안 함 (의도: clear semantic).
 *             - empty Map/List → no-op (불필요한 repo round-trip 차단).
 *
 *          (C) **detach pattern (Persistable.isNew()=true 와 페어)**:
 *             - read* 가 로드한 entity 를 즉시 `entityManager.detach()`. 안 그러면 같은
 *               트랜잭션 안의 후속 write 가 StaleObjectStateException 으로 깨짐.
 *             - read 의 결과는 caller 가 modify 하지 않는다는 가정 — service 가 detach 로 일방
 *               차단.
 *
 *          (D) **batch / IN-clause chunk size 보호** (Oracle 1000 limit 회귀 차단):
 *             - writeBatch / writeBatchFields / deleteByEntityIds / readBatch 는 입력 셋이 chunk
 *               size 초과 시 *여러 번* select/delete/saveAll 으로 쪼개서 호출. 한 번에 IN(...)
 *               1000+ 보내면 Oracle 에서 ORA-01795 발생. 임계값 변경 시 테스트가 빨강.
 *             - exactly chunk size → 단일 호출 (off-by-one 방어).
 *
 *          (E) **insertBatchFields**: pre-cleaned hot path — *delete 호출 0회* (caller 가 사전
 *              cleanup 보장한 흐름의 효율 경로). 일반 writeBatch 와 의도된 비대칭.
 *
 *          (F) **readBatch grouping**: entity_id 별 → field 별 nested grouping + 모든 row detach.
 *
 *          순수 delegation (`deleteByEntity` / `deleteByField` / `deleteByEntityIds` valid-path)
 *          은 anti-pattern 으로 삭제 (CLAUDE.md `Testing > Test purpose`).
 *
 * Rule: DL-C1, DL-I6
 */
@ExtendWith(MockitoExtension.class)
public class TextStoreServiceTest {

    private static final TextStoreEntityType ENTITY_TYPE = TextStoreEntityType.EVAL_CASE;
    private static final String ENTITY_TYPE_CODE = ENTITY_TYPE.code();
    private static final String FIELD = "goldSql";

    @Mock
    private TextStoreRepository repository;

    @Mock
    private EntityManager entityManager;

    @InjectMocks
    private TextStoreService service;

    @BeforeEach
    void setUp() {
        // @PersistenceContext field 는 @InjectMocks 가 자동 인식하지 못하므로 reflection 으로 주입.
        ReflectionTestUtils.setField(service, "entityManager", entityManager);
    }

    // ── chunking: UTF-8 byte boundary ─────────────────

    @Test
    void write_nullText_deletesButDoesNotSave() {
        service.write(ENTITY_TYPE, "1", FIELD, null);

        verify(repository).deleteByEntityTypeAndEntityIdAndFieldName(ENTITY_TYPE_CODE, "1", FIELD);
        verify(repository, never()).saveAll(anyList());
    }

    @Test
    void write_emptyText_deletesButDoesNotSave() {
        service.write(ENTITY_TYPE, "1", FIELD, "");

        verify(repository).deleteByEntityTypeAndEntityIdAndFieldName(ENTITY_TYPE_CODE, "1", FIELD);
        verify(repository, never()).saveAll(anyList());
    }

    @Test
    void write_shortAscii_singleChunkPreservesContent() {
        String text = "SELECT * FROM users";

        service.write(ENTITY_TYPE, "1", FIELD, text);

        List<TextStore> saved = captureSaved();
        assertThat(saved).hasSize(1);
        assertThat(saved.get(0).getSeq()).isEqualTo(0);
        assertThat(saved.get(0).getContent()).isEqualTo(text);
        assertThat(saved.get(0).getEntityType()).isEqualTo(ENTITY_TYPE_CODE);
        assertThat(saved.get(0).getEntityId()).isEqualTo("1");
        assertThat(saved.get(0).getFieldName()).isEqualTo(FIELD);
    }

    @Test
    void write_textExactly4000Bytes_singleChunk() {
        // ASCII: 1 byte per char → 4000 chars = 4000 bytes (boundary equal, not over).
        String text = "X".repeat(4000);

        service.write(ENTITY_TYPE, "1", FIELD, text);

        List<TextStore> saved = captureSaved();
        assertThat(saved).hasSize(1);
        assertThat(saved.get(0).getContent()).isEqualTo(text);
    }

    @Test
    void write_textExactly4001Bytes_splitsIntoTwoChunks() {
        // ASCII: 4001 chars → chunk1 = 4000 bytes, chunk2 = 1 byte.
        String text = "X".repeat(4001);

        service.write(ENTITY_TYPE, "1", FIELD, text);

        List<TextStore> saved = captureSaved();
        assertThat(saved).hasSize(2);
        assertThat(saved.get(0).getContent()).hasSize(4000);
        assertThat(saved.get(1).getContent()).isEqualTo("X");
        assertThat(saved.get(0).getSeq()).isEqualTo(0);
        assertThat(saved.get(1).getSeq()).isEqualTo(1);
        assertThat(joined(saved)).isEqualTo(text);
    }

    @Test
    void write_koreanText_splitsAtCodepointBoundary_concatBackToOriginal() {
        // 한글: 3 bytes per char in UTF-8. 1334 chars × 3 = 4002 bytes → 2 chunks.
        // 첫 번째 chunk 는 1333 chars (3999 bytes), 두 번째는 1 char.
        // codepoint 가 byte boundary 에서 잘리지 않는지 확인.
        String text = "가".repeat(1334);

        service.write(ENTITY_TYPE, "1", FIELD, text);

        List<TextStore> saved = captureSaved();
        assertThat(saved).hasSize(2);
        // 각 chunk 가 valid 한 UTF-8 문자열 (codepoint mid-split 없음)
        assertThat(saved.get(0).getContent()).hasSize(1333);
        assertThat(saved.get(0).getContent().getBytes(StandardCharsets.UTF_8))
                .hasSizeLessThanOrEqualTo(4000);
        assertThat(saved.get(1).getContent()).hasSize(1);
        // concat 으로 원본 복원
        assertThat(joined(saved)).isEqualTo(text);
    }

    @Test
    void write_emojiAtBoundary_doesNotSplitSurrogatePair() {
        // emoji 😀 = U+1F600 = 4 UTF-8 bytes, Java 에서는 surrogate pair (2 chars).
        // ASCII 3997 bytes (3997 chars) 채우고 emoji 하나 추가 → 4001 bytes.
        // chunk1 은 3997 bytes 까지만 들어가고, emoji 는 chunk2 로 통째 이동해야 한다.
        // emoji 가 mid-surrogate 에서 잘리면 invalid encoding 발생 — 회귀 검증.
        String prefix = "X".repeat(3997);
        String emoji = "😀"; // 😀
        String text = prefix + emoji;

        service.write(ENTITY_TYPE, "1", FIELD, text);

        List<TextStore> saved = captureSaved();
        assertThat(saved).hasSize(2);
        assertThat(saved.get(0).getContent()).hasSize(3997);
        // chunk2 는 emoji 만, surrogate pair 가 통째로 보존됨 (Java length = 2)
        assertThat(saved.get(1).getContent()).hasSize(2);
        assertThat(saved.get(1).getContent()).isEqualTo(emoji);
        assertThat(joined(saved)).isEqualTo(text);
        // 각 chunk 가 valid UTF-8 (디코딩 round-trip 성공)
        for (TextStore c : saved) {
            byte[] bytes = c.getContent().getBytes(StandardCharsets.UTF_8);
            assertThat(new String(bytes, StandardCharsets.UTF_8)).isEqualTo(c.getContent());
        }
    }

    @Test
    void write_emojiFitsExactlyAt4000Bytes_singleChunk() {
        // 3996 bytes ASCII + 4-byte emoji = 4000 bytes 정확히 → 1 chunk.
        String text = "X".repeat(3996) + "😀";

        service.write(ENTITY_TYPE, "1", FIELD, text);

        List<TextStore> saved = captureSaved();
        assertThat(saved).hasSize(1);
        assertThat(joined(saved)).isEqualTo(text);
    }

    // ── writeBatch ────────────────────────────────────

    @Test
    void writeBatch_nullMap_noop() {
        service.writeBatch(ENTITY_TYPE, FIELD, null);

        verifyNoInteractions(repository);
    }

    @Test
    void writeBatch_emptyMap_noop() {
        service.writeBatch(ENTITY_TYPE, FIELD, Map.of());

        verifyNoInteractions(repository);
    }

    @Test
    void writeBatch_multipleEntities_singleDeleteIn_singleSaveAll() {
        // 각 entityId 마다 delete+save 가 아니라 batch DELETE-IN + batch saveAll 1회씩만 호출.
        Map<String, String> texts = Map.of(
                "1", "alpha",
                "2", "beta",
                "3", "gamma");

        service.writeBatch(ENTITY_TYPE, FIELD, texts);

        verify(repository, times(1))
                .deleteByEntityTypeAndEntityIdInAndFieldName(eq(ENTITY_TYPE_CODE), anyList(), eq(FIELD));
        verify(repository, times(1)).saveAll(anyList());
        verify(repository, never())
                .deleteByEntityTypeAndEntityIdAndFieldName(any(), any(), any());

        List<TextStore> saved = captureSaved();
        assertThat(saved).hasSize(3);
        Map<String, String> joinedByEntity = saved.stream()
                .collect(Collectors.groupingBy(
                        TextStore::getEntityId,
                        Collectors.mapping(TextStore::getContent, Collectors.joining())));
        assertThat(joinedByEntity)
                .containsEntry("1", "alpha")
                .containsEntry("2", "beta")
                .containsEntry("3", "gamma");
    }

    // ── read ──────────────────────────────────────────

    @Test
    void read_emptyRepo_returnsNull() {
        when(repository.findByEntityTypeAndEntityIdAndFieldNameOrderBySeqAsc(
                ENTITY_TYPE_CODE, "1", FIELD)).thenReturn(List.of());

        assertThat(service.read(ENTITY_TYPE, "1", FIELD)).isNull();
        verify(entityManager, never()).detach(any());
    }

    @Test
    void read_multipleChunks_joinsInRepositoryOrder() {
        TextStore c0 = chunk("1", FIELD, 0, "Hello, ");
        TextStore c1 = chunk("1", FIELD, 1, "world!");
        when(repository.findByEntityTypeAndEntityIdAndFieldNameOrderBySeqAsc(
                ENTITY_TYPE_CODE, "1", FIELD)).thenReturn(List.of(c0, c1));

        assertThat(service.read(ENTITY_TYPE, "1", FIELD)).isEqualTo("Hello, world!");
        verify(entityManager).detach(c0);
        verify(entityManager).detach(c1);
    }

    // ── readBatch ─────────────────────────────────────

    @Test
    void readBatch_nullIds_returnsEmptyMapWithoutQuery() {
        assertThat(service.readBatch(ENTITY_TYPE, null, FIELD)).isEmpty();
        verifyNoInteractions(repository);
    }

    @Test
    void readBatch_emptyIds_returnsEmptyMapWithoutQuery() {
        assertThat(service.readBatch(ENTITY_TYPE, List.of(), FIELD)).isEmpty();
        verifyNoInteractions(repository);
    }

    @Test
    void readBatch_groupsByEntityId_andDetachesAll() {
        TextStore a0 = chunk("1", FIELD, 0, "alpha-");
        TextStore a1 = chunk("1", FIELD, 1, "tail");
        TextStore b0 = chunk("2", FIELD, 0, "beta");
        when(repository.findByEntityTypeAndEntityIdInAndFieldNameOrderByEntityIdAscSeqAsc(
                eq(ENTITY_TYPE_CODE), eq(List.of("1", "2")), eq(FIELD)))
                .thenReturn(List.of(a0, a1, b0));

        Map<String, String> result = service.readBatch(ENTITY_TYPE, List.of("1", "2"), FIELD);

        assertThat(result)
                .containsEntry("1", "alpha-tail")
                .containsEntry("2", "beta");
        verify(entityManager).detach(a0);
        verify(entityManager).detach(a1);
        verify(entityManager).detach(b0);
    }

    @Test
    void readBatch_entityIdsAboveChunkSize_chunksSelectIntoMultipleCalls() {
        // 호출자가 상한 없는 목록을 넘기는 자리가 있다(자동 갱신 tick 은 보고서 전체를 훑는다).
        int total = TextStoreService.IN_CHUNK * 2 + 1;
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < total; i++) ids.add(String.valueOf(i));
        when(repository.findByEntityTypeAndEntityIdInAndFieldNameOrderByEntityIdAscSeqAsc(
                eq(ENTITY_TYPE_CODE), anyList(), eq(FIELD)))
                .thenAnswer(inv -> {
                    List<TextStore> rows = new ArrayList<>();
                    for (String id : inv.<List<String>>getArgument(1)) {
                        rows.add(chunk(id, FIELD, 0, "v" + id));
                    }
                    return rows;
                });

        Map<String, String> result = service.readBatch(ENTITY_TYPE, ids, FIELD);

        ArgumentCaptor<List<String>> captor = ArgumentCaptor.forClass(List.class);
        verify(repository, times(3)).findByEntityTypeAndEntityIdInAndFieldNameOrderByEntityIdAscSeqAsc(
                eq(ENTITY_TYPE_CODE), captor.capture(), eq(FIELD));
        assertThat(captor.getAllValues()).extracting(List::size)
                .containsExactly(TextStoreService.IN_CHUNK, TextStoreService.IN_CHUNK, 1);

        // 쪼개도 결과는 한 벌이다 — 분할이 누락으로 새면 그 보고서만 조용히 자동 갱신을 잃는다.
        assertThat(result).hasSize(total).containsEntry("0", "v0");
    }

    // ── readBatchMultiField ───────────────────────────

    @Test
    void readBatchMultiField_emptyIds_returnsEmpty() {
        assertThat(service.readBatchMultiField(ENTITY_TYPE, List.of(), List.of(FIELD))).isEmpty();
        verifyNoInteractions(repository);
    }

    @Test
    void readBatchMultiField_groupsByEntityIdThenFieldName() {
        // projection 으로 변경 (Object[]{entityId, fieldName, content}) — Hibernate entity
        // hydrate + detach 회피 위해 readBatchMultiField 가 findContentTuples... 사용.
        Object[] e1f1 = {"1", "goldSql", "SELECT 1"};
        Object[] e1f2 = {"1", "question", "first?"};
        Object[] e2f1 = {"2", "goldSql", "SELECT 2"};
        when(repository
                .findContentTuplesByEntityIdInAndFieldNameIn(
                        eq(ENTITY_TYPE_CODE), eq(List.of("1", "2")), eq(List.of("goldSql", "question"))))
                .thenReturn(List.of(e1f1, e1f2, e2f1));

        Map<String, Map<String, String>> result = service.readBatchMultiField(
                ENTITY_TYPE, List.of("1", "2"), List.of("goldSql", "question"));

        assertThat(result.get("1"))
                .containsEntry("goldSql", "SELECT 1")
                .containsEntry("question", "first?");
        assertThat(result.get("2"))
                .containsEntry("goldSql", "SELECT 2");
    }

    @Test
    void readBatchMultiField_splitsBothInListsAtChunkSize() {
        // 한 Version 의 Eval Case id 전부를 한 문장에 넣으면 SQL Server 의 2,100 parameter 한계를 넘는다.
        int idCount = TextStoreService.IN_CHUNK * 2 + 1;
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < idCount; i++) ids.add(String.valueOf(i));
        List<String> fields = new ArrayList<>();
        for (int i = 0; i < TextStoreService.IN_CHUNK + 1; i++) fields.add("f" + i);

        when(repository.findContentTuplesByEntityIdInAndFieldNameIn(any(), anyList(), anyList()))
                .thenAnswer(inv -> {
                    List<String> idChunk = inv.getArgument(1);
                    List<String> fieldChunk = inv.getArgument(2);
                    List<Object[]> rows = new ArrayList<>();
                    for (String id : idChunk) {
                        rows.add(new Object[] {id, fieldChunk.get(0), "v" + id});
                    }
                    return rows;
                });

        Map<String, Map<String, String>> result = service.readBatchMultiField(ENTITY_TYPE, ids, fields);

        ArgumentCaptor<List<String>> idCaptor = ArgumentCaptor.forClass(List.class);
        ArgumentCaptor<List<String>> fieldCaptor = ArgumentCaptor.forClass(List.class);
        verify(repository, times(6)).findContentTuplesByEntityIdInAndFieldNameIn(
                eq(ENTITY_TYPE_CODE), idCaptor.capture(), fieldCaptor.capture());
        assertThat(idCaptor.getAllValues()).allMatch(c -> c.size() <= TextStoreService.IN_CHUNK);
        assertThat(fieldCaptor.getAllValues()).allMatch(c -> c.size() <= TextStoreService.IN_CHUNK);

        // 쪼개도 결과는 한 벌이다 — 분할이 누락으로 새면 그 Eval Case 만 조용히 본문을 잃는다.
        assertThat(result).hasSize(idCount);
        assertThat(result.get("0")).containsEntry("f0", "v0").containsEntry("f200", "v0");
    }

    // ── delete* ───────────────────────────────────────

    @Test
    void deleteByEntityIds_nullList_noQuery() {
        service.deleteByEntityIds(ENTITY_TYPE, null);

        verifyNoInteractions(repository);
    }

    @Test
    void deleteByEntityIds_emptyList_noQuery() {
        service.deleteByEntityIds(ENTITY_TYPE, List.of());

        verifyNoInteractions(repository);
    }

    // ── insertBatchFields: DELETE-IN bypass for pre-cleaned hot path ──

    @Test
    void insertBatchFields_nullMap_noop() {
        service.insertBatchFields(ENTITY_TYPE, "1", null);

        verifyNoInteractions(repository);
    }

    @Test
    void insertBatchFields_emptyMap_noop() {
        service.insertBatchFields(ENTITY_TYPE, "1", Map.of());

        verifyNoInteractions(repository);
    }

    @Test
    void insertBatchFields_neverCallsAnyDelete() {
        // hot path 의 핵심 invariant: caller 가 미리 광역 cleanup 한 상태라
        // 어떤 DELETE 도 발사하지 않아야 한다 — 그래서 fields.size() 가
        // DB IN-list / parameter 한계를 넘어도 안전한 fallback 이 된다.
        Map<String, String> fields = Map.of(
                "ds:0:meta", "{\"label\":\"a\"}",
                "ds:0:row:0", "{\"v\":1}",
                "ds:0:row:1", "{\"v\":2}");

        service.insertBatchFields(ENTITY_TYPE, "1", fields);

        verify(repository, times(1)).saveAll(anyList());
        verify(repository, never())
                .deleteByEntityTypeAndEntityId(any(), any());
        verify(repository, never())
                .deleteByEntityTypeAndEntityIdAndFieldName(any(), any(), any());
        verify(repository, never())
                .deleteByEntityTypeAndEntityIdAndFieldNameIn(any(), any(), anyList());
        verify(repository, never())
                .deleteByEntityTypeAndEntityIdIn(any(), anyList());
        verify(repository, never())
                .deleteByEntityTypeAndEntityIdInAndFieldName(any(), anyList(), any());

        // saveAll 에는 모든 field 의 chunk 가 들어가야 한다 — 짧은 입력은 1 chunk/field.
        List<TextStore> saved = captureSaved();
        assertThat(saved).hasSize(3);
        assertThat(saved).extracting(TextStore::getFieldName)
                .containsExactlyInAnyOrder("ds:0:meta", "ds:0:row:0", "ds:0:row:1");
    }

    // ── IN-list chunking: writeBatchFields, writeBatch, deleteByEntityIds ──

    @Test
    void writeBatchFields_fieldNamesAboveChunkSize_chunksDeleteIntoMultipleCalls() {
        // IN_CHUNK 의 2.5 배 fields → DELETE-IN 은 3 청크로 분할 (full, full, half).
        // INSERT 측 saveAll 은 단일 호출 유지 (Hibernate jdbc batch_size 가 따로 처리).
        int total = TextStoreService.IN_CHUNK * 2 + TextStoreService.IN_CHUNK / 2;
        Map<String, String> fields = new LinkedHashMap<>();
        for (int i = 0; i < total; i++) fields.put("f:" + i, "v");

        service.writeBatchFields(ENTITY_TYPE, "1", fields);

        ArgumentCaptor<List<String>> captor = ArgumentCaptor.forClass(List.class);
        verify(repository, times(3))
                .deleteByEntityTypeAndEntityIdAndFieldNameIn(eq(ENTITY_TYPE_CODE), eq("1"), captor.capture());
        List<List<String>> calls = captor.getAllValues();
        assertThat(calls.get(0)).hasSize(TextStoreService.IN_CHUNK);
        assertThat(calls.get(1)).hasSize(TextStoreService.IN_CHUNK);
        assertThat(calls.get(2)).hasSize(TextStoreService.IN_CHUNK / 2);

        verify(repository, times(1)).saveAll(anyList());
    }

    @Test
    void writeBatch_entityIdsAboveChunkSize_chunksDeleteIntoMultipleCalls() {
        int total = TextStoreService.IN_CHUNK + TextStoreService.IN_CHUNK / 2;
        Map<String, String> texts = new LinkedHashMap<>();
        for (int i = 0; i < total; i++) texts.put(String.valueOf(i), "v");

        service.writeBatch(ENTITY_TYPE, FIELD, texts);

        ArgumentCaptor<List<String>> captor = ArgumentCaptor.forClass(List.class);
        verify(repository, times(2))
                .deleteByEntityTypeAndEntityIdInAndFieldName(eq(ENTITY_TYPE_CODE), captor.capture(), eq(FIELD));
        List<List<String>> calls = captor.getAllValues();
        assertThat(calls.get(0)).hasSize(TextStoreService.IN_CHUNK);
        assertThat(calls.get(1)).hasSize(TextStoreService.IN_CHUNK / 2);

        verify(repository, times(1)).saveAll(anyList());
    }

    @Test
    void deleteByEntityIds_aboveChunkSize_chunksIntoMultipleCalls() {
        int total = TextStoreService.IN_CHUNK * 2 + 1;
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < total; i++) ids.add(String.valueOf(i));

        service.deleteByEntityIds(ENTITY_TYPE, ids);

        ArgumentCaptor<List<String>> captor = ArgumentCaptor.forClass(List.class);
        verify(repository, times(3))
                .deleteByEntityTypeAndEntityIdIn(eq(ENTITY_TYPE_CODE), captor.capture());
        List<List<String>> calls = captor.getAllValues();
        assertThat(calls.get(0)).hasSize(TextStoreService.IN_CHUNK);
        assertThat(calls.get(1)).hasSize(TextStoreService.IN_CHUNK);
        assertThat(calls.get(2)).hasSize(1);
    }

    @Test
    void writeBatchFields_fieldNamesExactlyChunkSize_singleDeleteCall() {
        // 경계: 정확히 IN_CHUNK → 단일 청크. off-by-one 회귀 방지.
        Map<String, String> fields = new LinkedHashMap<>();
        for (int i = 0; i < TextStoreService.IN_CHUNK; i++) fields.put("f:" + i, "v");

        service.writeBatchFields(ENTITY_TYPE, "1", fields);

        verify(repository, times(1))
                .deleteByEntityTypeAndEntityIdAndFieldNameIn(eq(ENTITY_TYPE_CODE), eq("1"), anyList());
    }

    // ── helpers ───────────────────────────────────────

    @SuppressWarnings("unchecked")
    private List<TextStore> captureSaved() {
        ArgumentCaptor<List<TextStore>> captor = ArgumentCaptor.forClass(List.class);
        verify(repository).saveAll(captor.capture());
        // 호출자 편의: seq 순으로 정렬해서 반환 (그 외 entityId 가 다른 경우에도 stable).
        List<TextStore> copy = new ArrayList<>(captor.getValue());
        copy.sort(Comparator
                .comparing(TextStore::getEntityId)
                .thenComparing(TextStore::getSeq));
        return copy;
    }

    private static String joined(List<TextStore> chunks) {
        return chunks.stream().map(TextStore::getContent).collect(Collectors.joining());
    }

    private static TextStore chunk(String entityId, String fieldName, int seq, String content) {
        return TextStore.builder()
                .entityType(ENTITY_TYPE_CODE)
                .entityId(entityId)
                .fieldName(fieldName)
                .seq(seq)
                .content(content)
                .build();
    }
}
