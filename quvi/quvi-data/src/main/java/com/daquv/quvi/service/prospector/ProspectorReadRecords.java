package com.daquv.quvi.service.prospector;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Service;

import com.fasterxml.jackson.core.JsonProcessingException;

import com.daquv.quvi.dto.prospector.ProspectorReads.Record;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.util.InListChunks;
import com.daquv.quvi.util.JsonMappers;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/** turn 읽기의 실행 행 이름과, 그 행에 남은 읽기 기록(Prospector 가 남긴 것과 Detection 몫)을 읽는다. */
@Slf4j
@Service
@RequiredArgsConstructor
public class ProspectorReadRecords {

    private static final String RUN_PREFIX = "prospector-";
    /** Detection 몫만 한 읽기의 실행 행 — Prospector 가 그 turn 을 나중에 읽는 길을 막지 않으려 행을 따로 둔다. */
    // 값은 고객사에 쌓인 실행 행 id 의 머리라 바꾸지 않는다 — 바꾸면 이미 읽은 turn 을 다시 읽는다.
    public static final String DETECTION_RUN_PREFIX = "audit-";
    /** 실행 행(text_store WORKFLOW)에 붙는 읽기 기록 — {@link Record} JSON. */
    public static final String READ_FIELD = "prospectorRead";

    private final WorkflowRepository workflowRepository;
    private final TextStoreService textStoreService;

    /** turn 하나에 실행 하나 — 이 id 의 행이 곧 "읽었다" 이다. */
    public static String runId(String sourceWorkflowId) {
        return RUN_PREFIX + sourceWorkflowId;
    }

    public static String detectionRunId(String sourceWorkflowId) {
        return DETECTION_RUN_PREFIX + sourceWorkflowId;
    }

    public static String sourceOf(String runId) {
        if (runId.startsWith(DETECTION_RUN_PREFIX)) return runId.substring(DETECTION_RUN_PREFIX.length());
        return runId.startsWith(RUN_PREFIX) ? runId.substring(RUN_PREFIX.length()) : runId;
    }

    /** Prospector 로 읽은 행이 아니라 Detection 몫만 한 행인가. */
    public static boolean isDetectionOnly(String runId) {
        return runId.startsWith(DETECTION_RUN_PREFIX);
    }

    /**
     * 이 중 이미 Detection 몫을 읽은 turn — 그 읽기 기록이 남은 행(Detection 몫만 한 행이든, Prospector 로 읽으면서 Detection 몫을 겸한
     * 행이든)이 있다.
     * 행만 보고 세지 않는다: 행은 모델 루프 전에 서고 Detection 몫의 기록은 끝에 남으므로, 중간에 끊긴 읽기는 그 몫이 없는 행으로
     * 남는다 — 그 turn 은 다시 읽고 Scope 탭은 '대기' 로 센다.
     */
    public Set<String> detectionDone(Collection<String> turnIds) {
        Set<String> out = new HashSet<>();
        for (String runId : detectionRecords(turnIds).keySet()) out.add(sourceOf(runId));
        return out;
    }

    /** 이 turn 들의 Detection 몫 읽기 기록, 실행 행 id 로 — {@link #detectionDone} 이 읽은 것으로 세는 그 기록이다. */
    public Map<String, Record> detectionRecords(Collection<String> turnIds) {
        if (turnIds.isEmpty()) return Map.of();
        List<String> runIds = new ArrayList<>(turnIds.size() * 2);
        for (String id : turnIds) {
            runIds.add(detectionRunId(id));
            runIds.add(runId(id));
        }
        List<Workflow> rows = InListChunks.query(runIds, workflowRepository::findAllById);
        Map<String, String> records = textStoreService.readBatch(TextStoreEntityType.WORKFLOW,
                rows.stream().map(Workflow::getWorkflowId).toList(), READ_FIELD);
        Map<String, Record> out = new HashMap<>();
        for (Workflow w : rows) {
            String json = records.get(w.getWorkflowId());
            // 풀지 못한 기록은 읽은 것으로 세지 않는다 — 다시 읽는 쪽이 안전하다.
            parseRecord(w.getWorkflowId(), json).filter(r -> Boolean.TRUE.equals(r.audit()))
                    .ifPresent(r -> out.put(w.getWorkflowId(), r));
        }
        return out;
    }

    /** 기록이 없거나 비었으면 비어 돌아온다. 풀지 못한 기록도 비어 돌아오되 그 실행 행 id 와 함께 WARN 을 남긴다. */
    static Optional<Record> parseRecord(String runId, String json) {
        if (json == null || json.isBlank()) return Optional.empty();
        try {
            return Optional.of(JsonMappers.DEFAULT.readValue(json, Record.class));
        } catch (JsonProcessingException e) {
            log.warn("[prospector] 읽기 기록을 풀지 못했다 — runId: {}: {}", runId, e.getMessage());
            return Optional.empty();
        }
    }
}
