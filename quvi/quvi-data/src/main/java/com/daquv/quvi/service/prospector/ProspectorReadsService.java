package com.daquv.quvi.service.prospector;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

import com.daquv.quvi.dto.prospector.ProspectorReads.Item;
import com.daquv.quvi.dto.prospector.ProspectorReads.Page;
import com.daquv.quvi.dto.prospector.ProspectorReads.Record;
import com.daquv.quvi.dto.prospector.ProspectorReads.Result;
import com.daquv.quvi.dto.suggestion.Suggestion;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.suggestion.SuggestionStore;
import com.daquv.quvi.service.workflow.WorkflowService;
import com.daquv.quvi.util.PageBounds;

/** 한 Universe 에서 Prospector 가 turn 을 읽은 목록 — 실행 행과 그 행에 붙은 읽기 기록을 묶는다. */
@Service
public class ProspectorReadsService {

    // 결과·묻던 사람 거르기는 기록을 읽어야 가를 수 있어 기간 안의 최근 행을 이만큼 읽고 메모리에서 거른다.
    static final int SCAN_CAP = 10_000;
    private static final int MAX_SIZE = 200;

    private final WorkflowRepository workflowRepository;
    private final TextStoreService textStoreService;
    private final SuggestionStore suggestionStore;
    private final Clock clock;

    @Autowired
    public ProspectorReadsService(WorkflowRepository workflowRepository, TextStoreService textStoreService,
                                  SuggestionStore suggestionStore) {
        this(workflowRepository, textStoreService, suggestionStore, Clock.systemDefaultZone());
    }

    ProspectorReadsService(WorkflowRepository workflowRepository, TextStoreService textStoreService,
                           SuggestionStore suggestionStore, Clock clock) {
        this.workflowRepository = workflowRepository;
        this.textStoreService = textStoreService;
        this.suggestionStore = suggestionStore;
        this.clock = clock;
    }

    /**
     * @param result null 이면 전부
     * @param days   0 이하면 기간 없이
     * @param asker  묻던 사람 id 의 일부(대소문자 무시). null·빈 값이면 전부
     */
    public Page list(Long universeId, Result result, int days, String asker, int page, int size) {
        int pageSize = Math.max(1, Math.min(size, MAX_SIZE));
        int pageIndex = Math.max(0, page);
        LocalDateTime since = days > 0 ? LocalDateTime.now(clock).minusDays(days) : LocalDateTime.of(1970, 1, 1, 0, 0);
        // Detection 몫만 한 읽기는 Prospector 가 읽은 것이 아니다 — 이 목록은 Prospector 의 것이다. 상한 전에 조회에서 빼야 한다:
        // Detection 몫은 사람의 turn 마다 행을 남겨, 읽은 뒤에 거르면 그 행이 상한을 채워 Suggestion 몫의 읽기를 밀어낸다.
        List<Workflow> runs = new ArrayList<>(workflowRepository
                .findByUniverseIdAndWorkflowTypeAndWorkflowIdNotLikeAndWorkflowStartAfterOrderByWorkflowStartDesc(
                        universeId, WorkflowType.PROSPECTOR, ProspectorReadRecords.DETECTION_RUN_PREFIX + "%", since,
                        PageRequest.of(0, SCAN_CAP + 1)));
        boolean capped = runs.size() > SCAN_CAP;
        if (capped) runs = runs.subList(0, SCAN_CAP);

        Map<String, String> records = textStoreService.readBatch(TextStoreEntityType.WORKFLOW,
                runs.stream().map(Workflow::getWorkflowId).toList(), ProspectorReadRecords.READ_FIELD);
        String needle = asker == null || asker.isBlank() ? null : asker.trim().toLowerCase(Locale.ROOT);
        List<Item> matched = new ArrayList<>();
        long tokens = 0;
        for (Workflow run : runs) {
            Record r = recordOf(run, records.get(run.getWorkflowId()));
            if (result != null && r.result() != result) continue;
            if (needle != null && (run.getUserId() == null
                    || !run.getUserId().toLowerCase(Locale.ROOT).contains(needle))) continue;
            if (r.tokens() != null) tokens += r.tokens();
            matched.add(new Item(run.getWorkflowId(), ProspectorReadRecords.sourceOf(run.getWorkflowId()),
                    run.getWorkflowStart(), run.getUserId(), null, r.why() == null ? List.of() : r.why(), r.model(),
                    r.tokens(), r.suggestions(), r.result(), r.skip(), r.error()));
        }

        int from = Math.min(PageBounds.offset(pageIndex, pageSize), matched.size());
        List<Item> slice = matched.subList(from, Math.min(from + pageSize, matched.size()));
        Map<String, String> questions = textStoreService.readBatch(TextStoreEntityType.WORKFLOW,
                slice.stream().map(Item::sourceWorkflowId).toList(), WorkflowService.INPUT_QUESTION_FIELD);
        List<Item> items = slice.stream().map(i -> new Item(i.runId(), i.sourceWorkflowId(), i.readAt(), i.asker(),
                questions.get(i.sourceWorkflowId()), i.why(), i.model(), i.tokens(), i.suggestions(), i.result(),
                i.skip(), i.error())).toList();
        return new Page(matched.size(), tokens, capped, waiting(universeId), pageIndex, pageSize, items);
    }

    private int waiting(Long universeId) {
        return (int) suggestionStore.listPending(universeId).stream()
                .filter(s -> s.source() == Suggestion.Source.PROSPECTOR)
                .count();
    }

    // 기록이 생기기 전에 읽은 행과, 시작 기록이 생기기 전에 시작한 읽기는 상태만 있다. active 인 행은 아직 읽는 중이다 — 도중에
    // 멈춘 행은 다음 tick 이 실패로 끝낸다(다음 읽기).
    private static Record recordOf(Workflow run, String json) {
        Optional<Record> record = ProspectorReadRecords.parseRecord(run.getWorkflowId(), json);
        if (record.isPresent()) return record.get();
        Result result = run.getWorkflowStatus() == WorkflowStatus.error ? Result.FAILED
                : run.getWorkflowStatus() == WorkflowStatus.active ? Result.READING
                : Result.READ;
        return new Record(result, null, null, List.of(), null, null, null);
    }
}
