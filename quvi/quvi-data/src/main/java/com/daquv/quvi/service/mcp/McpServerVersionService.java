package com.daquv.quvi.service.mcp;

import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.entity.McpAuthMode;
import com.daquv.quvi.entity.McpTransport;
import com.daquv.quvi.entity.RemoteMcpServer;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.RemoteMcpServerRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService;
import com.daquv.quvi.service.checkpoint.VersionItem;
import com.daquv.quvi.service.checkpoint.VersionItemKind;
import com.daquv.quvi.service.checkpoint.VersionState;
import com.daquv.quvi.service.guardrail.GuardrailPolicyService;
import com.daquv.quvi.service.mcp.webhook.WebhookDefinition;
import com.daquv.quvi.service.mcp.webhook.WebhookSecretStore;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import com.daquv.quvi.util.Strings;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.Builder;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 원격 MCP Server 의 MCP Server Version 과 그 승인 — MCP Registry 의 관리 쪽이다.
 *
 * <p>MCP Server Version 하나는 server.json 과 quvi-data 쪽 연결 칸(alias·인증)이다. 등록·수정·삭제·되돌리기는 모두
 * MCP Server Version 요청으로 들어가고, 승인돼야 서버 행({@code quvi_mcp_server})에 옮겨진다. 행은 언제나 지금 쓰는
 * MCP Server Version 의 모습이다.
 * 켬/끔과 OAuth client secret 은 MCP Server Version 밖이라 바로 반영된다.
 *
 * <p>승인은 {@code quvi.mcp.approval-required} 로 켠다(기본 꺼짐). 꺼져 있으면 요청이 그 자리에서 요청자 이름으로
 * 승인된다 — 이력은 같은 모양으로 쌓이고, 바뀌는 것은 반영 시점뿐이다. 켜져 있으면 자기가 올린 요청은 자기가
 * 승인하지 못한다(반려는 할 수 있다 — 거두기다).
 *
 * <p>Semantic Layer 의 version 축(branch·merge)을 타지 않는다 — MCP Server 는 Universe 의 내용물이 아니라 배포
 * 전체의 바깥 연결이고, merge 와 승인이 같은 일을 두 번 하게 된다.
 *
 * <p>text_store 에 둔다 — 걷어낼 때 enum 한 줄과 이 클래스, 엔드포인트만 지우면 된다. 서버마다
 * 목록 하나를 읽고 고쳐 쓰므로, 같은 서버에 동시에 두 요청이 들어오면 늦게 쓴 쪽이 앞의 것을 덮는다.
 *
 * <p>이 기능 전에 등록된 서버는 이력이 없다. 처음 요청이 들어올 때 지금 행의 모습을 출처 모르는 MCP Server Version
 * 으로 먼저 남긴다.
 *
 * <p>Webhook 도 같은 목록·같은 승인 흐름에 선다. MCP Server Version 에는 server.json 대신 Webhook 정의가 실리고, 행의
 * transport 가 종류를 가른다. 비밀 헤더의 값은 OAuth client secret 처럼 MCP Server Version 밖이다.
 */
@Slf4j
@Service
public class McpServerVersionService {

    static final String LOG_FIELD = "log";
    private static final TypeReference<List<Entry>> LOG_TYPE = new TypeReference<>() {};

    private final RemoteMcpServerRepository repository;
    private final RemoteMcpServerService serverService;
    private final TextStoreService textStoreService;
    private final ObjectMapper objectMapper;
    private final boolean approvalRequired;
    private final CheckpointVersionService versions;
    private final ToolPolicyService toolPolicyService;
    private final GuardrailPolicyService guardrailPolicyService;
    private final WebhookSecretStore webhookSecrets;

    // 다른 기능이 Webhook 을 이 이름으로 고른다 — URL 이 아니다.
    private static final Pattern WEBHOOK_ALIAS = Pattern.compile("^[A-Za-z0-9_-]{1,100}$");

    public McpServerVersionService(RemoteMcpServerRepository repository, RemoteMcpServerService serverService,
                                   TextStoreService textStoreService, ObjectMapper objectMapper,
                                   @Value("${quvi.mcp.approval-required:false}") boolean approvalRequired,
                                   CheckpointVersionService versions, ToolPolicyService toolPolicyService,
                                   GuardrailPolicyService guardrailPolicyService, WebhookSecretStore webhookSecrets) {
        this.repository = repository;
        this.serverService = serverService;
        this.textStoreService = textStoreService;
        this.objectMapper = objectMapper;
        this.approvalRequired = approvalRequired;
        this.versions = versions;
        this.toolPolicyService = toolPolicyService;
        this.guardrailPolicyService = guardrailPolicyService;
        this.webhookSecrets = webhookSecrets;
    }

    public enum Kind { REGISTER, UPDATE, DELETE }

    public enum Status { PENDING, ACTIVE, SUPERSEDED, REJECTED }

    /** 서버가 어디까지 왔나. 이력 없는 옛 등록은 {@link #ACTIVE} 다. */
    public enum State { ACTIVE, PENDING_REGISTRATION, REJECTED_REGISTRATION }

