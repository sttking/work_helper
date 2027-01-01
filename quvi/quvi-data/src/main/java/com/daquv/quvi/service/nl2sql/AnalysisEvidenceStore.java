package com.daquv.quvi.service.nl2sql;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quvi.entity.AnalysisEvidenceTag;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.AnalysisEvidenceTagRepository;
import com.daquv.quvi.service.TextStoreService;

import lombok.RequiredArgsConstructor;

/**
 * turn 의 분석 근거 기록({@value AnalysisEvidenceRecorder#FIELD}, text_store)과 그 tag(turn·tag 마다 한 행)를 함께 적고
 * 지우는 곳. 거르는 쪽은 tag 행에 값 하나의 일치로 건다 — text_store 의 조각을 읽지 않는다.
 */
@Service
@RequiredArgsConstructor
public class AnalysisEvidenceStore {

    private final TextStoreService textStoreService;
    private final AnalysisEvidenceTagRepository tagRepository;

    // 한 transaction 으로 — 따로 적으면 tag 만 실패한 turn 이 tag 로 거르는 모아 보기에서 빠지거나, 다시 적은 turn 에
    // 옛 tag 가 남는다.
    @Transactional
    public void write(String workflowId, String record, Set<String> tags) {
        textStoreService.write(TextStoreEntityType.WORKFLOW, workflowId, AnalysisEvidenceRecorder.FIELD, record);
        tagRepository.deleteByWorkflowId(workflowId);
        tagRepository.saveAll(tags.stream()
                .map(tag -> AnalysisEvidenceTag.builder().workflowId(workflowId).tag(tag).build())
                .toList());
    }

    /**
     * tag 가 아직 없는 turn 에만 적는다 — 이미 있으면 그 turn 은 새 기록이 다시 적은 것이라 넘겨받은 tag 가 더 옛것이다.
     * 적은 turn 수를 돌려준다.
     */
    @Transactional
    public int restoreTags(Map<String, ? extends Collection<String>> tagsByWorkflowId) {
        if (tagsByWorkflowId.isEmpty()) {
            return 0;
        }
        Set<String> tagged = new HashSet<>(tagRepository.findTaggedWorkflowIds(tagsByWorkflowId.keySet()));
        int restored = 0;
        for (Map.Entry<String, ? extends Collection<String>> e : tagsByWorkflowId.entrySet()) {
            if (tagged.contains(e.getKey()) || e.getValue().isEmpty()) {
                continue;
            }
            tagRepository.saveAll(e.getValue().stream()
                    .distinct()
                    .map(tag -> AnalysisEvidenceTag.builder().workflowId(e.getKey()).tag(tag).build())
                    .toList());
            restored++;
        }
        return restored;
    }

    @Transactional(readOnly = true)
    public List<String> tags(String workflowId) {
        return tagRepository.findTags(workflowId);
    }

    /** turn 의 text_store 는 지우지 않는다 — 그 turn 의 다른 칸과 함께 지우는 쪽이 지운다. */
    @Transactional
    public void deleteTags(String workflowId) {
        tagRepository.deleteByWorkflowId(workflowId);
    }
}
