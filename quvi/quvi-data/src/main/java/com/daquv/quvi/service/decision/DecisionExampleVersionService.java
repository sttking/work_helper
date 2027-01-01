package com.daquv.quvi.service.decision;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quvi.dto.sl.DiffStatus;
import com.daquv.quvi.dto.sl.SlDiffResult.DiffEntry;
import com.daquv.quvi.dto.sl.SlDiffResult.FieldChange;
import com.daquv.quvi.entity.DecisionExample;
import com.daquv.quvi.entity.DecisionExampleVersion;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.DecisionExampleRepository;
import com.daquv.quvi.repository.DecisionExampleVersionRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.atrest.StoredValueCipher;
import com.daquv.quvi.service.sl.spec.FieldSpec;
import com.daquv.quvi.util.InListChunks;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Training Example 이 version 축에서 하는 일 — fork 복사, version 삭제, diff 투영, diff 반영. 예제 본문은 한 번만 저장하고 version 은
 * 쓰는 예제의 id 만 갖는다({@link DecisionExampleVersion}) — fork 는 id 만 복사하고 머지는 id 를 옮긴다. 본문을 고칠 때 다른
 * version 이 같은 본문을 쓰고 있으면 새 본문을 만들어 이 version 의 id 만 바꾼다({@link #writable}).
 *
 * <p>diff 항목의 이름은 {@code nodeType|…} 로 시작하는 identity 다 — 행 id 는 고칠 때마다 바뀌어 짝을 잇지 못한다.
 *
 * <p>계약: 어느 version 도 쓰지 않게 된 본문은 지운다 — {@link #release} 를 지나지 않고 link 를 지우면 고아 본문이 남는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DecisionExampleVersionService {

    public static final String FIELD_ANSWER = "answer";
    public static final String FIELD_STATUS = "status";
    public static final String FIELD_MEMO = "memo";
    public static final String FIELD_INPUT = "input";

    /** diff 가 보는 예제 하나 — 본문을 고르는 사람의 칸이다. 참고 판정·운영 판정은 정답이 아니라 싣지 않는다. */
    public record Snapshot(String answer, String status, String memo, String input) {}

    public static final List<FieldSpec<Snapshot>> DIFF_FIELDS = List.of(
            FieldSpec.readOnly(FIELD_ANSWER, Snapshot::answer),
            FieldSpec.readOnly(FIELD_STATUS, Snapshot::status),
            FieldSpec.readOnly(FIELD_MEMO, Snapshot::memo),
            FieldSpec.readOnly(FIELD_INPUT, Snapshot::input));

    private static final Set<String> ALL_FIELDS = Set.of(FIELD_ANSWER, FIELD_STATUS, FIELD_MEMO, FIELD_INPUT);

    private final DecisionExampleVersionRepository links;
    private final DecisionExampleRepository examples;
    private final TextStoreService textStoreService;
    private final StoredValueCipher cipher;

    /** version 이 쓰는 예제 id. */
    @Transactional(readOnly = true)
    public List<Long> exampleIdsOf(Long versionId) {
        return links.findByVersionId(versionId).stream().map(DecisionExampleVersion::getExampleId).toList();
    }

    /** 새 예제를 version 에 건다. identity 는 {@code nodeType|…} 로 시작해야 한다. */
    @Transactional
    public void link(Long universeId, Long versionId, Long exampleId, String identity) {
        links.save(DecisionExampleVersion.builder().universeId(universeId).versionId(versionId).exampleId(exampleId)
                .identity(identity).build());
    }

    /**
     * 이 version 이 쓰는 {@code example} 을 고칠 수 있는 본문으로 돌려준다. 이 version 만 쓰는 본문이면 그대로, 다른 version 도
     * 쓰면 새 본문을 만들어 이 version 이 그것을 쓰게 한다.
     */
    @Transactional
    public DecisionExample writable(Long versionId, DecisionExample example) {
        if (links.countByExampleId(example.getId()) <= 1) {
            return example;
        }
        DecisionExampleVersion link = links.findByVersionIdAndExampleId(versionId, example.getId())
                .orElseThrow(() -> new IllegalStateException("version " + versionId + " 이 예제 " + example.getId() + " 을 쓰지 않는다"));
        DecisionExample copy = copyOf(example, null);
        link.setExampleId(copy.getId());
        return copy;
    }

    /** version 이 쓰던 예제를 놓는다 — 어느 version 도 쓰지 않게 되면 본문을 지운다. */
    @Transactional
    public void unlink(Long versionId, Long exampleId) {
        links.findByVersionIdAndExampleId(versionId, exampleId).ifPresent(links::delete);
        release(List.of(exampleId));
    }

    /** 어느 version 도 쓰지 않는 예제의 본문과 입력을 지운다. */
    @Transactional
    public void release(Collection<Long> exampleIds) {
        if (exampleIds.isEmpty()) {
            return;
        }
        links.flush();
        Set<Long> stillUsed = InListChunks.query(new ArrayList<>(exampleIds), links::findByExampleIdIn).stream()
                .map(DecisionExampleVersion::getExampleId).collect(Collectors.toSet());
        for (Long id : exampleIds) {
            if (!stillUsed.contains(id)) {
                textStoreService.deleteByEntity(TextStoreEntityType.DECISION_EXAMPLE, String.valueOf(id));
                examples.deleteById(id);
            }
        }
    }

    /** 원본 version 이 쓰는 예제를 대상 version 이 같이 쓰게 한다 — id 만 옮기고 본문은 그대로다. */
    @Transactional
    public void forkToScope(Long fromVersionId, Long toVersionId) {
        List<DecisionExampleVersion> sources = links.findByVersionId(fromVersionId);
        if (sources.isEmpty()) {
            return;
        }
        List<DecisionExampleVersion> copies = new ArrayList<>(sources.size());
        for (DecisionExampleVersion s : sources) {
            copies.add(DecisionExampleVersion.builder().universeId(s.getUniverseId()).versionId(toVersionId)
                    .exampleId(s.getExampleId()).identity(s.getIdentity()).build());
        }
        links.saveAll(copies);
        log.info("Training Example linked: {} -> {} ({} examples)", fromVersionId, toVersionId, copies.size());
    }

    @Transactional
    public void deleteByScope(Long versionId) {
        List<DecisionExampleVersion> own = links.findByVersionId(versionId);
        if (own.isEmpty()) {
            return;
        }
        List<Long> ids = own.stream().map(DecisionExampleVersion::getExampleId).distinct().toList();
        links.deleteByVersionId(versionId);
        release(ids);
    }

    /** diff 이름(identity) → 그 version 의 예제 투영. */
    @Transactional(readOnly = true)
    public Map<String, Snapshot> snapshotForDiff(Long versionId) {
        List<DecisionExampleVersion> own = links.findByVersionId(versionId);
        Map<Long, DecisionExample> byId = new HashMap<>();
        InListChunks.query(own.stream().map(DecisionExampleVersion::getExampleId).distinct().toList(),
                examples::findAllById).forEach(e -> byId.put(e.getId(), e));
        Map<String, String> inputs = openInputs(byId.keySet());
        Map<String, Snapshot> out = new LinkedHashMap<>();
        for (DecisionExampleVersion link : own) {
            DecisionExample e = byId.get(link.getExampleId());
            if (e == null) {
                continue;
            }
            out.put(link.getIdentity(), new Snapshot(e.getAnswer(), e.getStatus().name(), e.getMemo(),
                    inputs.get(String.valueOf(e.getId()))));
        }
        return out;
    }

    /**
     * diff 항목 하나를 대상 version 에 반영한다. 본문은 옮기지 않고 {@code sourceVersionId} 가 쓰는 예제의 id 를 대상이 쓰게 한다.
     * rebase 에서 사람이 고른 칸만 가져와야 하면(항목의 변경 목록이 일부 칸) 대상 본문의 사본에 그 칸만 얹는다.
     */
    @Transactional
    public void applyDiff(DiffEntry entry, Long targetVersionId, Long sourceVersionId) {
        String identity = entry.getName();
        Optional<DecisionExampleVersion> target = links.findByVersionIdAndIdentity(targetVersionId, identity);
        if (entry.getStatus() == DiffStatus.DELETED) {
            target.ifPresent(l -> unlink(targetVersionId, l.getExampleId()));
            return;
        }
        Optional<DecisionExampleVersion> source = sourceVersionId == null ? Optional.empty()
                : links.findByVersionIdAndIdentity(sourceVersionId, identity);
        if (source.isEmpty()) {
            log.warn("[DecisionExample] diff 원본이 없다 — 건너뛴다: name={}, sourceVersionId={}", identity, sourceVersionId);
            return;
        }
        Long sourceExample = source.get().getExampleId();
        if (target.isEmpty()) {
            links.save(DecisionExampleVersion.builder().universeId(source.get().getUniverseId())
                    .versionId(targetVersionId).exampleId(sourceExample).identity(identity).build());
            return;
        }
        DecisionExampleVersion link = target.get();
        Long before = link.getExampleId();
        if (before.equals(sourceExample)) {
            return;
        }
        Set<String> changed = entry.getChanges() == null || entry.getStatus() == DiffStatus.ADDED
                ? ALL_FIELDS : entry.getChanges().stream().map(FieldChange::getField).collect(Collectors.toSet());
        if (changed.containsAll(ALL_FIELDS)) {
            link.setExampleId(sourceExample);
        } else {
            DecisionExample base = examples.findById(before).orElse(null);
            DecisionExample from = examples.findById(sourceExample).orElse(null);
            if (base == null || from == null) {
                log.warn("[DecisionExample] 본문이 없어 건너뛴다: name={}", identity);
                return;
            }
            link.setExampleId(mergedCopy(base, from, changed).getId());
        }
        release(List.of(before));
    }

    // base 본문의 사본에 changed 칸만 from 의 것을 얹는다
    private DecisionExample mergedCopy(DecisionExample base, DecisionExample from, Set<String> changed) {
        DecisionExample copy = copyOf(base, changed.contains(FIELD_INPUT) ? from.getId() : null);
        if (changed.contains(FIELD_ANSWER)) {
            copy.setAnswer(from.getAnswer());
        }
        if (changed.contains(FIELD_STATUS)) {
            copy.setStatus(from.getStatus());
        }
        if (changed.contains(FIELD_MEMO)) {
            copy.setMemo(from.getMemo());
        }
        return copy;
    }

    /** 본문의 사본 — 입력은 {@code inputFrom} 이 있으면 그 예제의 것, 없으면 원본의 것을 그대로(봉인된 채) 옮긴다. */
    private DecisionExample copyOf(DecisionExample e, Long inputFrom) {
        DecisionExample copy = examples.save(DecisionExample.builder()
                .universeId(e.getUniverseId())
                .nodeType(e.getNodeType())
                .itemName(e.getItemName())
                .source(e.getSource())
                .status(e.getStatus())
                .answer(e.getAnswer())
                .referenceAnswer(e.getReferenceAnswer())
                .referenceBackend(e.getReferenceBackend())
                .memo(e.getMemo())
                .sourceWorkflowId(e.getSourceWorkflowId())
                .servedHeadId(e.getServedHeadId())
                .servedPick(e.getServedPick())
                .servedAt(e.getServedAt())
                .createdBy(e.getCreatedBy())
                .createdAt(e.getCreatedAt())
                .build());
        String sealed = textStoreService.read(TextStoreEntityType.DECISION_EXAMPLE,
                String.valueOf(inputFrom != null ? inputFrom : e.getId()), DecisionTrainingSetService.INPUT_FIELD);
        if (sealed != null) {
            textStoreService.write(TextStoreEntityType.DECISION_EXAMPLE, String.valueOf(copy.getId()),
                    DecisionTrainingSetService.INPUT_FIELD, sealed);
        }
        return copy;
    }

    private Map<String, String> openInputs(Collection<Long> ids) {
        Map<String, String> out = new HashMap<>();
        if (ids.isEmpty()) {
            return out;
        }
        textStoreService.readBatch(TextStoreEntityType.DECISION_EXAMPLE,
                ids.stream().map(String::valueOf).toList(), DecisionTrainingSetService.INPUT_FIELD)
                .forEach((id, stored) -> out.put(id, cipher.open(stored)));
        return out;
    }
}