    /**
     * 등록·수정 요청. {@code webhook} 이 있으면 Webhook 의 요청이고 alias·memo 말고는 무시된다. 아니면 MCP Server 의
     * 요청이다: {@code serverJson} 이 있으면 그것이 정본이고 name·version·description·endpoint 는 무시된다 —
     * 없으면 그 넷으로 server.json 을 만든다. alias 가 비면 name 의 서버 이름에서 만든다.
     */
    public record Request(String serverJson, String name, String version, String description, String endpoint,
                          String alias, McpAuthMode authMode, String oauthIssuer, String oauthClientId,
                          String oauthScopes, String memo, WebhookDefinition webhook) {}

    /**
     * text_store 에 저장되는 MCP Server Version 하나. 필드를 지우면 옛 이력이 안 읽히니 더하기만 한다.
     * {@code webhook} 이 있으면 Webhook 의 것이고 {@code serverJson} 은 null 이다.
     */
    // 위치 인자로 만들면 같은 타입 칸(String·null)이 뒤바뀐 채 컴파일되어 저장된 이력이 조용히 틀어진다 — builder 로만 만든다.
    @Builder(toBuilder = true)
    public record Entry(int revision, Kind kind, Status status, String serverJson, String alias,
                        McpAuthMode authMode, String oauthIssuer, String oauthClientId, String oauthScopes,
                        String memo, String requestedBy, LocalDateTime requestedAt, String decidedBy,
                        LocalDateTime decidedAt, String decisionNote, boolean untracked, WebhookDefinition webhook,
                        String restoredFrom) {

        Entry withStatus(Status s) {
            return toBuilder().status(s).build();
        }

        Entry decided(Status s, String by, String note) {
            return toBuilder().status(s).decidedBy(by).decidedAt(LocalDateTime.now()).decisionNote(note).build();
        }

        /**
         * 같은 정의를 새 번호·새 요청으로 — 되돌리기와 삭제 요청이 쓴다.
         *
         * @param fromVersion 이 요청이 되돌리는 Resources Version 기록. 승인이 나중이어도 그 기록을 출처로 남기려고 요청에 싣는다
         */
        Entry requestedAgain(int nextRevision, Kind nextKind, String nextMemo, String fromVersion) {
            return toBuilder()
                    .revision(nextRevision)
                    .kind(nextKind)
                    .status(Status.PENDING)
                    .memo(nextMemo)
                    .requestedBy(AuthContext.getCurrentUserId())
                    .requestedAt(LocalDateTime.now())
                    .decidedBy(null)
                    .decidedAt(null)
                    .decisionNote(null)
                    .untracked(false)
                    .restoredFrom(fromVersion)
                    .build();
        }

        boolean isWebhook() {
            return webhook != null;
        }

        RemoteMcpServerService.Connection connection() {
            if (isWebhook()) {
                return new RemoteMcpServerService.Connection(alias, McpTransport.WEBHOOK, webhook.url(),
                        webhook.description(), McpAuthMode.NONE, null, null, null);
            }
            McpServerJson.Parsed p = McpServerJson.parse(serverJson);
            return new RemoteMcpServerService.Connection(alias, McpTransport.HTTP, p.endpoint(), p.description(),
                    authMode, oauthIssuer, oauthClientId, oauthScopes);
        }
    }

    /**
     * 화면이 그리는 MCP Server Version 머리. {@code mine} 은 지금 사람이 올린 요청인가 — 승인 단추를 세울지 화면이 정한다.
     */
    public record VersionHead(int revision, Kind kind, Status status, String version, String memo,
                              String requestedBy, LocalDateTime requestedAt, String decidedBy,
                              LocalDateTime decidedAt, String decisionNote, boolean untracked, boolean mine) {}

    /** 이력 한 줄 — 머리와 그 MCP Server Version 의 server.json(Webhook 이면 정의)·연결 칸. 비밀 헤더 값은 없다. */
    public record VersionDetail(VersionHead head, String serverJson, String alias, McpAuthMode authMode,
                                String oauthIssuer, String oauthClientId, String oauthScopes,
                                WebhookDefinition webhook) {}

    /**
     * @param serverJson 지금 쓰는 MCP Server Version 의 server.json — 목록에서는 null. 승인 전 등록이면 마지막 요청의 것
     * @param webhookDefinition Webhook 이면 server.json 과 같은 자리의 정의(목록에도 실린다), 아니면 null
     * @param storedSecretHeaders 그 정의의 비밀 헤더 가운데 값이 저장된 것 — 값은 어디에도 실리지 않는다
     */
    public record ServerView(Long id, String alias, String name, String title, String description,
                             String endpoint, McpAuthMode authMode, String oauthIssuer, String oauthClientId,
                             String oauthScopes, boolean oauthClientSecretSet, boolean enabled,
                             LocalDateTime updatedAt, State state, VersionHead active, VersionHead pending,
                             String serverJson, boolean approvalRequired, boolean webhook,
                             WebhookDefinition webhookDefinition, List<String> storedSecretHeaders) {}

    /**
     * 보낼 수 있는지 판정할 재료 — 지금 쓰는 정의와 승인 대기 정의. 승인된 적 없는 등록이면 {@code active} 가 null 이다.
     */
    public record WebhookTarget(Long id, String alias, boolean enabled, WebhookDefinition active,
                                WebhookDefinition pending) {}

