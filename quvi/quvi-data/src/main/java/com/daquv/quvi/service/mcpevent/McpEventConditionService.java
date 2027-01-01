package com.daquv.quvi.service.mcpevent;

import com.daquv.quvi.dto.mcpevent.McpEventCondition;
import com.daquv.quvi.dto.mcpevent.McpEventConditionRequest;
import com.daquv.quvi.dto.mcpevent.McpEventEntry;
import com.daquv.quvi.dto.mcpevent.McpEventEntry.Revision;
import com.daquv.quvi.dto.mcpevent.McpEventSubscription;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.universe.UniverseSourceViewService;
import com.daquv.quvi.dto.universe.UniverseSourceDto;
import com.daquv.quvi.service.report.ReportRefreshSchedule;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SqlReadOnlyGuard;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * 운영자가 자기가 선 Universe 의 event 조건을 요청하고 승인하고, 구독을 보고 끊는다. 운영자인가는 호출자가 가린다 — 여기는 범위
 * (Universe)와 값, 그리고 승인의 규칙을 본다.
 *
 * <p>정의(SQL 포함)는 요청으로만 바뀐다 — 등록·수정·삭제 요청을 요청자가 아닌 운영자가 승인해야 쓰인다(MCP Server Version 과 같은 모양).
 * 조건 하나에 대기 요청은 하나다. 승인을 끈 배포({@code quvi.mcp-event.approval-required=false})에서는 요청이 그 자리에서 요청자
 * 이름으로 승인된다 — 이력은 같은 모양이다. 켬/끔은 승인 밖이라 바로 반영되지만, 승인된 정의가 없으면 켤 수 없다.
 */
@Service
public class McpEventConditionService {

    static final Pattern NAME = Pattern.compile("[a-z0-9._]{1,64}");

    private static final ObjectMapper MAPPER = JsonMappers.DATE_AS_STRING;

    private final McpEventStore store;
    private final SettingService settingService;
    private final DbSourceService dbConnectionService;
    private final UniverseSourceViewService sourceViewService;
    private final McpEventEvaluator evaluator;
    private final PhysicalSqlGateway sqlGateway;
    private final McpEventDispatcher dispatcher;
    private final McpEventStreams streams;
    private final List<McpEventDelivery> deliveries;
    private final boolean approvalRequired;
    private final boolean clientWebhook;

    public McpEventConditionService(McpEventStore store, SettingService settingService,
                                    DbSourceService dbConnectionService, UniverseSourceViewService sourceViewService,
                                    McpEventEvaluator evaluator, PhysicalSqlGateway sqlGateway,
                                    McpEventDispatcher dispatcher, McpEventStreams streams,
                                    List<McpEventDelivery> deliveries,
                                    @Value("${quvi.mcp-event.approval-required:true}") boolean approvalRequired,
                                    @Value("${" + McpEventClientWebhook.PROPERTY_ENABLED + ":false}") boolean clientWebhook) {
        this.store = store;
        this.settingService = settingService;
        this.dbConnectionService = dbConnectionService;
        this.sourceViewService = sourceViewService;
        this.evaluator = evaluator;
        this.sqlGateway = sqlGateway;
        this.dispatcher = dispatcher;
        this.streams = streams;
        this.deliveries = deliveries;
        this.approvalRequired = approvalRequired;
        this.clientWebhook = clientWebhook;
    }

