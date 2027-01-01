package com.daquv.quvi.service.report;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.springframework.stereotype.Service;

import com.daquv.quvi.config.PublicBaseUrl;
import com.daquv.quvi.dto.report.ReportSaveRequest;
import com.daquv.quvi.entity.Report;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.util.JsonMappers;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 에이전트가 작업 공간의 페이지를 보고서로 저장하는 길 — 화면이 초안을 저장하는 길({@link ReportService})과 같은 서버 경로를 쓴다.
 * 저장한 보고서는 저장한 사람의 개인이고, 그 Trigger 에 적어 둔 계정과 에이전트가 넘긴 계정에 더해 연다({@link ReportCrudService#shareToUsersAdding}).
 *
 * <p>에이전트가 덮어쓸 수 있는 것은 같은 Conversation Trigger 가 마지막으로 저장한 보고서뿐이다({@link ReportAgentMark}) — 사람이
 * 만든 보고서와 다른 Trigger 의 보고서에는 닿지 않는다.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class AgentReportService {

    /** 저장이 이보다 오래 걸리면 turn 을 붙잡지 않고 돌려준다 — 저장은 멈추지 않으므로 실패가 아니라 결과를 모르는 것이다. */
    static final long SAVE_TIMEOUT_SECONDS = 120;

    /** 기다림이 끝났지만 저장은 계속 돈다 — 보고서가 나중에 생길 수 있다. 그 보고서의 표시와 열기는 끝나는 대로 이 서비스가 마친다. */
    public static class SaveTimedOutException extends IllegalStateException {
        public SaveTimedOutException(Throwable cause) {
            super("the report save did not finish in " + SAVE_TIMEOUT_SECONDS + " seconds", cause);
        }
    }

    // 시험이 기다림을 줄이려고 바꾼다.
    long saveTimeoutMillis = TimeUnit.SECONDS.toMillis(SAVE_TIMEOUT_SECONDS);

    private final ReportService reportService;
    private final ReportCrudService crudService;
    private final ReportAgentMark agentMark;
    private final PublicBaseUrl publicBaseUrl;
    private final SettingService settingService;

    /**
     * @param sharedWith 저장 뒤 그 보고서가 열려 있는 지정 계정 — 이미 열려 있던 사람도 든다. Universe 전체에 열린 보고서면 비었다
     * @param shareFailed 보고서는 저장됐지만 계정에 여는 것이 실패했다
     */
    public record Saved(long reportId, String title, String url, boolean replaced, List<String> sharedWith, boolean shareFailed) {
    }

    /** 알림에 실을 수 있는 보고서 한 건 — 제목과 사람이 열 주소. */
    public record Shareable(long reportId, String title, String url) {
    }

    /** 사람이 열 주소 — 화면의 보고서 주소와 같다. 열려면 로그인해야 하고 열 수 있는지는 공유가 정한다. */
    public String urlOf(long reportId) {
        return publicBaseUrl.value() + "/report/" + reportId;
    }

    /**
     * 알림에 실을 보고서인지 보고 제목과 주소를 돌려준다 — 보내는 사람의 것이고, 이 Universe 의 것이고, 이 길이 저장한 것이어야 한다.
     * 에이전트가 열어 줄 수 있는 것은 자기가 저장한 보고서뿐이다. 사람이 만든 개인 보고서를 알림으로 내보내지 못하게.
     *
     * @throws BusinessException 어느 하나라도 아니다 — 알림은 아무에게도 나가지 않는다
     */
    public Shareable requireShareable(String userId, Long universeId, long reportId) {
        Report report = crudService.requireWritable(reportId, ReportActor.owner(userId));
        if (!Objects.equals(report.getUniverseId(), universeId)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "Report " + reportId + " belongs to another Universe.");
        }
        if (!agentMark.isMarked(reportId)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "Report " + reportId + " was not saved by OpenInCanvas save, so it cannot go in a notification.");
        }
        return new Shareable(reportId, report.getTitle(), urlOf(reportId));
    }

    /**
     * 초안({@link ReportService#draftOf} 의 결과)을 보고서로 저장하고 열 계정에 더한다. {@code replacePrevious} 이고 그 Trigger 가 앞서
     * 저장한 보고서가 아직 이 사람 것으로 있으면 새로 만들지 않고 그 보고서를 갱신한다.
     *
     * <p>열 계정은 그 Trigger 에 운영자가 적어 둔 것과 에이전트가 넘긴 것의 합이다 — 더할 뿐 이미 연 사람을 닫지 않는다. 에이전트가 넘긴
     * 계정이 이 Universe 의 것이 아니면 아무것도 저장하지 않는다. Trigger 에 적어 둔 계정이 그 뒤 떠났으면 건너뛴다.
     *
     * @param triggerId 이 turn 을 연 Conversation Trigger. null 이면 Trigger 가 아닌 turn 이라 덮어쓰지도, 운영자가 적은 계정에 열지도 않는다
     * @throws BusinessException {@code shareWith} 에 이 Universe 의 계정이 아닌 것이 있다
     */
    public Saved save(String userId, String triggerId, Map<String, Object> draft, boolean replacePrevious, List<String> shareWith) {
        Long universeId = settingService.universeIdOf(userId);
        Set<String> members = crudService.memberIds(universeId);
        List<String> asked = cleaned(shareWith);
        List<String> outside = asked.stream().filter(a -> !members.contains(a)).toList();
        if (!outside.isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "Not an account of this Universe: " + String.join(", ", outside)
                    + ". Nothing was saved.");
        }
        Long replaces = replacePrevious ? previousOf(userId, triggerId) : null;
        ReportSaveRequest request = requestOf(userId, draft);
        CompletableFuture<Map<String, Object>> pending = replaces == null
                ? reportService.saveWithBookmark(request, userId)
                : reportService.replaceWithBookmark(replaces, request, userId);
        Map<String, Object> result;
        try {
            result = await(pending);
        } catch (SaveTimedOutException e) {
            // 저장은 멈추지 않는다 — 늦게 끝난 보고서도 이 Trigger 의 것으로 표시하고 계정에 열어, 다음 덮어쓰기와 알림이 찾게 한다.
            pending.whenComplete((late, failure) -> {
                if (failure != null) {
                    log.warn("report save that outlived {} seconds failed: {}", SAVE_TIMEOUT_SECONDS, failure.toString());
                    return;
                }
                try {
                    Saved saved = finish(userId, triggerId, universeId, members, asked, replaces != null, late);
                    log.warn("report save outlived {} seconds and finished as report {} (workflow {})", SAVE_TIMEOUT_SECONDS,
                            saved.reportId(), late.get("workflowId"));
                } catch (RuntimeException ex) {
                    log.error("report save outlived {} seconds and its finishing steps failed", SAVE_TIMEOUT_SECONDS, ex);
                }
            });
            throw e;
        }
        return finish(userId, triggerId, universeId, members, asked, replaces != null, result);
    }

    private Saved finish(String userId, String triggerId, Long universeId, Set<String> members, List<String> asked,
                         boolean replaced, Map<String, Object> result) {
        long reportId = ((Number) result.get("reportId")).longValue();
        agentMark.mark(reportId, triggerId);
        List<String> sharedWith = List.of();
        boolean shareFailed = false;
        try {
            // Trigger 에 적힌 계정을 읽는 것도 여는 일의 일부다 — 읽지 못해도 저장된 보고서는 남고 결과가 그렇게 말한다.
            Set<String> accounts = new LinkedHashSet<>();
            accounts.addAll(asked);
            accounts.retainAll(members);
            accounts.remove(userId);
            if (!accounts.isEmpty()) {
                sharedWith = crudService.shareToUsersAdding(reportId, List.copyOf(accounts), ReportActor.owner(userId));
            }
        } catch (RuntimeException e) {
            // 보고서는 저장돼 소유자에게만 열려 있다 — 모델에는 shareFailed 만 가므로 원인은 여기서만 남는다.
            log.warn("report {} was saved but opening it to the accounts failed (trigger {})", reportId, triggerId, e);
            shareFailed = true;
        }
        return new Saved(reportId, String.valueOf(result.get("title")), urlOf(reportId), replaced, sharedWith, shareFailed);
    }

    private static List<String> cleaned(List<String> raw) {
        return raw == null ? List.of() : raw.stream().filter(Objects::nonNull).map(String::strip).filter(a -> !a.isEmpty()).distinct().toList();
    }

    // 그 Trigger 의 앞 보고서가 이 사람 것이 아니게 됐으면(소유가 바뀌었거나 볼 수 없다) 덮어쓰지 않고 새로 만든다.
    private Long previousOf(String userId, String triggerId) {
        Long previous = agentMark.latestOf(triggerId);
        if (previous == null) {
            return null;
        }
        try {
            crudService.requireWritable(previous, ReportActor.owner(userId));
            return previous;
        } catch (RuntimeException e) {
            log.warn("trigger {}'s previous report {} cannot be overwritten, so a new report is created: {}", triggerId, previous,
                    e.toString());
            return null;
        }
    }

    private ReportSaveRequest requestOf(String userId, Map<String, Object> draft) {
        ReportSaveRequest request = new ReportSaveRequest();
        request.setTitle(String.valueOf(draft.get("suggested_title")));
        Object viewDraftId = draft.get("view_draft_id");
        Map<String, Object> view = reportService.draftView(String.valueOf(viewDraftId), userId);
        request.setTemplateSource(String.valueOf(view.get("template_source")));
        if (draft.get("draft_id") != null) {
            request.setDraftId(String.valueOf(draft.get("draft_id")));
        }
        List<Map<String, Object>> datasets = new ArrayList<>();
        if (draft.get("datasets") instanceof List<?> list) {
            int n = 0;
            for (Object o : list) {
                n++;
                if (!(o instanceof Map<?, ?> d)) {
                    continue;
                }
                String question = d.get("user_question") == null ? "" : String.valueOf(d.get("user_question"));
                Map<String, Object> one = new LinkedHashMap<>();
                one.put("label", question.isBlank() ? "Dataset " + n : question);
                one.put("userQuestion", question);
                one.put("sqlQuery", d.get("sql_query"));
                one.put("columnMetadata", "");
                one.put("bookmarkId", null);
                one.put("sourceWorkflowId", null);
                one.put("sourceIndex", null);
                one.put("sourceSqlEdited", false);
                one.put("endpointId", d.get("endpoint_id"));
                one.put("sqlTemplate", null);
                one.put("parametersJson", null);
                datasets.add(one);
            }
        }
        if (!datasets.isEmpty()) {
            request.setUserQuestion((String) datasets.get(0).get("userQuestion"));
            request.setSqlQuery((String) datasets.get(0).get("sqlQuery"));
            try {
                request.setDatasetsJson(JsonMappers.DEFAULT.writeValueAsString(datasets));
            } catch (Exception e) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT, "could not read the report's data: " + e.getMessage());
            }
        }
        return request;
    }

    private Map<String, Object> await(CompletableFuture<Map<String, Object>> future) {
        try {
            return future.get(saveTimeoutMillis, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("the report save was interrupted", e);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            if (cause instanceof RuntimeException re) {
                throw re;
            }
            throw new IllegalStateException(cause.getMessage(), cause);
        } catch (TimeoutException e) {
            throw new SaveTimedOutException(e);
        }
    }
}