    public record Catalog(boolean approvalRequired, List<ServerView> servers) {}

    /** 목록과 함께 서버를 붙이는 쪽에 건넬 callback 주소 — 연동 가이드가 이 배포의 값으로 보인다. */
    public record CatalogView(boolean approvalRequired, String oauthCallbackUrl, List<ServerView> servers) {}

    /** 저장 전 server.json 을 읽어 본 결과. 틀렸으면 {@code error} 만 있다. */
    public record Preview(String error, String name, String version, String title, String description,
                          String endpoint, List<String> warnings) {}

    // ── 읽기 ──

    @Transactional(readOnly = true)
    public Catalog catalog() {
        List<RemoteMcpServer> servers = repository.findAll().stream()
                .sorted(Comparator.comparing(RemoteMcpServer::getId))
                .toList();
        Map<String, String> logs = servers.isEmpty() ? Map.of() : textStoreService.readBatch(TextStoreEntityType.MCP_SERVER_VERSION,
                servers.stream().map(s -> String.valueOf(s.getId())).toList(), LOG_FIELD);
        Map<Long, Set<String>> stored = webhookSecrets.storedNames(servers.stream()
                .filter(McpServerVersionService::isWebhook).map(RemoteMcpServer::getId).toList());
        String me = AuthContext.getCurrentUserIdOrNull();
        List<ServerView> views = servers.stream()
                .map(s -> view(s, catalogLog(s, logs.get(String.valueOf(s.getId()))), me, false,
                        stored.getOrDefault(s.getId(), Set.of())))
                .toList();
        return new Catalog(approvalRequired, views);
    }

    @Transactional(readOnly = true)
    public ServerView detail(Long id) {
        RemoteMcpServer server = serverService.findById(id);
        return view(server, readLog(id), AuthContext.getCurrentUserIdOrNull(), true,
                isWebhook(server) ? webhookSecrets.storedNames(id) : Set.of());
    }

    /** 최근 것이 앞이다. 이력 없는 옛 등록이면 지금 행의 모습 하나. */
    @Transactional(readOnly = true)
    public List<VersionDetail> versions(Long id) {
        RemoteMcpServer server = serverService.findById(id);
        List<Entry> log = readLog(id);
        if (log.isEmpty()) log = List.of(baseline(server));
        String me = AuthContext.getCurrentUserIdOrNull();
        return log.stream()
                .sorted(Comparator.comparingInt(Entry::revision).reversed())
                .map(e -> new VersionDetail(head(e, me), e.serverJson(), e.alias(), e.authMode(),
                        e.oauthIssuer(), e.oauthClientId(), e.oauthScopes(), e.webhook()))
                .toList();
    }

    /** {@code alias} 의 Webhook. MCP Server 의 alias 거나 없으면 empty. */
    @Transactional(readOnly = true)
    public Optional<WebhookTarget> webhook(String alias) {
        return repository.findByAlias(alias).filter(McpServerVersionService::isWebhook).map(this::target);
    }

    @Transactional(readOnly = true)
    public WebhookTarget webhook(Long id) {
        RemoteMcpServer server = serverService.findById(id);
        if (!isWebhook(server)) throw invalid("Webhook 이 아닙니다: " + server.getAlias());
        return target(server);
    }

    private WebhookTarget target(RemoteMcpServer server) {
        List<Entry> log = readLog(server.getId());
        return new WebhookTarget(server.getId(), server.getAlias(), server.isEnabled(),
                active(log).map(Entry::webhook).orElse(null),
                pending(log).map(Entry::webhook).orElse(null));
    }

    public Preview preview(String serverJson) {
        try {
            McpServerJson.Parsed p = McpServerJson.parse(serverJson);
            return new Preview(null, p.name(), p.version(), p.title(), p.description(), p.endpoint(), p.warnings());
        } catch (BusinessException e) {
            return new Preview(e.getMessage(), null, null, null, null, null, List.of());
        }
    }

    /** 저장 전 값으로 붙어 보는 연결 시험의 입력 — 요청을 행 모양으로. 저장하지 않는다. */
    public RemoteMcpServer draft(Request r) {
        if (r.webhook() != null) throw invalid("Webhook 은 [시험 발송] 으로 시험합니다");
        // 시험은 좌표만 쓴다 — 이름·version 이 아직 비어 있어도 붙어 볼 수 있어야 한다.
        String endpoint = isBlank(r.serverJson()) ? Strings.stripToNull(r.endpoint())
                : McpServerJson.parse(r.serverJson()).endpoint();
        if (endpoint == null) throw invalid("Endpoint 가 없습니다");
        // 비운 Alias 는 저장 때 이름에서 만든다 — 시험도 그 Alias 로 tool 이름을 따져야 저장 뒤 빠질 tool 을 미리 보인다.
        String alias = !isBlank(r.alias()) ? r.alias().trim()
                : !isBlank(r.serverJson()) ? aliasFrom(McpServerJson.parse(r.serverJson()).name())
                : !isBlank(r.name()) ? aliasFrom(r.name().trim()) : null;
        RemoteMcpServer server = new RemoteMcpServer();
        new RemoteMcpServerService.Connection(alias, McpTransport.HTTP, endpoint, null, r.authMode(),
                r.oauthIssuer(), r.oauthClientId(), r.oauthScopes()).writeTo(server);
        return server;
    }