    /**
     * 조건마다 지금 쓰는 정의, 대기 요청, 구독 수와 가장 최근 확인(실패면 그 사유). 고를 수 있는 DB Source(그 Universe 의 binding)와
     * 그 Universe 의 기본 자리도 함께 — 화면이 고르기 칸을 채우고 저장된 자리를 이름으로 보인다.
     */
    public ObjectNode list(String userId) {
        Long universeId = universeOf(userId);
        List<McpEventSubscription> subs = store.subscriptions(universeId);
        ArrayNode rows = MAPPER.createArrayNode();
        for (McpEventEntry e : store.entries(universeId)) {
            Revision pending = pendingOf(e);
            McpEventCondition shown = e.getActive() != null ? e.getActive()
                    : pending != null ? pending.getDefinition() : latestDefinition(e);
            ObjectNode row = shown == null ? MAPPER.createObjectNode() : MAPPER.valueToTree(shown);
            row.put("id", e.getId());
            row.put("name", e.getName());
            row.put("enabled", e.isEnabled());
            putInstant(row, "updatedAt", e.getUpdatedAt());
            row.put("state", e.getActive() != null ? "ACTIVE"
                    : pending != null ? "PENDING_REGISTRATION" : "REJECTED_REGISTRATION");
            if (pending != null) {
                ObjectNode p = row.putObject("pending");
                p.put("revision", pending.getRevision());
                p.put("kind", pending.getKind().name());
                p.put("requestedBy", pending.getRequestedBy());
                putInstant(p, "requestedAt", pending.getRequestedAt());
                p.put("memo", pending.getMemo());
                p.put("mine", userId.equals(pending.getRequestedBy()));
                p.set("definition", MAPPER.valueToTree(pending.getDefinition()));
            }
            List<McpEventSubscription> mine = subs.stream()
                    .filter(s -> e.getId().equals(s.getConditionId()) && s.getCutAt() == null).toList();
            row.put("subscriptions", mine.size());
            mine.stream().filter(s -> s.getLastCheckAt() != null)
                    .max((a, b) -> a.getLastCheckAt().compareTo(b.getLastCheckAt()))
                    .ifPresent(latest -> {
                        row.put("lastCheckAt", latest.getLastCheckAt().toString());
                        if (latest.getLastCheckError() != null) row.put("lastCheckError", latest.getLastCheckError());
                    });
            rows.add(row);
        }
        ObjectNode out = MAPPER.createObjectNode();
        out.put("approvalRequired", approvalRequired);
        out.set("conditions", rows);
        ArrayNode sources = out.putArray("sources");
        for (UniverseSourceDto source : sourceViewService.dbSourcesOf(universeId)) {
            ObjectNode src = sources.addObject();
            src.put("universeSourceId", source.getUniverseSourceId());
            src.put("label", source.getLabel());
            src.put("active", source.isActive());
        }
        Long defaultSource = null;
        try {
            defaultSource = dbConnectionService.defaultBindingIdForTurn(userId);
        } catch (RuntimeException e) {
            // 기본 자리를 못 풀면 화면이 첫 소스를 고른다 — 저장은 그때 그 값으로 검사된다.
        }
        if (defaultSource == null) out.putNull("defaultSourceId");
        else out.put("defaultSourceId", defaultSource);
        return out;
    }

    /** 이력 — 최근 것부터. */
    public List<Revision> revisions(String id, String userId) {
        McpEventEntry e = entryOf(universeOf(userId), id);
        List<Revision> out = new ArrayList<>(e.getRevisions());
        out.sort((a, b) -> Integer.compare(b.getRevision(), a.getRevision()));
        return out;
    }

    /** 등록 요청 — 이름은 이때 정해지고 바뀌지 않는다. */
    public ObjectNode requestRegister(McpEventConditionRequest request, String userId) {
        Long universeId = universeOf(userId);
        McpEventCondition definition = definitionOf(request, userId);
        String[] id = new String[1];
        int[] revision = new int[1];
        store.changeEntries(universeId, list -> {
            if (list.stream().anyMatch(x -> x.getName().equals(definition.getName()))) {
                throw invalid("an event named " + definition.getName() + " already exists");
            }
            McpEventEntry e = new McpEventEntry();
            e.setId(UUID.randomUUID().toString());
            e.setName(definition.getName());
            e.setEnabled(false);
            e.setUpdatedAt(Instant.now());
            e.setUpdatedBy(userId);
            e.getRevisions().add(revision(1, McpEventEntry.Kind.REGISTER, definition, request.memo(), userId));
            list.add(e);
            id[0] = e.getId();
            revision[0] = 1;
        });
        return afterRequest(universeId, id[0], revision[0], userId);
    }

    public ObjectNode requestUpdate(String id, McpEventConditionRequest request, String userId) {
        Long universeId = universeOf(userId);
        McpEventCondition definition = definitionOf(request, userId);
        int[] revision = new int[1];
        store.changeEntries(universeId, list -> {
            McpEventEntry e = find(list, id);
            // 이름은 구독이 걸린 열쇠다 — 바꾸면 구독이 끊긴다.
            if (!e.getName().equals(definition.getName())) throw invalid("the event name cannot change after it is requested");
            refuseIfPending(e);
            definition.setEnabled(e.isEnabled());
            revision[0] = nextRevision(e);
            e.getRevisions().add(revision(revision[0], McpEventEntry.Kind.UPDATE, definition, request.memo(), userId));
        });
        return afterRequest(universeId, id, revision[0], userId);
    }

