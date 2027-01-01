package com.daquv.quvi.service.decision;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BiPredicate;
import java.util.function.Predicate;
import java.util.regex.Pattern;

import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quvi.dto.decision.DecisionEarlierExchangeDto;
import com.daquv.quvi.dto.decision.DecisionExampleDto;
import com.daquv.quvi.dto.decision.DecisionExamplePageDto;
import com.daquv.quvi.dto.decision.DecisionServedDto;
import com.daquv.quvi.dto.decision.DecisionTraceTurnDto;
import com.daquv.quvi.entity.DecisionExample;
import com.daquv.quvi.entity.DecisionExampleSource;
import com.daquv.quvi.entity.TrainingExampleStatus;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.DecisionExampleRepository;
import com.daquv.quvi.service.analysisintent.AnalysisIntentDecision;
import com.daquv.quvi.service.atrest.StoredValueCipher;
import com.daquv.quvi.service.context.ContextVersionResolver;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.util.InListChunks;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.util.PageBounds;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Training Set — 한 Version 의 한 Decision Node 의 Training Example. 예제 본문은 Universe 에 한 번만 저장하고 Version 이 쓰는 예제의 id
 * 를 갖는다({@link DecisionExampleVersionService}). 정답은 사람만 고른다: 가져온 예제는 정답 없이 들어오고, 그 turn 의 판정은 참고로만
 * 옆에 둔다.
 *
 * <p>계약: 읽기는 {@code versionId} 가 null 이면 그 Universe 의 main 을 본다. 쓰기는 쓸 수 있는 Branch 만 받는다 — main 이나 얼린 Branch 면
 * 거절한다({@link VersionWriteGuard}). 고치는 예제는 그 Version 만 쓰는 본문이면 그대로, 다른 Version 도 쓰면 새 본문을 만들어 고친다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DecisionTrainingSetService {

    static final String INPUT_FIELD = "input";
    // #7747 전의 열쇠 — Eval Case 행 id. case key 는 UUID 라 이 꼴이 아니다.
    private static final Pattern ROW_ID_KEY = Pattern.compile("testcase:\\d+");
    private static final int SERVED_PICK_MAX = 30;
    public static final String NO_ANSWER = "none";
    private static final int MAX_PAGE_SIZE = 200;
    private static final int MAX_TURNS = 200;
    private static final int MAX_IMPORT = 200;
    // 표본을 고를 최근 turn 의 수 — 선택지마다 뽑으므로 드문 선택지가 남도록 넉넉히 본다
    private static final int SAMPLE_TURNS = 1000;
    private static final int MAX_PER_CHOICE = 50;
    // 답 고르기 화면이 보이는 앞 교환의 수. 가까운 것부터 센다
    static final int EARLIER_SHOWN_MAX = 3;

    private final DecisionExampleRepository exampleRepository;
    private final DecisionExampleVersionService exampleVersions;
    private final ContextVersionResolver contextVersionResolver;
    private final VersionWriteGuard versionWriteGuard;
    private final TextStoreService textStoreService;
    private final StoredValueCipher cipher;
    private final DecisionTurnInputs turnInputs;
    private final DecisionHistory decisionHistory;

    /**
     * 학습에 드는 예제 하나 — 판정 입력과 사람이 고른 정답.
     *
     * @param servedPick 운영 중 head 가 이 대상에 고른 선택지. head 가 채점한 turn 에서 온 예제가 아니면 null
     */
    public record Labeled(DecisionExample example, ObjectNode input, String servedPick) {
    }

    @Transactional(readOnly = true)
    public DecisionExamplePageDto list(Long universeId, Long versionId, NodeType nodeType, String status,
                                       String answer, int page, int size) {
        return list(universeId, versionId, nodeType, status, answer, null, page, size);
    }

    /**
     * @param workflowId 차 있으면 그 turn(또는 Eval Case)에서 온 예제만 — 후보를 한 prompt 로 판정하는 node 는 한 turn 의 후보를 함께 답한다.
     *                   거르기 전의 분포는 그대로 Version 전체다
     */
    @Transactional(readOnly = true)
    public DecisionExamplePageDto list(Long universeId, Long versionId, NodeType nodeType, String status,
                                       String answer, String workflowId, int page, int size) {
        DecisionNodeSpec spec = DecisionNodes.require(nodeType);
        List<DecisionExample> all = visible(readVersion(universeId, versionId), universeId, nodeType);
        Map<String, Long> distribution = new LinkedHashMap<>();
        spec.meanings().forEach(m -> distribution.put(m, 0L));
        distribution.put(NO_ANSWER, 0L);
        Map<String, Long> labeled = new LinkedHashMap<>();
        for (DecisionExample e : all) {
            distribution.merge(e.getAnswer() == null ? NO_ANSWER : e.getAnswer(), 1L, Long::sum);
            if (e.getStatus() == TrainingExampleStatus.USED && e.getAnswer() != null) {
                labeled.merge(e.getAnswer(), 1L, Long::sum);
            }
        }
        TrainingExampleStatus statusFilter = status == null || status.isBlank() ? null : statusOf(status);
        List<DecisionExample> filtered = all.stream()
                .filter(e -> statusFilter == null || e.getStatus() == statusFilter)
                .filter(e -> answer == null || answer.isBlank()
                        || (NO_ANSWER.equals(answer) ? e.getAnswer() == null : answer.equals(e.getAnswer())))
                .filter(e -> workflowId == null || workflowId.isBlank() || workflowId.equals(e.getSourceWorkflowId()))
                .toList();
        int pageSize = Math.max(1, Math.min(size <= 0 ? 50 : size, MAX_PAGE_SIZE));
        int from = Math.min(PageBounds.offset(Math.max(page, 0), pageSize), filtered.size());
        List<DecisionExample> slice = filtered.subList(from, Math.min(from + pageSize, filtered.size()));
        Map<String, ObjectNode> inputs = inputsOf(slice);
        return new DecisionExamplePageDto(
                slice.stream().map(e -> toDto(e, inputs.get(String.valueOf(e.getId())))).toList(),
                filtered.size(), distribution, labeled);
    }

    /**
     * Training Example 을 고르는 조건 — 빈 칸은 거르지 않고, 찬 칸은 AND 다. {@code ids} 가 차 있으면 나머지는 보지 않는다.
     *
     * @param answer    선택지의 뜻, 또는 {@link #NO_ANSWER}(답을 고르지 않은 것)
     * @param legacyKey true 면 Eval Case 행 id 로 가져와 아직 옛 열쇠로 남은 TESTCASE 예제만
     */
    public record Filter(List<Long> ids, DecisionExampleSource source, Boolean legacyKey, String answer,
                         TrainingExampleStatus status) {

        boolean byIds() {
            return ids != null && !ids.isEmpty();
        }

        boolean matches(DecisionExample e) {
            if (byIds()) {
                return ids.contains(e.getId());
            }
            return (source == null || e.getSource() == source)
                    && (legacyKey == null || hasLegacyKey(e) == legacyKey)
                    && (answer == null || (NO_ANSWER.equals(answer) ? e.getAnswer() == null : answer.equals(e.getAnswer())))
                    && (status == null || e.getStatus() == status);
        }
    }

    /**
     * 예제 하나와 그 판정 입력 — 입력은 물은 때만 싣는다.
     *
     * @param referenceHidden 답을 고르기 전이라 참고 판정을 보이지 않는 예제(DN-I3)
     * @param earlierExchanges 입력을 물은 ANALYSIS_INTENT 예제만 — {@link #earlierExchanges} 와 같다. 그 밖은 null
     */
    public record ExampleView(DecisionExample example, ObjectNode input, boolean referenceHidden,
                              List<DecisionEarlierExchangeDto> earlierExchanges) {
    }

    /** @param distribution 조건을 걸기 전 그 Version 의 Training Set 전체 — 상태마다 뜻(과 {@link #NO_ANSWER})별 수 */
    public record ExamplePage(List<ExampleView> items, long total, Map<String, Map<String, Long>> distribution) {
    }

    /** 최근 것부터 {@code page} 번째 쪽. */
    @Transactional(readOnly = true)
    public ExamplePage page(Long universeId, Long versionId, NodeType nodeType, Filter filter, int page,
                            int size, boolean withInput) {
        DecisionNodeSpec spec = DecisionNodes.require(nodeType);
        List<DecisionExample> all = visible(readVersion(universeId, versionId), universeId, nodeType);
        Map<String, Map<String, Long>> distribution = new LinkedHashMap<>();
        for (TrainingExampleStatus st : TrainingExampleStatus.values()) {
            Map<String, Long> byAnswer = new LinkedHashMap<>();
            spec.meanings().forEach(m -> byAnswer.put(m, 0L));
            byAnswer.put(NO_ANSWER, 0L);
            distribution.put(st.name(), byAnswer);
        }
        for (DecisionExample e : all) {
            distribution.get(e.getStatus().name()).merge(e.getAnswer() == null ? NO_ANSWER : e.getAnswer(), 1L, Long::sum);
        }
        List<DecisionExample> filtered = all.stream().filter(filter::matches).toList();
        int pageSize = Math.max(1, Math.min(size <= 0 ? 50 : size, MAX_PAGE_SIZE));
        int from = Math.min(PageBounds.offset(Math.max(page, 0), pageSize), filtered.size());
        List<DecisionExample> slice = filtered.subList(from, Math.min(from + pageSize, filtered.size()));
        Map<String, ObjectNode> inputs = withInput ? inputsOf(slice) : Map.of();
        return new ExamplePage(slice.stream()
                .map(e -> new ExampleView(e, inputs.get(String.valueOf(e.getId())), referenceHidden(e),
                        withInput ? earlierExchanges(decisionHistory, e) : null))
                .toList(), filtered.size(), distribution);
    }

    /**
     * 조건에 드는 예제를 USED·EXCLUDED 로 두거나({@code remove} 면) 이 Version 에서 뺀다. 조건으로 고를 때는 {@code expectedCount} 가
     * 지금 드는 수와 같아야 쓴다 — 읽은 뒤 Set 이 바뀌었거나 조건을 잘못 옮긴 호출이 엉뚱한 예제를 고치지 않게.
     *
     * @return 고친 수
     */
    @Transactional
    public int setStatus(Long universeId, Long versionId, NodeType nodeType, Filter filter,
                         Integer expectedCount, TrainingExampleStatus status, boolean remove) {
        Long version = writeVersion(universeId, versionId);
        List<DecisionExample> matched = visible(version, universeId, nodeType).stream().filter(filter::matches).toList();
        if (!filter.byIds() && (expectedCount == null || expectedCount != matched.size())) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "The filter matches " + matched.size()
                    + " Training Examples now, not " + expectedCount + " — nothing was changed. Read them again with "
                    + "ReadTraining view examples and pass its total as expectedCount.");
        }
        if (filter.byIds() && matched.size() < filter.ids().size()) {
            Set<Long> found = new HashSet<>(matched.stream().map(DecisionExample::getId).toList());
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "Not Training Examples of " + nodeType
                    + " on this Version: " + filter.ids().stream().filter(id -> !found.contains(id)).toList()
                    + " — nothing was changed.");
        }
        for (DecisionExample e : matched) {
            if (remove) {
                exampleVersions.unlink(version, e.getId());
                continue;
            }
            DecisionExample w = exampleVersions.writable(version, e);
            w.setStatus(status);
            w.setUpdatedAt(LocalDateTime.now());
        }
        return matched.size();
    }

    /** 이 Version 의 USED·답 있는 예제 수를 답마다 — Training Run 이 받는지(10개 이상, 답 둘 이상) 보는 수. */
    @Transactional(readOnly = true)
    public Map<String, Long> usedAnswered(Long universeId, Long versionId, NodeType nodeType) {
        Map<String, Long> out = new LinkedHashMap<>();
        DecisionNodes.require(nodeType).meanings().forEach(m -> out.put(m, 0L));
        for (DecisionExample e : visible(readVersion(universeId, versionId), universeId, nodeType)) {
            if (e.getStatus() == TrainingExampleStatus.USED && e.getAnswer() != null) {
                out.merge(e.getAnswer(), 1L, Long::sum);
            }
        }
        return out;
    }

    // 운영 표본(SAMPLE)과 ANALYSIS_INTENT 의 Trace 예제는 그 turn 의 판정이 앞머리로 본 앞 교환이 있다(남기지 않은 turn 은 빈 목록).
    // Eval Case 와 사람이 만든 예제는 한 번 묻는 질문이다.
    static List<DecisionHistory.Sourced> earlierSourcedOf(DecisionHistory decisionHistory, DecisionNodeSpec spec,
                                                          DecisionExample example) {
        return drawsEarlier(decisionHistory, spec, example)
                ? decisionHistory.earlierWithSources(example.getSourceWorkflowId(), spec.nodeType()) : List.of();
    }

    private static boolean drawsEarlier(DecisionHistory decisionHistory, DecisionNodeSpec spec, DecisionExample example) {
        return decisionHistory != null && DecisionConversation.continues(spec.nodeType())
                && example.getSourceWorkflowId() != null && (example.getSource() == DecisionExampleSource.SAMPLE
                // Linking node 는 turn 마다 판정이 여럿이고 turn 이 남기는 교환은 그중 하나라, 가져온 항목이 그 교환의 것인지 알 수 없다
                || example.getSource() == DecisionExampleSource.TRACE
                        && spec.nodeType() == NodeType.ANALYSIS_INTENT);
    }

    /** 답을 고르기 전이라 참고 판정을 가리는 예제 — 그 판정에 끌려 사람이 답을 고르지 않게 한다(DN-I3). */
    public static boolean referenceHidden(DecisionExample e) {
        return e.getAnswer() == null && (e.getSource() == DecisionExampleSource.SAMPLE
                || DecisionNodes.of(e.getNodeType()).map(s -> !s.showsReferenceBeforeAnswer()).orElse(false));
    }

    public static boolean hasLegacyKey(DecisionExample e) {
        return e.getSource() == DecisionExampleSource.TESTCASE && e.getSourceWorkflowId() != null
                && ROW_ID_KEY.matcher(e.getSourceWorkflowId()).matches();
    }

    @Transactional(readOnly = true)
    public DecisionExampleDto get(Long universeId, Long versionId, Long id) {
        DecisionExample e = requireIn(readVersion(universeId, versionId), universeId, id);
        return toDto(e, inputsOf(List.of(e)).get(String.valueOf(id)));
    }

    /** {@link #get} 에 Training Run 이 그 예제 앞에 붙이는 앞 교환을 더한 것. 답 고르기 화면이 한 예제를 열 때만 쓴다. */
    @Transactional(readOnly = true)
    public DecisionExampleDto view(Long universeId, Long versionId, Long id) {
        DecisionExample e = requireIn(readVersion(universeId, versionId), universeId, id);
        return toDto(e, inputsOf(List.of(e)).get(String.valueOf(id)), earlierExchanges(decisionHistory, e));
    }

    /**
     * ANALYSIS_INTENT 예제의 앞 교환 가운데 가까운 {@value #EARLIER_SHOWN_MAX} 개를 오래된 것부터. 그때 head 가 고른 답은 예제에 답을 고르기 전에는 가린다(DN-I3).
     *
     * @return 다른 node 면 null, 앞 교환이 없는 예제면 빈 목록
     */
    public static List<DecisionEarlierExchangeDto> earlierExchanges(DecisionHistory decisionHistory, DecisionExample e) {
        if (e.getNodeType() != NodeType.ANALYSIS_INTENT) {
            return null;
        }
        List<AnalysisIntentDecision.Exchange> all = AnalysisIntentDecision.exchangesIn(
                earlierSourcedOf(decisionHistory, AnalysisIntentDecision.SPEC, e));
        boolean hide = referenceHidden(e);
        return all.subList(Math.max(0, all.size() - EARLIER_SHOWN_MAX), all.size()).stream()
                .map(x -> new DecisionEarlierExchangeDto(x.question(), hide ? null : x.answer(), x.workflowId()))
                .toList();
    }

    @Transactional
    public DecisionExampleDto create(Long universeId, Long versionId, String userId, NodeType nodeType,
                                     JsonNode input, String answer, String memo) {
        Long version = writeVersion(universeId, versionId);
        DecisionNodeSpec spec = DecisionNodes.require(nodeType);
        ObjectNode normalized = normalize(spec, input);
        DecisionExample saved = exampleRepository.save(DecisionExample.builder()
                .universeId(universeId)
                .nodeType(nodeType)
                .itemName(truncate(spec.itemName(normalized), 255))
                .source(DecisionExampleSource.MANUAL)
                .status(TrainingExampleStatus.USED)
                .answer(answerOf(spec, answer))
                .memo(truncate(memo, 1000))
                .createdBy(userId)
                .build());
        writeInput(saved.getId(), normalized);
        exampleVersions.link(universeId, version, saved.getId(), nodeType.name() + "|manual:" + saved.getId());
        return toDto(saved, normalized);
    }

    /** body 에 있는 칸(answer·memo·status)만 바꾼다 — {@code answer} 가 null 이거나 빈 글이면 정답을 지운다. 판정 입력은 바꾸지 않는다. */
    @Transactional
    public DecisionExampleDto update(Long universeId, Long versionId, Long id, JsonNode body) {
        Long version = writeVersion(universeId, versionId);
        DecisionExample e = exampleVersions.writable(version, requireIn(version, universeId, id));
        DecisionNodeSpec spec = DecisionNodes.require(e.getNodeType());
        if (body.has("answer")) {
            e.setAnswer(answerOf(spec, body.path("answer").isNull() ? null : body.path("answer").asText()));
        }
        if (body.has("memo")) {
            e.setMemo(truncate(body.path("memo").isNull() ? null : body.path("memo").asText(), 1000));
        }
        if (body.has("status")) {
            e.setStatus(statusOf(body.path("status").asText()));
        }
        e.setUpdatedAt(LocalDateTime.now());
        return toDto(e, inputsOf(List.of(e)).get(String.valueOf(e.getId())));
    }

    /** 한 turn(또는 Eval Case)의 후보 모두, 최근 것부터 — 후보 여럿을 한 prompt 로 판정하는 node 만. 없으면 빈 목록. */
    @Transactional(readOnly = true)
    public List<DecisionExampleDto> turn(Long universeId, Long versionId, NodeType nodeType, String workflowId) {
        requirePacked(nodeType);
        List<DecisionExample> candidates = candidatesOf(readVersion(universeId, versionId), universeId, nodeType,
                workflowId);
        Map<String, ObjectNode> inputs = inputsOf(candidates);
        return candidates.stream().map(e -> toDto(e, inputs.get(String.valueOf(e.getId())))).toList();
    }

    /**
     * 한 turn 의 후보 모두에 한꺼번에 답한다 — {@code firstChoice} 의 후보가 첫 선택지, 나머지가 둘째다. Training Run 은 한 turn 의 답
     * 있는 후보를 한 prompt 로 그리므로, 일부만 답한 turn 은 운영이 묻지 않는 잘린 목록으로 배운다.
     *
     * @return 답한 후보 수
     */
    @Transactional
    public int answerTurn(Long universeId, Long versionId, NodeType nodeType, String workflowId,
                          Set<Long> firstChoice) {
        DecisionNodeSpec spec = requirePacked(nodeType);
        Long version = writeVersion(universeId, versionId);
        List<DecisionExample> candidates = candidatesOf(version, universeId, nodeType, workflowId);
        if (candidates.isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "No Training Example of " + nodeType
                    + " on this Version comes from " + workflowId + " — nothing was changed.");
        }
        Set<Long> ids = new HashSet<>(candidates.stream().map(DecisionExample::getId).toList());
        List<Long> outside = firstChoice.stream().filter(id -> !ids.contains(id)).toList();
        if (!outside.isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "Not candidates of " + workflowId
                    + " on this Version: " + outside + " — nothing was changed.");
        }
        for (DecisionExample e : candidates) {
            boolean first = firstChoice.contains(e.getId());
            DecisionExample w = exampleVersions.writable(version, e);
            w.setAnswer(spec.meanings().get(first ? 0 : 1));
            w.setUpdatedAt(LocalDateTime.now());
        }
        return candidates.size();
    }

    private static DecisionNodeSpec requirePacked(NodeType nodeType) {
        DecisionNodeSpec spec = DecisionNodes.require(nodeType);
        if (!spec.packed()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, nodeType
                    + " judges each item on its own — answer its Training Examples one by one.");
        }
        return spec;
    }

    private List<DecisionExample> candidatesOf(Long versionId, Long universeId, NodeType nodeType,
                                               String workflowId) {
        return visible(versionId, universeId, nodeType).stream()
                .filter(e -> workflowId != null && workflowId.equals(e.getSourceWorkflowId()))
                .toList();
    }

    @Transactional
    public void delete(Long universeId, Long versionId, Long id) {
        Long version = writeVersion(universeId, versionId);
        DecisionExample e = requireIn(version, universeId, id);
        exampleVersions.unlink(version, e.getId());
    }

    /**
     * 판정 입력을 남긴 turn 의 한 쪽.
     *
     * @param turns 판정 입력을 읽은 turn 만 — 열지 못한 turn 은 빠지므로 쪽 크기보다 적어도 마지막 쪽이 아니다
     * @param hasMore 다음 쪽이 있을 수 있다 — 끝을 이것으로 판단할 것
     * @param unreadable 이 쪽에서 판정 입력을 열지 못해 뺀 turn 수
     */
    public record TraceTurnPage(List<DecisionTraceTurnDto> turns, boolean hasMore, int unreadable) {
    }

    /** 판정 입력을 남긴 turn — 가져올 후보, 최근 것부터 {@code page} 번째 쪽. 이미 가져온 turn 은 표시만 한다. */
    @Transactional(readOnly = true)
    public TraceTurnPage traceTurnPage(Long universeId, Long versionId, NodeType nodeType, int page,
                                       int limit) {
        DecisionNodeSpec spec = DecisionNodes.require(nodeType);
        if (!spec.importsFromTrace()) {
            return new TraceTurnPage(List.of(), false, 0);
        }
        int size = Math.max(1, Math.min(limit <= 0 ? 50 : limit, MAX_TURNS));
        List<Object[]> rows = exampleRepository.findTurnsWithField(universeId, TextStoreEntityType.WORKFLOW.code(),
                DecisionTurnInputs.field(nodeType), PageBounds.of(Math.max(page, 0), size));
        List<String> ids = rows.stream().map(r -> (String) r[0]).toList();
        Map<String, ObjectNode> turns = turnInputs.readBatch(ids, nodeType);
        Set<String> imported = importedTurns(readVersion(universeId, versionId), universeId, nodeType, ids);
        List<DecisionTraceTurnDto> out = new ArrayList<>();
        for (Object[] row : rows) {
            String workflowId = (String) row[0];
            ObjectNode turn = turns.get(workflowId);
            if (turn == null) {
                continue;
            }
            List<DecisionTraceTurnDto.Item> items = DecisionTurnInputs.items(turn).stream()
                    .map(i -> new DecisionTraceTurnDto.Item(spec.itemName(i.input()),
                            i.input().path("label").asText(null),
                            // 답을 고르기 전에는 참고를 보이지 않는 node — 가져올 turn 을 고르는 목록에서도 보이지 않는다(DN-I3)
                            spec.showsReferenceBeforeAnswer() ? i.verdict() : null))
                    .toList();
            // 결과 column 마다 묻는 Node 는 질문을 turn 에, 질문 하나를 묻는 Node 는 그 항목에 둔다
            String question = turn.path("question").asText(null);
            if (question == null) {
                question = DecisionTurnInputs.items(turn).stream().map(i -> i.input().path("question").asText(null))
                        .filter(Objects::nonNull).findFirst().orElse(null);
            }
            out.add(new DecisionTraceTurnDto(workflowId, toLocal(row[1]), question, items, imported.contains(workflowId)));
        }
        return new TraceTurnPage(out, rows.size() == size, rows.size() - out.size());
    }

    /**
     * 다른 곳에서 정답까지 정해 가져오는 예제 하나.
     *
     * @param key 이 예제가 나온 곳의 이름(Eval Case 는 {@code testcase:<case key>}) — 같은 곳의 같은 대상을 두 번 가져오지 않게 하는 열쇠다
     */
    public record Answered(String key, ObjectNode input, String answer) {
    }

    /**
     * 이 Version 이 쓰는 예제 가운데 가져온 열쇠가 {@code key} 에 맞는 것을 이 Version 에서 뺀다 — 같은 출처를 다른 열쇠로 다시 가져와
     * 둘이 겹칠 때. 다른 Version 의 것은 그대로다.
     *
     * @return 뺀 수
     */
    @Transactional
    public int retire(Long universeId, Long versionId, NodeType nodeType, Predicate<String> key) {
        return retire(universeId, versionId, nodeType, (k, item) -> key.test(k));
    }

    /** {@link #retire(Long, Long, NodeType, Predicate)} 를 열쇠와 대상 이름(Schema Linking 은 테이블 이름)으로 가른다. */
    @Transactional
    public int retire(Long universeId, Long versionId, NodeType nodeType, BiPredicate<String, String> keyAndItem) {
        Long version = writeVersion(universeId, versionId);
        int retired = 0;
        for (DecisionExample e : visible(version, universeId, nodeType)) {
            if (e.getSourceWorkflowId() != null && keyAndItem.test(e.getSourceWorkflowId(), e.getItemName())) {
                exampleVersions.unlink(version, e.getId());
                retired++;
            }
        }
        return retired;
    }

    /**
     * 운영 중 head 가 채점한 최근 turn 에서, head 가 고른 선택지마다 {@code perChoice} 개까지 대상을 무작위로 뽑아 정답 없는 예제로
     * 넣는다. 사람이 turn 을 고르면 표본이 치우치고, "아님" 같은 판정을 받은 turn 은 뒤 단계에 오지 않아 아무도 보지 않으므로
     * 선택지마다 따로 뽑는다.
     *
     * @return 선택지의 뜻 → 뽑은 수
     */
    @Transactional
    public Map<String, Integer> sample(Long universeId, Long versionId, String userId, NodeType nodeType,
                                       int perChoice) {
        Long version = writeVersion(universeId, versionId);
        DecisionNodeSpec spec = DecisionNodes.require(nodeType);
        if (perChoice < 1 || perChoice > MAX_PER_CHOICE) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "선택지마다 뽑을 수는 1 에서 " + MAX_PER_CHOICE + " 사이입니다");
        }
        SamplePool pool = samplePool(universeId, version, nodeType);
        Map<String, LocalDateTime> at = pool.at();
        Map<String, ObjectNode> turns = pool.turns();
        Map<String, Set<String>> existing = pool.existing();
        if (spec.packed()) {
            return sampleWholeTurns(spec, universeId, version, userId, nodeType, perChoice, at, turns, existing);
        }
        Map<String, List<Map.Entry<String, DecisionTurnInputs.Item>>> byPick = new LinkedHashMap<>();
        spec.meanings().forEach(m -> byPick.put(m, new ArrayList<>()));
        turns.forEach((workflowId, turn) -> {
            for (DecisionTurnInputs.Item item : DecisionTurnInputs.items(turn)) {
                if (item.headPick() != null && byPick.containsKey(item.headPick())) {
                    byPick.get(item.headPick()).add(Map.entry(workflowId, item));
                }
            }
        });
        Map<String, Integer> out = new LinkedHashMap<>();
        byPick.forEach((pick, candidates) -> {
            Collections.shuffle(candidates, ThreadLocalRandom.current());
            int taken = 0;
            for (Map.Entry<String, DecisionTurnInputs.Item> c : candidates) {
                if (taken >= perChoice) {
                    break;
                }
                if (save(spec, universeId, version, userId, nodeType, c.getKey(), at.get(c.getKey()), c.getValue(),
                        DecisionExampleSource.SAMPLE, existing)) {
                    taken++;
                }
            }
            out.put(pick, taken);
        });
        return out;
    }

    private record SamplePool(Map<String, LocalDateTime> at, Map<String, ObjectNode> turns,
                              Map<String, Set<String>> existing) {
    }

    /** 표본을 뽑을 최근 turn — 그 시각, 판정 입력, 이 version 에 이미 들어온 대상 이름. */
    private SamplePool samplePool(Long universeId, Long version, NodeType nodeType) {
        List<Object[]> rows = exampleRepository.findTurnsWithField(universeId, TextStoreEntityType.WORKFLOW.code(),
                DecisionTurnInputs.field(nodeType), PageRequest.of(0, SAMPLE_TURNS));
        Map<String, LocalDateTime> at = new LinkedHashMap<>();
        rows.forEach(r -> at.put((String) r[0], toLocal(r[1])));
        Map<String, Set<String>> existing = existingItems(version, universeId, nodeType, at.keySet());
        Map<String, ObjectNode> turns = new LinkedHashMap<>();
        InListChunks.split(new ArrayList<>(at.keySet()))
                .forEach(chunk -> turns.putAll(turnInputs.readBatch(chunk, nodeType)));
        return new SamplePool(at, turns, existing);
    }

    /**
     * 후보 전체가 한 prompt 인 node 는 turn 째 뽑는다 — 후보 몇 개만 가져오면 학습이 그 몇 개를 한 prompt 로 그려, 운영이 보지 않는 잘린
     * 목록으로 배운다. 무작위로 고른 turn 을 통째로 넣되, 선택지마다 {@code perChoice} 개를 채우면 멈춘다. 이미 한 대상이라도 들어온
     * turn 은 건너뛴다.
     */
    private Map<String, Integer> sampleWholeTurns(DecisionNodeSpec spec, Long universeId, Long version, String userId,
                                                  NodeType nodeType, int perChoice,
                                                  Map<String, LocalDateTime> at, Map<String, ObjectNode> turns,
                                                  Map<String, Set<String>> existing) {
        Map<String, Integer> out = new LinkedHashMap<>();
        spec.meanings().forEach(m -> out.put(m, 0));
        List<String> order = new ArrayList<>(turns.keySet());
        Collections.shuffle(order, ThreadLocalRandom.current());
        for (String workflowId : order) {
            if (out.values().stream().allMatch(n -> n >= perChoice)) {
                break;
            }
            List<DecisionTurnInputs.Item> items = DecisionTurnInputs.items(turns.get(workflowId));
            boolean served = !items.isEmpty() && items.stream()
                    .allMatch(i -> i.headPick() != null && out.containsKey(i.headPick()));
            if (!served || !existing.getOrDefault(workflowId, Set.of()).isEmpty()) {
                continue;
            }
            for (DecisionTurnInputs.Item item : items) {
                if (save(spec, universeId, version, userId, nodeType, workflowId, at.get(workflowId), item,
                        DecisionExampleSource.SAMPLE, existing)) {
                    out.merge(item.headPick(), 1, Integer::sum);
                }
            }
        }
        return out;
    }

    /** 대상 하나를 예제로 — 이미 있거나 판정 입력이 맞지 않으면 만들지 않는다. {@code existing} 에 만든 것을 더한다. */
    private boolean save(DecisionNodeSpec spec, Long universeId, Long versionId, String userId,
                         NodeType nodeType, String workflowId, LocalDateTime turnAt, DecisionTurnInputs.Item item,
                         DecisionExampleSource source, Map<String, Set<String>> existing) {
        ObjectNode input;
        try {
            input = spec.normalize(item.input());
        } catch (IllegalArgumentException e) {
            return false;
        }
        String itemName = truncate(spec.itemName(input), 255);
        if (!existing.computeIfAbsent(workflowId, k -> new HashSet<>()).add(itemName)) {
            return false;
        }
        // 판정하지 못한 대상은 verdict 가 null 이다 — List.of 의 contains(null) 은 던진다
        boolean judged = item.verdict() != null && spec.meanings().contains(item.verdict());
        // served_pick 은 answer 와 같은 폭이다 — 넘치는 것은 어느 선택지의 뜻도 아니라 남기지 않는다.
        boolean served = item.headId() != null && item.headPick() != null
                && item.headPick().length() <= SERVED_PICK_MAX;
        DecisionExample saved = exampleRepository.save(DecisionExample.builder()
                .universeId(universeId)
                .nodeType(nodeType)
                .itemName(itemName)
                .source(source)
                .status(TrainingExampleStatus.USED)
                .referenceAnswer(judged ? item.verdict() : null)
                .referenceBackend(judged
                        ? item.byHead() ? DecisionTurnInputs.HEAD : DecisionTurnInputs.GENERATION : null)
                .sourceWorkflowId(workflowId)
                .servedHeadId(served ? item.headId() : null)
                .servedPick(served ? item.headPick() : null)
                .servedAt(served ? turnAt : null)
                .createdBy(userId)
                .build());
        writeInput(saved.getId(), input);
        exampleVersions.link(universeId, versionId, saved.getId(), identityOf(nodeType, workflowId, itemName));
        return true;
    }

    /**
     * head 마다 운영 정확도: 사람이 답을 고른 표본(SAMPLE, 선택지마다 무작위로 뽑은 것) 가운데 그 head 가 운영 중 고른 선택지가
     * 답과 같은 비율. 주(월요일 시작, turn 시각)마다, 그리고 head 가 고른 선택지마다 센다.
     */
    @Transactional(readOnly = true)
    public Map<Long, DecisionServedDto> served(Long universeId, Long versionId, NodeType nodeType) {
        // Trace 에서 가져온 turn 도 served pick 을 갖지만(학습이 읽는다) 세지 않는다 — 지목해 가져온 turn 은 틀린 판정 쪽으로 몰리고, 가져온 길은
        // 남지 않아 최근 turn 을 가져온 것과 가를 수 없다. 선택지마다 무작위로 뽑은 표본만 센다
        List<DecisionExample> all = visible(readVersion(universeId, versionId), universeId, nodeType).stream()
                .filter(e -> e.getSource() == DecisionExampleSource.SAMPLE)
                .toList();
        List<DecisionExample> answered = all.stream()
                .filter(e -> e.getStatus() == TrainingExampleStatus.USED && e.getAnswer() != null)
                .toList();
        Map<Long, TreeMap<LocalDate, int[]>> weeks = new HashMap<>();
        Map<Long, Map<String, int[]>> picks = new HashMap<>();
        for (DecisionExample e : answered) {
            if (e.getServedHeadId() == null || e.getServedPick() == null) {
                continue;
            }
            Long head = e.getServedHeadId();
            int agreed = e.getServedPick().equals(e.getAnswer()) ? 1 : 0;
            LocalDateTime at = e.getServedAt() != null ? e.getServedAt() : e.getCreatedAt();
            if (at != null) {
                LocalDate week = at.toLocalDate().with(DayOfWeek.MONDAY);
                int[] w = weeks.computeIfAbsent(head, k -> new TreeMap<>()).computeIfAbsent(week, k -> new int[2]);
                w[0]++;
                w[1] += agreed;
            }
            int[] p = picks.computeIfAbsent(head, k -> new LinkedHashMap<>())
                    .computeIfAbsent(e.getServedPick(), k -> new int[2]);
            p[0]++;
            p[1] += agreed;
        }
        DecisionNodeSpec spec = DecisionNodes.require(nodeType);
        Map<Long, DecisionServedDto.Questions> questions = spec.kind() == DecisionNodeSpec.Kind.LINKING
                ? servedQuestions(all, spec, nodeType) : Map.of();
        Map<Long, DecisionServedDto> out = new HashMap<>();
        picks.forEach((head, byPick) -> {
            int count = byPick.values().stream().mapToInt(v -> v[0]).sum();
            int agreed = byPick.values().stream().mapToInt(v -> v[1]).sum();
            List<DecisionServedDto.Week> w = new ArrayList<>();
            weeks.getOrDefault(head, new TreeMap<>()).forEach((week, v) -> w.add(new DecisionServedDto.Week(week, v[0], v[1])));
            Map<String, DecisionServedDto.Tally> p = new LinkedHashMap<>();
            byPick.forEach((pick, v) -> p.put(pick, new DecisionServedDto.Tally(v[0], v[1])));
            out.put(head, new DecisionServedDto(count, agreed, w, p, questions.get(head)));
        });
        return out;
    }

    /**
     * 후보를 한 prompt 로 판정하는 node 의 head 마다, 운영 중 판정한 turn 가운데 필요한 후보를 모두 고른 turn 의 수 — Training Run 이 재는
     * 질문 Coverage 를 운영에서 잰다. 한 turn 은 그 head 가 판정한 후보가 모두 USED 이고 답이 있을 때만, 필요함이 하나라도 있을 때만 센다:
     * 답이 빈 후보가 남은 turn 을 세면 아직 안 본 Gold 를 놓쳐도 고른 것으로 읽힌다. 판정한 후보는 남은 예제가 아니라 turn 의 판정 입력에서
     * 읽는다: Training Set 에서 뺀 후보나 판정 입력이 맞지 않아 들어오지 못한 후보는 예제가 없어 빈칸으로도 보이지 않는다.
     */
    private Map<Long, DecisionServedDto.Questions> servedQuestions(List<DecisionExample> all, DecisionNodeSpec spec,
                                                                   NodeType nodeType) {
        // 첫 선택지가 "필요함" 이다(DecisionNodeSpec.Kind)
        String needed = spec.meanings().get(0);
        Map<Long, Map<String, List<DecisionExample>>> turns = new HashMap<>();
        for (DecisionExample e : all) {
            if (e.getServedHeadId() != null && e.getServedPick() != null && e.getSourceWorkflowId() != null) {
                turns.computeIfAbsent(e.getServedHeadId(), k -> new LinkedHashMap<>())
                        .computeIfAbsent(e.getSourceWorkflowId(), k -> new ArrayList<>()).add(e);
            }
        }
        Set<String> workflowIds = new HashSet<>();
        turns.values().forEach(byTurn -> workflowIds.addAll(byTurn.keySet()));
        Map<String, ObjectNode> records = new HashMap<>();
        InListChunks.split(workflowIds).forEach(chunk -> records.putAll(turnInputs.readBatch(chunk, nodeType)));
        Map<Long, DecisionServedDto.Questions> out = new HashMap<>();
        turns.forEach((head, byTurn) -> {
            int count = 0;
            int covered = 0;
            for (Map.Entry<String, List<DecisionExample>> turn : byTurn.entrySet()) {
                List<DecisionExample> items = turn.getValue();
                boolean answered = items.stream().allMatch(e -> e.getStatus() == TrainingExampleStatus.USED && e.getAnswer() != null);
                if (!answered || items.stream().noneMatch(e -> needed.equals(e.getAnswer()))
                        || !holdsEveryJudged(spec, head, records.get(turn.getKey()), items)) {
                    continue;
                }
                count++;
                if (items.stream().filter(e -> needed.equals(e.getAnswer())).allMatch(e -> needed.equals(e.getServedPick()))) {
                    covered++;
                }
            }
            if (count > 0) {
                out.put(head, new DecisionServedDto.Questions(count, covered));
            }
        });
        return out;
    }

    // turn 의 판정 입력이 남지 않았으면(Trace 를 지웠으면) head 가 판정한 후보를 알 수 없어 세지 않는다
    private static boolean holdsEveryJudged(DecisionNodeSpec spec, Long head, ObjectNode turn,
                                            List<DecisionExample> items) {
        if (turn == null) {
            return false;
        }
        Set<String> held = new HashSet<>();
        items.forEach(e -> held.add(e.getItemName()));
        for (DecisionTurnInputs.Item item : DecisionTurnInputs.items(turn)) {
            if (!head.equals(item.headId())) {
                continue;
            }
            try {
                if (!held.contains(truncate(spec.itemName(spec.normalize(item.input())), 255))) {
                    return false;
                }
            } catch (IllegalArgumentException e) {
                return false;
            }
        }
        return true;
    }

    /** 학습에 드는 예제 — 사용 상태이고 정답이 있는 것. */
    @Transactional(readOnly = true)
    public List<Labeled> labeled(Long universeId, Long versionId, NodeType nodeType) {
        List<DecisionExample> used = visible(readVersion(universeId, versionId), universeId, nodeType)
                .stream()
                .filter(e -> e.getStatus() == TrainingExampleStatus.USED && e.getAnswer() != null)
                .toList();
        Map<String, ObjectNode> inputs = inputsOf(used);
        List<Labeled> out = new ArrayList<>();
        for (DecisionExample e : used) {
            ObjectNode input = inputs.get(String.valueOf(e.getId()));
            if (input != null) {
                out.add(new Labeled(e, input, e.getServedHeadId() == null ? null : e.getServedPick()));
            }
        }
        return out;
    }

    private Set<String> importedTurns(Long versionId, Long universeId, NodeType nodeType,
                                      Collection<String> workflowIds) {
        Set<String> wanted = new HashSet<>(workflowIds);
        Set<String> out = new HashSet<>();
        for (DecisionExample e : visible(versionId, universeId, nodeType)) {
            if (e.getSourceWorkflowId() != null && wanted.contains(e.getSourceWorkflowId())) {
                out.add(e.getSourceWorkflowId());
            }
        }
        return out;
    }

    private Map<String, Set<String>> existingItems(Long versionId, Long universeId, NodeType nodeType,
                                                   Collection<String> workflowIds) {
        Map<String, Set<String>> out = new HashMap<>();
        Set<String> wanted = new HashSet<>(workflowIds);
        if (wanted.isEmpty()) {
            return out;
        }
        for (DecisionExample e : visible(versionId, universeId, nodeType)) {
            if (e.getSourceWorkflowId() != null && wanted.contains(e.getSourceWorkflowId())) {
                out.computeIfAbsent(e.getSourceWorkflowId(), k -> new HashSet<>()).add(e.getItemName());
            }
        }
        return out;
    }

    // ── version ──

    /** 읽는 version — null 이면 그 Universe 의 main. */
    private Long readVersion(Long universeId, Long versionId) {
        return versionId != null ? versionId : contextVersionResolver.mainOf(universeId);
    }

    /** 쓰는 version — null 이면 main 이라 거절된다(main 은 PR 로만 바뀐다). */
    private Long writeVersion(Long universeId, Long versionId) {
        Long version = readVersion(universeId, versionId);
        versionWriteGuard.rejectIfNotWritable(version);
        return version;
    }

    /** 그 version 이 쓰는 그 node 의 예제 — 최근 것부터. */
    private List<DecisionExample> visible(Long versionId, Long universeId, NodeType nodeType) {
        List<Long> ids = exampleVersions.exampleIdsOf(versionId);
        if (ids.isEmpty()) {
            return List.of();
        }
        return InListChunks.query(ids, exampleRepository::findAllById).stream()
                .filter(e -> universeId.equals(e.getUniverseId()) && e.getNodeType() == nodeType)
                .sorted((x, y) -> Long.compare(y.getId(), x.getId()))
                .toList();
    }

    /** 같은 곳의 같은 대상을 version 사이에서 짝짓는 열쇠 — 가져온 예제는 그 곳과 대상 이름으로 정해진다. */
    static String identityOf(NodeType nodeType, String workflowId, String itemName) {
        return nodeType.name() + "|" + workflowId + "|" + itemName;
    }

    private Map<String, ObjectNode> inputsOf(List<DecisionExample> examples) {
        Map<String, ObjectNode> out = new LinkedHashMap<>();
        if (examples.isEmpty()) {
            return out;
        }
        textStoreService.readBatch(TextStoreEntityType.DECISION_EXAMPLE,
                examples.stream().map(e -> String.valueOf(e.getId())).toList(), INPUT_FIELD).forEach((id, stored) -> {
            String json = cipher.open(stored);
            if (json == null) {
                return;
            }
            try {
                if (JsonMappers.DEFAULT.readTree(json) instanceof ObjectNode o) {
                    out.put(id, o);
                }
            } catch (Exception e) {
                log.debug("Training Example 입력을 읽지 못함: id={} - {}", id, e.toString());
            }
        });
        return out;
    }

    private void writeInput(Long id, ObjectNode input) {
        try {
            textStoreService.write(TextStoreEntityType.DECISION_EXAMPLE, String.valueOf(id), INPUT_FIELD,
                    cipher.seal(JsonMappers.DEFAULT.writeValueAsString(input)));
        } catch (Exception e) {
            throw new IllegalStateException("Training Example 입력 저장 실패", e);
        }
    }

    private DecisionExample requireIn(Long versionId, Long universeId, Long id) {
        boolean used = exampleVersions.exampleIdsOf(versionId).contains(id);
        return exampleRepository.findByIdAndUniverseId(id, universeId).filter(e -> used)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND, "Training Example 이 없습니다"));
    }

    private static ObjectNode normalize(DecisionNodeSpec spec, JsonNode input) {
        if (!(input instanceof ObjectNode o)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "판정 입력이 없습니다");
        }
        try {
            return spec.normalize(o);
        } catch (IllegalArgumentException e) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, e.getMessage());
        }
    }

    static String answerOf(DecisionNodeSpec spec, String answer) {
        if (answer == null || answer.isBlank()) {
            return null;
        }
        if (!spec.meanings().contains(answer)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "선택지에 없는 정답입니다: " + answer);
        }
        return answer;
    }

    private static TrainingExampleStatus statusOf(String status) {
        try {
            return TrainingExampleStatus.valueOf(status);
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "상태가 올바르지 않습니다: " + status);
        }
    }

    private static String truncate(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }

    private static LocalDateTime toLocal(Object value) {
        if (value instanceof LocalDateTime t) {
            return t;
        }
        if (value instanceof Timestamp t) {
            return t.toLocalDateTime();
        }
        if (value instanceof Instant i) {
            return LocalDateTime.ofInstant(i, ZoneId.systemDefault());
        }
        return null;
    }

    private static DecisionExampleDto toDto(DecisionExample e, ObjectNode input) {
        return toDto(e, input, null);
    }

    private static DecisionExampleDto toDto(DecisionExample e, ObjectNode input,
                                            List<DecisionEarlierExchangeDto> earlierExchanges) {
        // 참고 판정에 끌려 답을 고르지 않게 가리는 node 와, head 를 재는 표본은 답을 고르기 전까지 참고를 내지 않는다 — 표본에서
        // 참고를 보고 고르면 운영 정확도가 head 쪽으로 부푼다
        boolean hide = referenceHidden(e);
        return new DecisionExampleDto(e.getId(), e.getNodeType().name(), e.getSource().name(), e.getStatus().name(),
                e.getAnswer(), hide ? null : e.getReferenceAnswer(), hide ? null : e.getReferenceBackend(), hide, e.getMemo(),
                e.getSourceWorkflowId(), input, e.getCreatedBy(), e.getCreatedAt(), e.getUpdatedAt(), earlierExchanges);
    }
}