    // ── 요청 ──

    @Transactional
    public ServerView requestRegister(Request request) {
        Entry first = toEntry(1, Kind.REGISTER, request);
        requireAliasFree(first.alias(), null);
        RemoteMcpServer server = serverService.createDisabled(first.connection());
        writeLog(server.getId(), List.of(first));
        if (!approvalRequired) approve(server.getId(), first.revision());
        return detail(server.getId());
    }

    @Transactional
    public ServerView requestUpdate(Long id, Request request) {
        RemoteMcpServer server = serverService.findById(id);
        if (isWebhook(server) != (request.webhook() != null)) {
            throw invalid("MCP Server 와 Webhook 은 서로 바꿀 수 없습니다: " + server.getAlias());
        }
        List<Entry> log = logWithBaseline(server);
        requireNoPending(log);
        Kind kind = active(log).isPresent() ? Kind.UPDATE : Kind.REGISTER;
        Entry next = toEntry(nextRevision(log), kind, request);
        requireAliasFree(next.alias(), id);
        return append(id, log, next);
    }

    /** 지난 MCP Server Version 을 다시 요청한다 — 새 번호로 쌓인다. */
    @Transactional
    public ServerView requestRestore(Long id, int revision, String memo) {
        return requestRestore(id, revision, memo, null);
    }

    /**
     * @param enabled 함께 맞출 켬·끔, 없으면 null. 승인이 꺼진 배포에서는 그 MCP Server Version 이 쓰이는 같은 Resources Version
     *                기록에 담기고, 승인이 켜진 배포에서는 바로 반영된다(MCP Server Version 은 승인될 때 쓰인다).
     */
    @Transactional
    public ServerView requestRestore(Long id, int revision, String memo, Boolean enabled) {
        RemoteMcpServer server = serverService.findById(id);
        List<Entry> log = logWithBaseline(server);
        requireNoPending(log);
        Entry from = find(log, revision);
        if (from.kind() == Kind.DELETE) {
            throw invalid("삭제 요청은 되돌릴 MCP Server Version 이 아닙니다");
        }
        Kind kind = active(log).isPresent() ? Kind.UPDATE : Kind.REGISTER;
        Entry next = from.requestedAgain(nextRevision(log), kind, Strings.stripToNull(memo), versions.restoringFrom());
        requireAliasFree(next.alias(), id);
        return append(id, log, next, enabled);
    }

    /**
     * 한 번도 승인되지 않은 등록은 바로 지운다 — 붙은 적이 없어 거둘 것만 있다. 그 밖은 삭제 요청이다.
     *
     * @return 지웠으면 empty, 요청으로 남았으면 그 서버
     */
    @Transactional
    public Optional<ServerView> requestDelete(Long id) {
        RemoteMcpServer server = serverService.findById(id);
        List<Entry> stored = readLog(id);
        if (!stored.isEmpty() && active(stored).isEmpty()) {
            requireNoPendingOfOthers(stored);
            purge(id);
            return Optional.empty();
        }
        List<Entry> log = logWithBaseline(server);
        requireNoPending(log);
        Entry current = active(log).orElseThrow();
        Entry next = current.requestedAgain(nextRevision(log), Kind.DELETE, null, null);
        writeLog(id, append(log, next));
        if (!approvalRequired) {
            approve(id, next.revision());
            return Optional.empty();
        }
        return Optional.of(detail(id));
    }

    // ── 판정 ──

    /** @return 승인한 것이 삭제였으면 empty */
    @Transactional
    public Optional<ServerView> approve(Long id, int revision) {
        return approve(id, revision, null);
    }