    /** 삭제 요청 — 한 번도 승인된 적 없는 조건은 쓰인 적이 없으니 바로 지운다. */
    public ObjectNode requestDelete(String id, String memo, String userId) {
        Long universeId = universeOf(userId);
        int[] revision = {0};
        store.changeEntries(universeId, list -> {
            McpEventEntry e = find(list, id);
            if (e.getActive() == null) {
                list.remove(e);
                return;
            }
            refuseIfPending(e);
            revision[0] = nextRevision(e);
            e.getRevisions().add(revision(revision[0], McpEventEntry.Kind.DELETE, e.getActive(), memo, userId));
        });
        if (revision[0] == 0) {
            ObjectNode out = MAPPER.createObjectNode();
            out.put("deleted", true);
            return out;
        }
        return afterRequest(universeId, id, revision[0], userId);
    }

    /**
     * 대기 요청을 승인한다 — 승인이 켜져 있으면 요청자 자신은 못 한다(거두기는 반려로 한다). 등록·수정은 그 정의가 쓰이고, 삭제는
     * 조건과 그 구독이 끝난다.
     */
    public ObjectNode approve(String id, int revisionNo, String userId) {
        Long universeId = universeOf(userId);
        McpEventEntry[] deleted = new McpEventEntry[1];
        McpEventCondition[] change = new McpEventCondition[2];
        store.changeEntries(universeId, list -> {
            McpEventEntry e = find(list, id);
            Revision r = pendingRevision(e, revisionNo);
            if (approvalRequired && userId.equals(r.getRequestedBy())) {
                throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED,
                        "a request is approved by an operator other than its requester");
            }
            Instant now = Instant.now();
            e.getRevisions().stream().filter(x -> x.getStatus() == McpEventEntry.Status.ACTIVE)
                    .forEach(x -> x.setStatus(McpEventEntry.Status.SUPERSEDED));
            r.setStatus(McpEventEntry.Status.ACTIVE);
            r.setDecidedBy(userId);
            r.setDecidedAt(now);
            r.setDecisionNote(approvalRequired ? "requested by " + r.getRequestedBy() + ", approved by " + userId : null);
            e.setUpdatedAt(now);
            e.setUpdatedBy(userId);
            if (r.getKind() == McpEventEntry.Kind.DELETE) {
                list.remove(e);
                deleted[0] = e;
                return;
            }
            boolean first = e.getActive() == null;
            McpEventCondition definition = JsonMappers.DATE_AS_STRING.convertValue(r.getDefinition(), McpEventCondition.class);
            change[0] = e.getActive();
            change[1] = definition;
            e.setActive(definition);
            if (!first && !McpEventJudge.sharesMemory(change[0], definition)) markMemoryStale(universeId, id);
            // 첫 등록은 요청에 적힌 켬/끔으로 선다. 그 뒤의 켬/끔은 승인 밖이다.
            if (first) e.setEnabled(definition.isEnabled());
        });
        if (deleted[0] != null) {
            for (McpEventSubscription s : store.subscriptions(universeId)) {
                if (id.equals(s.getConditionId())) dispatcher.end(s, McpEventException.NOT_FOUND, "The event was removed");
            }
            ObjectNode out = MAPPER.createObjectNode();
            out.put("deleted", true);
            return out;
        }
        if (change[0] != null) endMisfits(universeId, id, change[1]);
        return rowOf(universeId, id, userId);
    }

    // 정의를 바꾸는 changeEntries 안에서 부른다 — 정의가 먼저 저장되면 그 사이의 확인이 새 정의를 옛 기억과 비교해 모든 지금 행을 새
    // 행으로 알린다.
    private void markMemoryStale(Long universeId, String id) {
        for (McpEventSubscription s : store.subscriptions(universeId)) {
            if (id.equals(s.getConditionId())) store.change(universeId, s.getId(), x -> x.setRebaseline(true));
        }
    }

    /**
     * 승인된 고침의 인자 목록에 맞지 않는 구독을 끝낸다. 구독은 옛 인자 목록으로 검사된 인자를 들고 있다 — 두면 새 필수 인자 앞에서
     * 매 확인이 영영 실패한다(수신자 구독은 만료되지 않는다).
     */
    private void endMisfits(Long universeId, String id, McpEventCondition after) {
        for (McpEventSubscription s : store.subscriptions(universeId)) {
            if (!id.equals(s.getConditionId())) continue;
            try {
                McpEventSubscriptions.normalized(after, MAPPER.valueToTree(s.getArguments()));
            } catch (RuntimeException misfit) {
                dispatcher.end(s, McpEventException.INVALID_PARAMS,
                        "The event's arguments changed — subscribe again: " + misfit.getMessage());
            }
        }
    }

    /** 대기 요청을 반려한다 — 요청자 자신도 할 수 있다(거두기). */
    public ObjectNode reject(String id, int revisionNo, String note, String userId) {
        Long universeId = universeOf(userId);
        store.changeEntries(universeId, list -> {
            McpEventEntry e = find(list, id);
            Revision r = pendingRevision(e, revisionNo);
            r.setStatus(McpEventEntry.Status.REJECTED);
            r.setDecidedBy(userId);
            r.setDecidedAt(Instant.now());
            r.setDecisionNote(note == null || note.isBlank() ? null : note.strip());
        });
        return rowOf(universeId, id, userId);
    }

    /** 켬/끔 — 승인 밖이라 바로 반영된다. 승인된 정의가 없으면 켤 수 없다. */
    public ObjectNode setEnabled(String id, boolean enabled, String userId) {
        Long universeId = universeOf(userId);
        store.changeEntries(universeId, list -> {
            McpEventEntry e = find(list, id);
            if (enabled && e.getActive() == null) throw invalid("a condition is turned on after its registration is approved");
            e.setEnabled(enabled);
            e.setUpdatedAt(Instant.now());
            e.setUpdatedBy(userId);
        });
        return rowOf(universeId, id, userId);
    }

    private ObjectNode afterRequest(Long universeId, String id, int revision, String userId) {
        if (!approvalRequired) {
            return approve(id, revision, userId);
        }
        return rowOf(universeId, id, userId);
    }

    private ObjectNode rowOf(Long universeId, String id, String userId) {
        for (var row : list(userId).path("conditions")) {
            if (id.equals(row.path("id").asText())) return (ObjectNode) row;
        }
        ObjectNode out = MAPPER.createObjectNode();
        out.put("deleted", true);
        return out;
    }

    /**
     * 요청의 정의 — 검사하고 DB Source 자리를 정한다. 고르면 그 Universe 의 것이어야 하고, 비면 Universe 가 든 DB Source 가 하나일
     * 때만 그것, 아니면 요청을 거절한다. 기본 자리는 박지 않는다: 저장 전에 거기서 돈 적이 없다.
     */
    private McpEventCondition definitionOf(McpEventConditionRequest request, String userId) {
        McpEventCondition definition = validated(request);
        Long source;
        try {
            source = dbConnectionService.savedCoordinateForTurn(userId, request.universeSourceId());
        } catch (BusinessException e) {
            throw invalid("the DB Source must be one of this Universe's");
        }
        // 빈 자리로 받아 두면 승인되고 켜진 뒤 확인마다 거절된다 — 알림이 말없이 비는 설정을 요청 때 막는다.
        if (source == null) {
            throw invalid("choose the DB Source — this Universe does not hold exactly one");
        }
        definition.setUniverseSourceId(source);
        refuseUnlessReadOnly(definition, userId);
        return definition;
    }

    // 첫 낱말만 보는 검사는 WITH … DELETE 나 SELECT … INTO 를 지나보내고, 그 조건은 승인된 뒤 확인마다 실행 관문에서 거절된다.
    // 그래서 실행 때와 같은 읽기 전용·단일 문장 판정을 그 DB Source 의 방언으로 요청 때 한 번 돌린다.
    private void refuseUnlessReadOnly(McpEventCondition definition, String userId) {
        DbSource connection;
        try {
            connection = dbConnectionService.dbSourceForTurn(userId, definition.getUniverseSourceId()).orElse(null);
        } catch (BusinessException e) {
            connection = null;
        }
        // why: 판정을 못 하는 것(꺼진 DB Source, 분석기 없음)은 문장 탓이 아니다 — 거절은 문장이 거부된 때만.
        if (connection == null) return;
        SqlReadOnlyGuard.Verdict verdict = sqlGateway.verdictFor(McpEventSql.bind(definition.getSql(),
                definition.getParameters(), standIns(definition.getParameters())), connection);
        if (!verdict.passed() && verdict.analyzable()) {
            throw invalid("the condition SQL must be one read-only SELECT statement: " + verdict.reason());
        }
    }

    // 판정은 문장의 모양만 본다 — 자리마다 그 type 에 맞는 아무 값이면 된다.
    private static Map<String, Object> standIns(List<McpEventCondition.Parameter> parameters) {
        Map<String, Object> out = new HashMap<>();
        for (McpEventCondition.Parameter p : parameters) {
            out.put(p.getName(), switch (p.getType() == null ? McpEventCondition.ParameterType.TEXT : p.getType()) {
                case NUMBER -> "0";
                case DATE -> "2000-01-01";
                default -> "x";
            });
        }
        return out;
    }

    private static Revision revision(int no, McpEventEntry.Kind kind, McpEventCondition definition, String memo,
                                     String userId) {
        Revision r = new Revision();
        r.setRevision(no);
        r.setKind(kind);
        r.setStatus(McpEventEntry.Status.PENDING);
        r.setDefinition(definition);
        r.setMemo(memo == null || memo.isBlank() ? null : memo.strip());
        r.setRequestedBy(userId);
        r.setRequestedAt(Instant.now());
        return r;
    }

    private static McpEventEntry find(List<McpEventEntry> list, String id) {
        return list.stream().filter(x -> x.getId().equals(id)).findFirst()
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
    }

    private McpEventEntry entryOf(Long universeId, String id) {
        return find(store.entries(universeId), id);
    }

    private static Revision pendingOf(McpEventEntry e) {
        return e.getRevisions().stream().filter(r -> r.getStatus() == McpEventEntry.Status.PENDING).findFirst().orElse(null);
    }

    private static McpEventCondition latestDefinition(McpEventEntry e) {
        return e.getRevisions().stream().max((a, b) -> Integer.compare(a.getRevision(), b.getRevision()))
                .map(Revision::getDefinition).orElse(null);
    }

    private static Revision pendingRevision(McpEventEntry e, int revisionNo) {
        return e.getRevisions().stream()
                .filter(r -> r.getRevision() == revisionNo && r.getStatus() == McpEventEntry.Status.PENDING).findFirst()
                .orElseThrow(() -> invalid("no pending request " + revisionNo + " on this condition"));
    }

    private static void refuseIfPending(McpEventEntry e) {
        if (pendingOf(e) != null) throw invalid("this condition already has a pending request — approve or reject it first");
    }

    private static int nextRevision(McpEventEntry e) {
        return e.getRevisions().stream().mapToInt(Revision::getRevision).max().orElse(0) + 1;
    }

    /** 저장하지 않고 — SQL 의 자리 이름, client 가 볼 {@code events/list} 의 모습, 저장하면 거절될 사유. */
    public ObjectNode preview(McpEventConditionRequest request) {
        ObjectNode out = MAPPER.createObjectNode();
        ArrayNode names = out.putArray("parameters");
        McpEventSql.bindNames(request == null ? null : request.sql()).forEach(names::add);
        McpEventCondition draft = lenient(request);
        out.set("descriptor", McpEventCatalog.descriptorOf(draft, clientWebhook));
        try {
            validated(request);
        } catch (BusinessException e) {
            out.put("problem", e.getMessage());
        }
        return out;
    }

    /**
     * 부르는 운영자의 신원으로 한 번 돌린다 — 행 수와 열 이름만 돌려준다(행은 싣지 않는다).
     */
    public ObjectNode test(McpEventConditionRequest request, String userId) {
        Long universeId = universeOf(userId);
        if (request == null || request.sql() == null || !McpEventSql.isSingleSelect(request.sql())) {
            throw invalid("the condition SQL must be one SELECT statement");
        }
        McpEventCondition draft = lenient(request);
        String sql;
        try {
            sql = McpEventSql.bind(draft.getSql(), draft.getParameters(), request.arguments());
        } catch (IllegalArgumentException e) {
            throw invalid(e.getMessage());
        }
        long started = System.nanoTime();
        McpEventJudge.Outcome outcome;
        try {
            outcome = evaluator.run(userId, request.universeSourceId(), sql, null, "mcp-event-test");
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            String refusal = McpEventDispatcher.refusalOf(e);
            if (refusal != null) throw invalid(refusal);
            // 연결·pool·federation·driver 의 원문은 운영자가 고칠 단서가 아니다 — 5xx 로 올려 정해진 문구와 오류 ID 만 나가고, 원문은 그
            // ID 를 단 오류 로그에 남게 한다.
            throw new BusinessException(ExceptionMessage.INTERNAL_ERROR,
                    "event 조건 시험 실행 실패 - universeId=" + universeId, e);
        }
        ObjectNode out = MAPPER.createObjectNode();
        out.put("rowCount", outcome.rows().size());
        out.put("truncated", outcome.truncated());
        ArrayNode columns = out.putArray("columns");
        outcome.columns().forEach(columns::add);
        out.put("elapsedMs", (System.nanoTime() - started) / 1_000_000);
        return out;
    }

    /** 이 Universe 의 구독 — 비밀은 싣지 않는다. */
    public ArrayNode subscriptions(String userId) {
        Long universeId = universeOf(userId);
        Map<String, McpEventCondition> byId = new HashMap<>();
        store.conditions(universeId).forEach(c -> byId.put(c.getId(), c));
        ArrayNode out = MAPPER.createArrayNode();
        for (McpEventSubscription s : store.subscriptions(universeId)) {
            if (s.getCutAt() != null) continue;
            ObjectNode row = MAPPER.createObjectNode();
            row.put("id", s.getId());
            row.put("eventName", s.getEventName());
            row.set("arguments", MAPPER.valueToTree(s.getArguments()));
            row.put("userId", s.getUserId());
            row.put("mode", s.getMode() == null ? null : s.getMode().name());
            row.put("url", s.getUrl());
            row.put("recipient", s.getRecipient());
            McpEventCondition c = byId.get(s.getConditionId());
            row.put("conditionEnabled", c != null && c.isEnabled());
            putInstant(row, "createdAt", s.getCreatedAt());
            putInstant(row, "expiresAt", s.getExpiresAt());
            putInstant(row, "lastCheckAt", s.getLastCheckAt());
            row.put("lastCheckError", s.getLastCheckError());
            putInstant(row, "lastDeliveryAt", s.getLastDeliveryAt());
            row.put("lastDeliveryResult", s.getLastDeliveryResult());
            row.put("lastDeliveryDetail", s.getLastDeliveryDetail());
            putInstant(row, "deliveryFailedSince", s.getDeliveryFailedSince());
            // 스트림은 보낸 것을 구독 칸에 적지 않는다(스트림마다 쓰기가 늘고 instance 마다 따로 보낸다) — push 의 마지막 알림은 쌓은 시각으로 본다.
            List<McpEventSubscription.Occurrence> kept = s.getEvents();
            putInstant(row, "lastNotifiedAt", kept == null || kept.isEmpty() ? null : kept.get(kept.size() - 1).getTimestamp());
            row.put("pending", Math.max(0, s.getLastSeq() - s.getDeliveredSeq()));
            out.add(row);
        }
        return out;
    }

    /**
     * 구독을 끊는다 — 확인을 멈추고, 열린 스트림과 webhook 에 끝났음을 알린다. 표시는 남겨 그 구독의 다음 요청이 거절을 한 번 받게
     * 한다(조용히 다시 만들어지지 않게).
     */
    public void cut(String id, String userId) {
        Long universeId = universeOf(userId);
        McpEventSubscription s = store.subscription(universeId, id).filter(x -> x.getCutAt() == null)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        store.change(universeId, id, x -> {
            x.setCutAt(Instant.now());
            x.setCutBy(userId);
        });
        String message = "An operator ended this subscription";
        streams.terminate(id, McpEventException.FORBIDDEN, message);
        deliveries.stream().filter(d -> d.handles(s)).findFirst()
                .ifPresent(d -> d.terminated(s, McpEventException.FORBIDDEN, message));
    }

    private Long universeOf(String userId) {
        Long universeId = settingService.universeIdOf(userId);
        if (universeId == null) throw new BusinessException(ExceptionMessage.NOT_FOUND);
        return universeId;
    }

    /** 틀린 설정은 저장에서 막는다 — 확인 때에야 알면 그 사이 알림이 조용히 빈다. */
    static McpEventCondition validated(McpEventConditionRequest r) {
        if (r == null) throw invalid("a condition is required");
        String name = r.name() == null ? "" : r.name().trim();
        if (!NAME.matcher(name).matches()) {
            throw invalid("the event name uses only a-z, 0-9, '.' and '_' (at most 64)");
        }
        if (r.description() == null || r.description().isBlank()) throw invalid("a description is required");
        if (r.sql() == null || !McpEventSql.isSingleSelect(r.sql())) {
            throw invalid("the condition SQL must be one SELECT statement");
        }
        McpEventCondition c = lenient(r);
        List<String> binds = McpEventSql.bindNames(r.sql());
        Set<String> defined = new HashSet<>();
        for (McpEventCondition.Parameter p : c.getParameters()) {
            if (p.getName() == null || !binds.contains(p.getName())) {
                throw invalid("subscription argument `" + p.getName() + "` is not used as :" + p.getName() + " in the SQL");
            }
            if (!defined.add(p.getName())) throw invalid("subscription argument `" + p.getName() + "` is defined twice");
            if (p.getDefaultValue() != null && !p.getDefaultValue().isBlank()) {
                try {
                    McpEventSql.literal(p, p.getDefaultValue());
                } catch (IllegalArgumentException e) {
                    throw invalid("the default of " + e.getMessage().replace("argument ", ""));
                }
            }
        }
        for (String bind : binds) {
            if (!defined.contains(bind)) throw invalid(":" + bind + " in the SQL has no subscription argument");
        }
        boolean minutes = c.getEveryMinutes() != null;
        boolean cron = c.getCron() != null;
        if (minutes == cron) throw invalid("choose one check interval: minutes or a cron");
        if (minutes && c.getEveryMinutes() < 1) throw invalid("the interval is at least one minute");
        if (cron && !ReportRefreshSchedule.isValidCron(c.getCron())) throw invalid("the cron is invalid");
        if (c.getNotifyOn() == null) throw invalid("choose when to notify");
        if (c.getNotifyOn() == McpEventCondition.Notify.NEW_ROWS && (c.getKeyColumn() == null || c.getKeyColumn().isBlank())) {
            throw invalid("notifying on new rows needs a key column");
        }
        if (c.getPayload() == null) throw invalid("choose what a notification carries");
        return c;
    }

    /** 검사 없이 요청을 조건 모양으로 — 미리보기·시험이 쓴다. */
    static McpEventCondition lenient(McpEventConditionRequest r) {
        McpEventCondition c = new McpEventCondition();
        if (r == null) return c;
        c.setName(r.name() == null ? "" : r.name().trim());
        c.setDescription(r.description() == null ? "" : r.description().trim());
        c.setSql(r.sql() == null ? "" : r.sql().strip());
        List<McpEventCondition.Parameter> params = new ArrayList<>();
        if (r.parameters() != null) {
            for (McpEventCondition.Parameter p : r.parameters()) {
                if (p == null) continue;
                params.add(new McpEventCondition.Parameter(p.getName() == null ? null : p.getName().trim(),
                        p.getType() == null ? McpEventCondition.ParameterType.TEXT : p.getType(),
                        p.getDescription() == null ? null : p.getDescription().trim(),
                        p.getDefaultValue() == null || p.getDefaultValue().isBlank() ? null : p.getDefaultValue().trim()));
            }
        }
        c.setParameters(params);
        c.setEveryMinutes(r.everyMinutes());
        c.setCron(r.cron() == null || r.cron().isBlank() ? null : r.cron().trim());
        c.setNotifyOn(enumOf(McpEventCondition.Notify.class, r.notifyOn()));
        c.setKeyColumn(r.keyColumn() == null || r.keyColumn().isBlank() ? null : r.keyColumn().trim());
        McpEventCondition.Payload payload = enumOf(McpEventCondition.Payload.class, r.payload());
        c.setPayload(payload == null ? McpEventCondition.Payload.COUNT : payload);
        c.setEnabled(r.enabled());
        return c;
    }

    private static <E extends Enum<E>> E enumOf(Class<E> type, String value) {
        if (value == null || value.isBlank()) return null;
        try {
            return Enum.valueOf(type, value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw invalid("unknown value: " + value);
        }
    }

    private static void putInstant(ObjectNode node, String field, Instant value) {
        if (value == null) node.putNull(field);
        else node.put(field, value.toString());
    }

    private static BusinessException invalid(String reason) {
        return new BusinessException(ExceptionMessage.INVALID_INPUT, reason);
    }
}
