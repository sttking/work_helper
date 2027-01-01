package com.daquv.quvi.service.workflow;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.TextStoreService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 하위 Workflow 의 {@code parent_workflow_id} 를 읽는다 — 목록이 하위를 부모 밑에 묶고, 상세가 부모와 하위를 잇는 근거다.
 *
 * <p>부모는 하위 행이 설 때 호출자가 알린 값으로 적힌다({@code WorkflowService}) — 여기는 쓰지 않는다. 호출자만 아는 값일 수
 * 있어 부모가 quvi-data 에 있는지는 보장되지 않는다: 읽는 쪽이 부모 행의 존재를 확인한다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WorkflowSpawnRecorder {

    private final WorkflowRepository workflowRepository;

    @Transactional(readOnly = true)
    public Optional<String> parentOf(String childWorkflowId) {
        if (blank(childWorkflowId)) {
            return Optional.empty();
        }
        return Optional.ofNullable(parentsOf(List.of(childWorkflowId)).get(childWorkflowId));
    }

    /** 부모가 적힌 workflowId 들의 {@code 자식 → 부모} — 목록이 이것을 최상위에서 뺀다. */
    @Transactional(readOnly = true)
    public Map<String, String> parentsOf(Collection<String> childWorkflowIds) {
        Map<String, String> result = new LinkedHashMap<>();
        for (List<String> chunk : chunks(childWorkflowIds)) {
            for (Object[] row : workflowRepository.findParentIdsOf(chunk)) {
                result.put((String) row[0], (String) row[1]);
            }
        }
        return result;
    }

    /** 부모들이 띄운 하위 workflowId — 부모별로 묶어 돌려준다. 순서는 정하지 않는다(읽는 쪽이 시작 시각으로 정렬). */
    @Transactional(readOnly = true)
    public Map<String, List<String>> childrenOf(Collection<String> parentWorkflowIds) {
        Map<String, List<String>> result = new LinkedHashMap<>();
        for (List<String> chunk : chunks(parentWorkflowIds)) {
            for (Object[] row : workflowRepository.findChildIdsOf(chunk)) {
                result.computeIfAbsent((String) row[0], k -> new ArrayList<>()).add((String) row[1]);
            }
        }
        return result;
    }

    // IN 목록 길이 한도가 DBMS 마다 다르다(Oracle 1000) — 한 번에 이 크기만 묻는다.
    private static List<List<String>> chunks(Collection<String> ids) {
        List<String> all = ids.stream().filter(id -> !blank(id)).distinct().toList();
        List<List<String>> chunks = new ArrayList<>();
        for (int i = 0; i < all.size(); i += TextStoreService.IN_CHUNK) {
            chunks.add(all.subList(i, Math.min(i + TextStoreService.IN_CHUNK, all.size())));
        }
        return chunks;
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