    // enabled 가 있으면 정의를 쓴 뒤 켬·끔도 맞춰, 한 번의 Resources Version 기록에 둘이 함께 담긴다.
    private Optional<ServerView> approve(Long id, int revision, Boolean enabled) {
        RemoteMcpServer server = serverService.findById(id);
        List<Entry> log = readLog(id);
        Entry target = find(log, revision);
        if (target.status() != Status.PENDING) {
            throw invalid("승인 대기 중인 MCP Server Version 이 아닙니다: r" + revision);
        }
        String me = AuthContext.getCurrentUserId();
        if (approvalRequired && Objects.equals(me, target.requestedBy())) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED, "자기가 올린 요청은 승인할 수 없습니다");
        }
        Map<String, Object> before = active(log).map(e -> versionState(e, server.isEnabled())).orElse(null);
        String note = approvalRequired ? "요청 " + target.requestedBy() + " · 승인 " + me : null;
        if (target.kind() == Kind.DELETE) {
            purge(id);
            recordVersion(server, before, null, note);
            return Optional.empty();
        }
        String oldAlias = server.getAlias();
        serverService.apply(server.getId(), target.connection(), target.kind() == Kind.REGISTER);
        // tool 이름이 alias__원격이름 이라 alias 가 바뀌면 그 서버 tool 에 건 Tool Policy·Guardrail 규칙도 따라가야 한다.
        // Webhook 은 tool 이 없다.
        if (!target.isWebhook()) {
            List<String> otherAliases = repository.findAll().stream()
                    .filter(other -> !other.getId().equals(id)).map(RemoteMcpServer::getAlias).toList();
            toolPolicyService.renameMcpServerTools(oldAlias, target.alias(), otherAliases);
            guardrailPolicyService.renameMcpServerTools(oldAlias, target.alias(), otherAliases);
        }
        if (enabled != null) serverService.setEnabled(id, enabled);
        // 되돌리기 요청이면 그 출처를 달아 남긴다 — 승인이 요청보다 늦으면 되돌리기 호출은 이미 끝나 있다(RV-C4).
        versions.record(versionItem(server), before, versionState(target, serverService.findById(id).isEnabled()),
                Set.of(), note, target.restoredFrom());
        List<Entry> next = new ArrayList<>();
        for (Entry e : log) {
            if (e.revision() == revision) next.add(e.decided(Status.ACTIVE, me, null));
            else if (e.status() == Status.ACTIVE) next.add(e.withStatus(Status.SUPERSEDED));
            else next.add(e);
        }
        writeLog(id, next);
        if (target.isWebhook()) retainDeclaredSecrets(id, next);
        return Optional.of(detail(id));
    }

    /** 요청자 본인의 반려는 거두기다. */
    @Transactional
    public ServerView reject(Long id, int revision, String note) {
        serverService.findById(id);
        List<Entry> log = readLog(id);
        Entry target = find(log, revision);
        if (target.status() != Status.PENDING) {
            throw invalid("승인 대기 중인 MCP Server Version 이 아닙니다: r" + revision);
        }
        String me = AuthContext.getCurrentUserId();
        List<Entry> next = log.stream()
                .map(e -> e.revision() == revision ? e.decided(Status.REJECTED, me, Strings.stripToNull(note)) : e)
                .toList();
        writeLog(id, next);
        if (target.isWebhook()) retainDeclaredSecrets(id, next);
        return detail(id);
    }

    /** 켬/끔은 MCP Server Version 밖이라 바로 반영된다. 승인된 적 없는 등록은 켜지 않는다 — 켜면 승인 전에 붙는다. */
    @Transactional
    public ServerView setEnabled(Long id, boolean enabled) {
        serverService.findById(id);
        List<Entry> log = readLog(id);
        if (enabled && !log.isEmpty() && active(log).isEmpty()) {
            throw invalid("승인되지 않은 등록은 켤 수 없습니다");
        }
        RemoteMcpServer server = serverService.findById(id);
        Entry current = active(logWithBaseline(server)).orElse(null);
        boolean was = server.isEnabled();
        serverService.setEnabled(id, enabled);
        if (current != null) {
            recordVersion(server, versionState(current, was), versionState(current, enabled), null);
        }
        return detail(id);
    }

    /** OAuth client secret 은 MCP Server Version 밖이라 바로 반영된다. 이력에는 값 없이 바뀐 사실만 남는다. */
    @Transactional
    public void setOauthClientSecret(Long id, String plaintextSecret) {
        if (plaintextSecret == null || plaintextSecret.isBlank()) return;
        RemoteMcpServer server = serverService.findById(id);
        if (!serverService.setOauthClientSecret(id, plaintextSecret)) return;
        active(logWithBaseline(server)).ifPresent(current -> {
            Map<String, Object> state = versionState(current, server.isEnabled());
            versions.record(versionItem(server), state, state, Set.of("oauthClientSecret"), null);
        });
    }

    /**
     * 비밀 헤더의 값은 MCP Server Version 밖이라 바로 반영된다. 이력에는 값 없이 바뀐 사실만 남는다. 빈 값은 저장된 값을
     * 그대로 둔다. 지금 쓰는 정의나 승인 대기 정의에 비밀 헤더로 없는 이름은 거절한다 — 정의가 부르지 않는 값을 쌓지 않는다.
     */
    @Transactional
    public void setWebhookSecrets(Long id, Map<String, String> plaintextByHeader) {
        WebhookTarget target = webhook(id);
        Set<String> declared = declaredSecretNames(target.active(), target.pending());
        Map<String, String> given = new LinkedHashMap<>();
        plaintextByHeader.forEach((name, value) -> {
            if (name == null || value == null || value.isBlank()) return;
            if (!declared.contains(name.trim().toLowerCase(Locale.ROOT))) {
                throw invalid("정의에 비밀 헤더로 없는 이름입니다: " + name);
            }
            if (value.indexOf('\r') >= 0 || value.indexOf('\n') >= 0) {
                throw invalid("비밀 값에 줄바꿈을 넣지 않습니다: " + name);
            }
            given.put(name.trim(), value);
        });
        if (given.isEmpty() || !webhookSecrets.put(id, given)) return;
        RemoteMcpServer server = serverService.findById(id);
        active(readLog(id)).ifPresent(current -> {
            Map<String, Object> state = versionState(current, server.isEnabled());
            versions.record(versionItem(server), state, state, Set.of("webhookSecrets"), null);
        });
    }

    // Resources Version 의 MCP Server 항목 — 쓰는 MCP Server Version 과 켬·끔이 그 모습이다. revision 이 있어야 되돌리기가
    // 그 MCP Server Version 을 다시 요청할 수 있다. endpoint 가 실려야 MCP Server 를 지운 뒤에도 어느 바깥 서버가 걸려 있었는지 남는다.
    // Webhook 의 비밀 헤더는 이름만 실린다. 모습을 잴 때 revision 은 빠지므로(VersionItemKind#referenceFields) 정의가 쓰는
    // 칸은 모두 실어야 한다 — 빠진 칸만 바꾼 수정은 남지 않고, 되돌리기도 그 정의를 다시 요청하지 않는다.
    private static Map<String, Object> versionState(Entry e, boolean enabled) {
        if (e.isWebhook()) {
            WebhookDefinition w = e.webhook();
            return VersionState.of("revision", e.revision(), "kind", "WEBHOOK", "name", w.name(),
                    "description", w.description(), "alias", e.alias(), "url", w.url(),
                    "headers", String.join(", ", w.headersOrEmpty().stream()
                            .map(h -> h.secret() ? h.name() + " (secret)" : h.name() + ": " + h.value()).toList()),
                    "bodyTemplate", w.bodyTemplate(), "enabled", enabled);
        }
        McpServerJson.Parsed parsed = parseQuietly(e.serverJson());
        return VersionState.of("revision", e.revision(), "name", parsed == null ? null : parsed.name(),
                "title", parsed == null ? null : parsed.title(), "description", parsed == null ? null : parsed.description(),
                "version", parsed == null ? null : parsed.version(), "endpoint", parsed == null ? null : parsed.endpoint(),
                "alias", e.alias(), "authMode", e.authMode() == null ? null : e.authMode().name(), "oauthIssuer", e.oauthIssuer(),
                "oauthClientId", e.oauthClientId(), "oauthScopes", e.oauthScopes(), "enabled", enabled);
    }

    private static VersionItem versionItem(RemoteMcpServer server) {
        return VersionItem.of(VersionItemKind.MCP_SERVER, "mcp:" + server.getId(), server.getAlias());
    }

    private void recordVersion(RemoteMcpServer server, Map<String, Object> before, Map<String, Object> after,
                               String note) {
        versions.record(versionItem(server), before, after, Set.of(), note);
    }

    // ── 안쪽 ──

    private ServerView append(Long id, List<Entry> log, Entry next) {
        return append(id, log, next, null);
    }

    private ServerView append(Long id, List<Entry> log, Entry next, Boolean enabled) {
        if (next.isWebhook()) retainDeclaredSecrets(id, log);
        writeLog(id, append(log, next));
        if (!approvalRequired) approve(id, next.revision(), enabled);
        else if (enabled != null) setEnabled(id, enabled);
        return detail(id);
    }

    // 저장된 비밀 값은 지금 쓰는 정의와 승인 대기 정의가 비밀 헤더로 부르는 이름의 것만 남긴다. 정의에서 뺀 헤더의 값이
    // 남아 있으면, 같은 이름을 값 없이 다시 넣을 때 그 옛 자격증명이 "저장됨" 으로 보이고 그대로 나간다.
    private void retainDeclaredSecrets(Long id, List<Entry> log) {
        webhookSecrets.retain(id, declaredSecretNames(active(log).map(Entry::webhook).orElse(null),
                pending(log).map(Entry::webhook).orElse(null)));
    }

    private static Set<String> declaredSecretNames(WebhookDefinition... definitions) {
        Set<String> declared = new HashSet<>();
        for (WebhookDefinition d : definitions) {
            if (d != null) d.secretHeaderNames().forEach(n -> declared.add(n.toLowerCase(Locale.ROOT)));
        }
        return declared;
    }

    private static List<Entry> append(List<Entry> log, Entry next) {
        List<Entry> out = new ArrayList<>(log);
        out.add(next);
        return out;
    }

    private Entry toEntry(int revision, Kind kind, Request r) {
        if (r.webhook() != null) return toWebhookEntry(revision, kind, r);
        String json = r.serverJson();
        if (json == null || json.isBlank()) {
            if (isBlank(r.name()) || isBlank(r.version()) || isBlank(r.description()) || isBlank(r.endpoint())) {
                throw invalid("server.json 이 없으면 이름·version·설명·Endpoint 를 모두 채워야 합니다");
            }
            json = McpServerJson.generate(r.name().trim(), r.version().trim(), r.description().trim(),
                    r.endpoint().trim());
        }
        McpServerJson.Parsed parsed = McpServerJson.parse(json);
        String alias = isBlank(r.alias()) ? aliasFrom(parsed.name()) : requireToolAlias(r.alias().trim());
        McpAuthMode auth = r.authMode() == null ? McpAuthMode.NONE : r.authMode();
        return Entry.builder()
                .revision(revision)
                .kind(kind)
                .status(Status.PENDING)
                .serverJson(json)
                .alias(alias)
                .authMode(auth)
                .oauthIssuer(Strings.stripToNull(r.oauthIssuer()))
                .oauthClientId(Strings.stripToNull(r.oauthClientId()))
                .oauthScopes(Strings.stripToNull(r.oauthScopes()))
                .memo(Strings.stripToNull(r.memo()))
                .requestedBy(AuthContext.getCurrentUserId())
                .requestedAt(LocalDateTime.now())
                .build();
    }

    // Webhook 의 alias 는 만들어 주지 않는다 — 다른 기능이 그 이름으로 고르므로 사람이 정한다.
    private Entry toWebhookEntry(int revision, Kind kind, Request r) {
        WebhookDefinition definition = r.webhook().normalized();
        String alias = isBlank(r.alias()) ? null : r.alias().trim();
        if (alias == null) throw invalid("Webhook 은 Alias 가 있어야 합니다");
        if (!WEBHOOK_ALIAS.matcher(alias).matches()) {
            throw invalid("Alias 는 영문·숫자·_·- 로 100자까지입니다: " + alias);
        }
        return Entry.builder()
                .revision(revision)
                .kind(kind)
                .status(Status.PENDING)
                .alias(alias)
                .authMode(McpAuthMode.NONE)
                .memo(Strings.stripToNull(r.memo()))
                .requestedBy(AuthContext.getCurrentUserId())
                .requestedAt(LocalDateTime.now())
                .webhook(definition)
                .build();
    }

    private static boolean isWebhook(RemoteMcpServer server) {
        return server.getTransport() == McpTransport.WEBHOOK;
    }

    /**
     * 도구 이름이 {@code {alias}__{원격 이름}} 이라 LLM 이 받는 이름 글자만 남긴다. {@code __} 는 구분자라 한 글자로 줄인다 —
     * 남기면 {@code a__b} + {@code c} 와 {@code a} + {@code b__c} 가 한 이름이 되어 registry 가 하나를 조용히 버린다.
     */
    static String aliasFrom(String name) {
        String last = name.substring(name.indexOf('/') + 1);
        String alias = last.replaceAll("[^a-zA-Z0-9_-]", "_").replaceAll("_{2,}", "_").replaceAll("^_+|_+$", "");
        if (alias.length() > McpToolRegistry.MAX_ALIAS_LENGTH) {
            alias = alias.substring(0, McpToolRegistry.MAX_ALIAS_LENGTH).replaceAll("_+$", "");
        }
        return alias.isEmpty() ? "mcp" : alias;
    }

    // 사람이 쓴 Alias 도 만들어 준 것과 같은 규칙을 지킨다 — 어기면 그 서버의 도구를 단 node 의 모든 모델 호출이 provider 에서
    // tool 이름 400 으로 깨지고, 그것은 Alias 탓이 아니라 Agent 고장으로 읽힌다.
    private static String requireToolAlias(String alias) {
        if (alias.length() > McpToolRegistry.MAX_ALIAS_LENGTH || !alias.matches("[A-Za-z0-9_-]+")
                || alias.contains(McpToolRegistry.NAMESPACE_SEPARATOR)) {
            throw invalid("Alias 는 영문·숫자·_·- 로 " + McpToolRegistry.MAX_ALIAS_LENGTH
                    + "자까지이고 '__' 를 쓸 수 없습니다 — 도구 이름 앞에 붙어 LLM 에 그대로 갑니다: " + alias);
        }
        return alias;
    }

    private void requireAliasFree(String alias, Long selfId) {
        repository.findByAlias(alias)
                .filter(other -> !other.getId().equals(selfId))
                .ifPresent(other -> {
                    throw new BusinessException(ExceptionMessage.DUPLICATE_RESOURCE,
                            "같은 Alias 의 MCP Server 또는 Webhook 이 있습니다: " + alias);
                });
    }

    private static void requireNoPending(List<Entry> log) {
        log.stream().filter(e -> e.status() == Status.PENDING).findFirst().ifPresent(e -> {
            throw new BusinessException(ExceptionMessage.DUPLICATE_RESOURCE,
                    "승인 대기 중인 요청(r" + e.revision() + ")이 있습니다. 먼저 승인하거나 반려하세요");
        });
    }

    /** 승인 전 등록을 지우는 것은 요청을 거두는 일이다 — 남이 올린 대기 요청은 반려로 거둔다. */
    private static void requireNoPendingOfOthers(List<Entry> log) {
        String me = AuthContext.getCurrentUserId();
        log.stream()
                .filter(e -> e.status() == Status.PENDING && !Objects.equals(me, e.requestedBy()))
                .findFirst()
                .ifPresent(e -> {
                    throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED,
                            "다른 사람이 올린 등록 요청입니다. 반려로 거두세요");
                });
    }

    private void purge(Long id) {
        textStoreService.deleteByEntity(TextStoreEntityType.MCP_SERVER_VERSION, String.valueOf(id));
        serverService.delete(id);
    }

    private List<Entry> logWithBaseline(RemoteMcpServer server) {
        List<Entry> log = readLog(server.getId());
        return log.isEmpty() ? List.of(baseline(server)) : log;
    }

    /** 이 기능 전 등록의 지금 모습. 누가 올렸는지 모른다. */
    private static Entry baseline(RemoteMcpServer s) {
        String json = McpServerJson.generate(McpServerJson.legacyName(s.getAlias()), "0.0.0",
                isBlank(s.getDescription()) ? s.getAlias() : s.getDescription(), s.getEndpoint());
        return Entry.builder()
                .revision(1)
                .kind(Kind.REGISTER)
                .status(Status.ACTIVE)
                .serverJson(json)
                .alias(s.getAlias())
                .authMode(s.getAuthMode())
                .oauthIssuer(s.getOauthIssuer())
                .oauthClientId(s.getOauthClientId())
                .oauthScopes(s.getOauthScopes())
                .requestedAt(s.getCreatedAt())
                .untracked(true)
                .build();
    }

    private ServerView view(RemoteMcpServer s, List<Entry> log, String me, boolean withJson, Set<String> storedSecrets) {
        Optional<Entry> active = log.isEmpty() ? Optional.of(baseline(s)) : active(log);
        Optional<Entry> pending = pending(log);
        Entry shown = active.or(() -> log.stream().max(Comparator.comparingInt(Entry::revision))).orElseThrow();
        State state = active.isPresent() ? State.ACTIVE
                : pending.isPresent() ? State.PENDING_REGISTRATION : State.REJECTED_REGISTRATION;
        VersionHead activeHead = active.map(e -> head(e, me)).orElse(null);
        VersionHead pendingHead = pending.map(e -> head(e, me)).orElse(null);
        if (shown.isWebhook()) {
            WebhookDefinition w = shown.webhook();
            List<String> stored = w.secretHeaderNames().stream()
                    .filter(n -> storedSecrets.contains(n.toLowerCase(Locale.ROOT))).toList();
            return new ServerView(s.getId(), s.getAlias(), w.name(), null, w.description(), s.getEndpoint(),
                    McpAuthMode.NONE, null, null, null, false, s.isEnabled(), s.getUpdatedAt(), state, activeHead,
                    pendingHead, null, approvalRequired, true, w, stored);
        }
        McpServerJson.Parsed p = parseQuietly(shown.serverJson());
        return new ServerView(s.getId(), s.getAlias(), p == null ? null : p.name(), p == null ? null : p.title(),
                s.getDescription(), s.getEndpoint(), s.getAuthMode(), s.getOauthIssuer(), s.getOauthClientId(),
                s.getOauthScopes(), s.getOauthClientSecretEnc() != null, s.isEnabled(), s.getUpdatedAt(), state,
                activeHead, pendingHead, withJson ? shown.serverJson() : null, approvalRequired, false, null, List.of());
    }

    private static VersionHead head(Entry e, String me) {
        McpServerJson.Parsed p = e.isWebhook() ? null : parseQuietly(e.serverJson());
        return new VersionHead(e.revision(), e.kind(), e.status(), p == null ? null : p.version(), e.memo(),
                e.requestedBy(), e.requestedAt(), e.decidedBy(), e.decidedAt(), e.decisionNote(), e.untracked(),
                me != null && me.equals(e.requestedBy()));
    }

    // 저장된 MCP Server Version 은 저장 때 검사를 지났다. 검사 규칙이 나중에 좁아져도 이력 화면은 떠야 한다.
    private static McpServerJson.Parsed parseQuietly(String json) {
        try {
            return McpServerJson.parse(json);
        } catch (BusinessException e) {
            return null;
        }
    }

    private static Optional<Entry> active(List<Entry> log) {
        return log.stream().filter(e -> e.status() == Status.ACTIVE).findFirst();
    }

    private static Optional<Entry> pending(List<Entry> log) {
        return log.stream().filter(e -> e.status() == Status.PENDING).findFirst();
    }

    private static Entry find(List<Entry> log, int revision) {
        return log.stream().filter(e -> e.revision() == revision).findFirst()
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND, "그 MCP Server Version 이 없습니다: r" + revision));
    }

    private static int nextRevision(List<Entry> log) {
        return log.stream().mapToInt(Entry::revision).max().orElse(0) + 1;
    }

    private List<Entry> readLog(Long id) {
        return parseLog(textStoreService.read(TextStoreEntityType.MCP_SERVER_VERSION, String.valueOf(id), LOG_FIELD));
    }

    private List<Entry> parseLog(String json) {
        if (json == null || json.isBlank()) return List.of();
        try {
            return objectMapper.readValue(json, LOG_TYPE);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("MCP Server Version 이력을 읽지 못했습니다", e);
        }
    }

    // 서버 하나의 이력이 깨져도(잘림·옛 build·사라진 enum 값) 목록 전체는 떠야 한다. 쓰는 길은 parseLog 로 엄격하게
    // 둔다 — 깨진 이력을 모르는 채 덮어쓰지 않게.
    private List<Entry> catalogLog(RemoteMcpServer server, String json) {
        try {
            return parseLog(json);
        } catch (IllegalStateException e) {
            log.warn("MCP Server Version 이력을 읽지 못해 지금 행의 모습으로 보입니다: serverId={}", server.getId(), e);
            return List.of(baseline(server));
        }
    }

    private void writeLog(Long id, List<Entry> log) {
        try {
            textStoreService.write(TextStoreEntityType.MCP_SERVER_VERSION, String.valueOf(id), LOG_FIELD,
                    objectMapper.writeValueAsString(log));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    private static BusinessException invalid(String detail) {
        return new BusinessException(ExceptionMessage.INVALID_INPUT, detail);
    }
}
