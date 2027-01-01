package com.daquv.quviagent.session;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Function;

import jakarta.annotation.PreDestroy;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.account.LoginSessions;
import com.daquv.quviagent.issuer.AuthCookies;
import com.daquv.quviagent.adapter.Answer;
import com.daquv.quviagent.adapter.BackgroundTask;
import com.daquv.quviagent.contract.SessionApi;
import com.daquv.quviagent.contract.ErrorEnvelope;
import com.daquv.quviagent.contract.Entries;
import com.daquv.quviagent.dictation.DictationService;
import com.daquv.quviagent.identity.IdentityVerifier;
import com.daquv.quviagent.identity.PersonKey;
import com.daquv.quviagent.relay.CardEdits;
import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.Decision;
import com.daquv.quviagent.relay.DecisionResult;
import com.daquv.quviagent.settings.PcFileSettings;
import com.daquv.quviagent.store.MessageReactionStore;
import com.daquv.quviagent.store.MessageReactions;
import com.daquv.quviagent.store.PersonCallStore;
import com.daquv.quviagent.store.SessionStore;
import com.daquv.quviagent.store.SubSessionStore.Link;
import com.daquv.quviagent.store.SessionStore.SessionInfo;
import com.daquv.quviagent.store.SessionStore.Member;
import com.daquv.quviagent.store.SessionStore.StoredEntry;
import com.daquv.quviagent.stream.Feed;
import com.daquv.quviagent.stream.SseSink;
import com.daquv.quviagent.stream.StandingSink;
import com.daquv.quviagent.support.Pictures;
import com.daquv.quviagent.voice.VoiceService;
import com.daquv.quviagent.workspace.CanvasPages;
import com.daquv.quviagent.workspace.PreviewException;
import com.daquv.quviagent.workspace.FilePreviews;
import com.daquv.quviagent.workspace.NoRoomException;
import com.daquv.quviagent.workspace.SessionWorkspaceService;
import com.daquv.quviagent.workspace.WorkspaceMediaTypes;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;

/**
 * 계약 {@code web-agent} 의 대화 면 — {@code /api/sessions}·{@code /api/capabilities}. 모든 요청은
 * 검증한 신원 토큰의 {@code (iss, sub)} 한 사람의 것이다 — 부르는 사람을 본문·경로·쿼리에서 받지 않는다(참가자로 더할 다른 사람을
 * 본문에 적는 것은 이 규칙 밖이다).
 *
 * <p>읽기는 GET, 만들기·고치기·지우기는 POST 다. 참가자가 아닌 사람에게 그 대화는 없는 대화와 같은 답이다.
 */
@Slf4j
@RestController
class SessionController {

    static final String PATH = "/api";
    private static final int DEFAULT_PAGE = 30;
    private static final int MAX_PAGE = 200;
    private static final int DEFAULT_TABLE_PAGE = 100;
    private static final int MAX_TABLE_PAGE = 1000;
    private static final long UNREAD_BODY_MAX = 512L * 1024 * 1024;

    private final IdentityVerifier identity;
    private final SessionService service;
    private final SessionStore store;
    private final PersonCallStore calls;
    private final SqlFloor sqlFloor;
    private final SessionFeeds feeds;
    private final SubSessions subSessions;
    private final ObjectProvider<LoginSessions> loginSessions;
    private final CanvasFrames frames;
    private final FilePreviews previews;
    private final AskCards askCards;
    private final AskDecisions askDecisions;
    private final PcFileSettings pcFiles;
    private final MessageReactionStore reactions;
    private final RoomService rooms;
    private final ObjectProvider<DictationService> dictation;
    private final ObjectProvider<VoiceService> voice;
    private final ExecutorService streams = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "session-stream");
        t.setDaemon(true);
        return t;
    });

    @PreDestroy
    void stopStreams() {
        streams.shutdownNow();
    }

    SessionController(IdentityVerifier identity, SessionService service, SessionStore store, SqlFloor sqlFloor,
                      SessionFeeds feeds, SubSessions subSessions, ObjectProvider<DictationService> dictation,
                      ObjectProvider<VoiceService> voice, ObjectProvider<LoginSessions> loginSessions, CanvasFrames frames, RoomService rooms,
                      PersonCallStore calls, FilePreviews previews, AskCards askCards, AskDecisions askDecisions, PcFileSettings pcFiles, MessageReactionStore reactions) {
        this.pcFiles = pcFiles;
        this.reactions = reactions;
        this.askDecisions = askDecisions;
        this.askCards = askCards;
        this.previews = previews;
        this.calls = calls;
        this.rooms = rooms;
        this.frames = frames;
        this.subSessions = subSessions;
        this.identity = identity;
        this.service = service;
        this.store = store;
        this.sqlFloor = sqlFloor;
        this.feeds = feeds;
        this.dictation = dictation;
        this.voice = voice;
        this.loginSessions = loginSessions;
    }

    /** 검증한 호출자. {@code person} 은 quring 계정의 user_id, {@code name} 은 보일 이름(없으면 null)이다. */
    private record Caller(String person, String name) {
    }

    private Optional<Caller> caller(String authorization) {
        Optional<PersonKey> person = identity.verify(authorization);
        if (person.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new Caller(person.get().ownerId(), person.get().displayName()));
    }

    // ===== 서버 =====

    @GetMapping(PATH + "/capabilities")
    ResponseEntity<?> capabilities(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                   @RequestParam(value = "universeId", required = false) Long universeId) {
        return caller(auth).<ResponseEntity<?>>map(c -> ResponseEntity.ok(SessionCapabilities.of(service.adapters(),
                service.settings().model().get(), service.executor(), service.hasWorkspace(), dictationMaxSeconds(), c.person(), universeId,
                service.attachmentLimits(), service.attachmentRoom(), voiceAvailable(), service.canvasMaxTabs())))
                .orElseGet(SessionController::unauthorized);
    }

    private boolean voiceAvailable() {
        VoiceService v = voice.getIfAvailable();
        return v != null && v.available();
    }

    private Integer dictationMaxSeconds() {
        DictationService d = dictation.getIfAvailable();
        return d != null && d.available() ? d.maxSeconds() : null;
    }

    // ===== 대화 =====

    @GetMapping(PATH + "/sessions")
    ResponseEntity<?> list(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                           @RequestParam(value = "cursor", required = false) String cursor,
                           @RequestParam(value = "limit", required = false) Integer limit,
                           @RequestParam(value = "search", required = false) String search) {
        Optional<Caller> caller = caller(auth);
        if (caller.isEmpty()) {
            return unauthorized();
        }
        int size = pageSize(limit);
        String term = search == null || search.isBlank() ? null : search.strip();
        boolean first = (cursor == null || cursor.isBlank()) && term == null;
        String person = caller.get().person();
        // 켠 사람의 기본 채팅은 목록을 처음 읽을 때 선다 — 켜는 순간이 아니라서 켜 두고 지운 것도 여기서 다시 선다.
        String defaultChat = (first ? subSessions.ensureDefaultChat(person, caller.get().name())
                : subSessions.defaultChatOf(person)).orElse(null);
        try {
            List<SessionInfo> page = service.list(person, term, cursor, size);
            boolean more = page.size() > size;
            List<SessionInfo> shown = more ? page.subList(0, size) : page;
            List<SessionInfo> rows = new ArrayList<>(shown);
            Set<String> listed = new HashSet<>();
            shown.forEach(c -> listed.add(c.id()));
            // 첫 쪽은 쪽 밖의 고정·돌고 있는·기다리는 대화도 싣는다 — 화면이 그 구획을 다음 쪽 없이 세운다. next 는 최근 순서 그대로다.
            // 제목 찾기는 좁힌 목록이라 싣지 않는다.
            if (first) {
                service.standing(person).stream().filter(c -> listed.add(c.id())).forEach(rows::add);
                if (defaultChat != null && listed.add(defaultChat)) {
                    service.find(defaultChat, person).ifPresent(rows::add);
                }
            }
            Map<String, Link> links = subSessions.links(rows.stream().map(SessionInfo::id).toList());
            Map<String, SubSessions.Doing> doing = subSessions.doing(rows, person);
            return ResponseEntity.ok(new SessionApi.SessionList(
                    service.shown(rows).stream().map(c -> summary(c, links.get(c.id()), c.id().equals(defaultChat), doing.get(c.id())))
                            .toList(),
                    more ? shown.get(shown.size() - 1).cursor() : null));
        } catch (IllegalArgumentException e) {
            return invalid("cursor is not one this server gave");
        }
    }

    /** 그 사람의 확인할 메시지 — 나중에 온 것부터 모두. 바뀜은 목록 스트림의 신호가 알린다. */
    @GetMapping(PATH + "/sessions/to-check")
    ResponseEntity<?> toCheck(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        return withCaller(auth, caller -> {
            String defaultChat = subSessions.defaultChatOf(caller.person()).orElse(null);
            List<SessionStore.ToCheck> rows = service.toCheck(caller.person(), defaultChat);
            Map<String, SessionApi.ToCheckRoom> between = rooms.toCheck(caller.person(), rows.stream()
                    .map(SessionStore.ToCheck::session).filter(SessionInfo::room).map(SessionInfo::id).toList());
            return ResponseEntity.ok(new SessionApi.ToCheckList(rows.stream()
                    .map(c -> new SessionApi.ToCheckRow(c.session().id(), c.session().title(),
                            c.why().name().toLowerCase(Locale.ROOT), c.at(),
                            c.session().id().equals(defaultChat) ? Boolean.TRUE : null, between.get(c.session().id()), c.from(),
                            c.tagged() ? Boolean.TRUE : null))
                    .toList(), calls.quietHours(caller.person())
                    .map(q -> new SessionApi.QuietHours(q.from().toEpochMilli(), q.to().toEpochMilli())).orElse(null)));
        });
    }

    /** 에이전트가 그 사람을 부른 것 가운데 아직 어느 화면도 맺지 않은 것. */
    @GetMapping(PATH + "/sessions/calls")
    ResponseEntity<?> calls(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        return withCaller(auth, caller -> ResponseEntity.ok(new SessionApi.CallList(calls.open(caller.person()).stream()
                .map(c -> new SessionApi.Call(c.id(), c.sessionId(), c.at().toEpochMilli())).toList())));
    }

    /** 화면 하나가 그 부름을 어떻게 했는지 — 울리는 화면은 하나뿐이다. */
    @PostMapping(PATH + "/sessions/calls/{callId}")
    ResponseEntity<?> answerCall(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                 @PathVariable("callId") String callId,
                                 @RequestBody(required = false) SessionApi.CallAnswer body) {
        return withCaller(auth, caller -> body == null || !PersonCallStore.ANSWERS.contains(body.outcome())
                ? invalid("outcome is one of " + String.join(", ", PersonCallStore.ANSWERS))
                : ResponseEntity.ok(new SessionApi.CallAnswered(calls.answer(caller.person(), callId, body.outcome()))));
    }

    /** 그 사람의 대화 목록 신호 — 목록 줄이 바뀌었을 수 있다·읽음 표시가 앞으로 갔다. 놓친 것은 화면이 목록을 다시 읽어 메운다. */
    @GetMapping(PATH + "/sessions/stream")
    ResponseEntity<?> listStream(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        Optional<Caller> caller = caller(auth);
        if (caller.isEmpty()) {
            return unauthorized();
        }
        SseEmitter emitter = new SseEmitter(0L);
        Feed feed = feeds.list(caller.get().person());
        StandingSink sink = new StandingSink(new SseSink(emitter), identity.standing(auth));
        streams.execute(() -> feed.run(sink));
        return ResponseEntity.ok().contentType(MediaType.TEXT_EVENT_STREAM).header(HttpHeaders.CACHE_CONTROL, "no-cache")
                .body(emitter);
    }

    @PostMapping(path = PATH + "/sessions/{id}/read", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> read(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                           @PathVariable("id") String id,
                           @RequestBody(required = false) SessionApi.ReadRequest body) {
        return withCaller(auth, caller -> ResponseEntity.ok(new SessionApi.ReadMark(service.markRead(id,
                caller.person(), body == null ? null : body.at()))));
    }

    @PostMapping(path = PATH + "/sessions/{id}/pin", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> pin(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                          @PathVariable("id") String id, @RequestBody(required = false) JsonNode body) {
        return withCaller(auth, caller -> ResponseEntity.ok(new SessionApi.PinState(service.pin(id, caller.person(),
                true))));
    }

    @PostMapping(path = PATH + "/sessions/{id}/unpin", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> unpin(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                            @PathVariable("id") String id, @RequestBody(required = false) JsonNode body) {
        return withCaller(auth, caller -> ResponseEntity.ok(new SessionApi.PinState(service.pin(id, caller.person(),
                false))));
    }

    @PostMapping(path = PATH + "/sessions", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> create(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                             @RequestBody SessionApi.SessionCreateRequest body) {
        return withCaller(auth, caller -> {
            SessionInfo created = service.create(caller.person(), caller.name(), body.model(), body.effort(),
                    body.firstMessage(), body.clientRequestId(), body.universeId(), body.orchestrator());
            return ResponseEntity.ok(session(created, service.members(created.id(), caller.person()), caller.person()));
        });
    }

    @GetMapping(PATH + "/sessions/{id}")
    ResponseEntity<?> get(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                          @PathVariable("id") String id) {
        return withCaller(auth, caller -> service.find(id, caller.person())
                .<ResponseEntity<?>>map(c -> ResponseEntity.ok(session(c, service.members(id, caller.person()), caller.person())))
                .orElseGet(SessionController::notFound));
    }

    /** 기본 채팅이 연 서브 세션들 — 기본 채팅의 작업 카드와 작업창이 이것으로 선다. 다른 대화에는 빈 목록이다. */
    @GetMapping(PATH + "/sessions/{id}/sub-sessions")
    ResponseEntity<?> subSessions(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                  @PathVariable("id") String id,
                                  @RequestParam(value = "search", required = false) String search,
                                  @RequestParam(value = "limit", required = false) Integer limit) {
        return withCaller(auth, caller -> service.find(id, caller.person())
                .<ResponseEntity<?>>map(c -> ResponseEntity.ok(subSessions.list(id, caller.person(), search,
                        limit == null ? null : pageSize(limit))))
                .orElseGet(SessionController::notFound));
    }

    /** 그 대화의 입력창 위에 설 카드들. 바뀜은 그 대화의 스트림과 목록 스트림의 신호가 알린다. */
    @GetMapping(PATH + "/sessions/{id}/waiting-cards")
    ResponseEntity<?> waitingCards(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                   @PathVariable("id") String id) {
        return cardsOf(auth, id, person -> subSessions.waitingCards(id, person), false);
    }

    /** 기본 채팅에 섰다가 사람이 답한 다른 대화의 카드들 — 대화에 남는 기록이다. */
    @GetMapping(PATH + "/sessions/{id}/answered-cards")
    ResponseEntity<?> answeredCards(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                    @PathVariable("id") String id) {
        return cardsOf(auth, id, person -> subSessions.answeredCards(id, person), true);
    }

    private ResponseEntity<?> cardsOf(String auth, String id, Function<String, List<SubSessions.Handed>> read,
                                      boolean answered) {
        return withCaller(auth, caller -> service.find(id, caller.person())
                .<ResponseEntity<?>>map(c -> ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store")
                        .body(new SessionApi.CardList(read.apply(caller.person()).stream()
                                .map(h -> sessionCard(h, answered)).toList())))
                .orElseGet(SessionController::notFound));
    }

    private static SessionApi.SessionCard sessionCard(SubSessions.Handed h, boolean answered) {
        SessionStore.HandedCard card = h.card();
        // 기다리지 않은 질문의 답은 그 대화에 사람의 말로 선다 — 여기에는 그 말이 없으므로 카드가 싣는다.
        Entry entry = answered && card.entry() instanceof Entry.Question q && q.async() ? q.waitedOn() : card.entry();
        return new SessionApi.SessionCard(card.sessionId(), card.workflowId(), h.about(),
                card.trigger() ? Boolean.TRUE : null, card.at(),
                Wire.entry(entry, answered, answered ? "completed" : "running", null, card.visibility(), false, false,
                        answered ? card.at() : null),
                h.asked() == null ? null : new SessionApi.AskedBy(h.asked().by(), h.asked().reason(), h.asked().before(),
                        h.asked().decides() ? Boolean.TRUE : null));
    }

    @PostMapping(path = PATH + "/sessions/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> rename(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                             @PathVariable("id") String id, @RequestBody SessionApi.SessionRenameRequest body) {
        return withCaller(auth, caller -> {
            service.rename(id, caller.person(), body.title());
            return service.find(id, caller.person())
                    .<ResponseEntity<?>>map(c -> ResponseEntity.ok(session(c, service.members(id, caller.person()), caller.person())))
                    .orElseGet(SessionController::notFound);
        });
    }

    @GetMapping(PATH + "/sessions/{id}/entries")
    ResponseEntity<?> entries(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                              @PathVariable("id") String id,
                            @RequestParam(value = "before", required = false) String before,
                            @RequestParam(value = "limit", required = false) Integer limit) {
        return withCaller(auth, caller -> {
            if (service.find(id, caller.person()).isEmpty()) {
                return notFound();
            }
            try {
                Map<String, String> names = store.memberNames(id);
                boolean showsSql = sqlFloor.admits(caller.person(), id);
                List<StoredEntry> storedList = store.entries(id, caller.person(), before, pageSize(limit));
                List<String> entryIds = new ArrayList<>();
                List<JsonNode> out = new ArrayList<>();
                for (StoredEntry stored : storedList) {
                    JsonNode entry = Wire.entry(stored.entry(), stored.completed(), stored.workflowStatus(),
                            new Entries.Author(stored.authorKind(), stored.authorId(), names.get(stored.authorId())),
                            Wire.REQUESTER.equals(stored.visibility()) ? Wire.REQUESTER : null, showsSql,
                            stored.retracted(), stored.at());
                    if (entry != null) {
                        out.add(entry);
                        JsonNode eid = entry.get("id");
                        if (eid != null && eid.isTextual()) {
                            entryIds.add(eid.asText());
                        }
                    }
                }
                Map<String, List<MessageReactions.ReactionItem>> byEntry = reactions.reactionsFor(id, entryIds, caller.person());
                if (!byEntry.isEmpty()) {
                    for (JsonNode node : out) {
                        if (node instanceof ObjectNode obj) {
                            JsonNode eid = obj.get("id");
                            List<MessageReactions.ReactionItem> items = eid == null ? null : byEntry.get(eid.asText());
                            if (items != null && !items.isEmpty()) {
                                obj.set("reactions", Wire.MAPPER.valueToTree(toSessionReactions(items, names)));
                            }
                        }
                    }
                }
                return ResponseEntity.ok(new SessionApi.EntryPage(out));
            } catch (IllegalArgumentException e) {
                return invalid("before is not an entry of this session");
            }
        });
    }

    @PostMapping(path = PATH + "/sessions/{id}/messages", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> messages(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                               @PathVariable("id") String id, @RequestBody SessionApi.MessageRequest body) {
        return withCaller(auth, caller -> {
            SessionApi.WithoutPcNames without = pcFiles.get().hideWindowNames() ? body.withoutPcNames() : null;
            SessionService.Said said = service.say(id, caller.person(), without == null ? body.text() : without.text(), body.clientRequestId(),
                    body.attachments(), Boolean.TRUE.equals(body.appScreen()), body.screen(),
                    without == null ? body.spoken() : without.spoken(), body.edits());
            return ResponseEntity.ok(new SessionApi.MessageResponse(said.workflowId(), said.mode(), without == null ? null : without.text()));
        });
    }

    /** 남긴 말의 한 토막 — 화면을 새로 연 뒤 기록하던 회의를 이어서 끝낼 때 읽는다. */
    @GetMapping(PATH + "/sessions/{id}/voice-talks/{talkId}")
    ResponseEntity<?> voiceTalk(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                @PathVariable("id") String id, @PathVariable("talkId") String talkId) {
        return withCaller(auth, caller -> ResponseEntity.ok(Wire.voiceTalk(service.voiceTalk(id, caller.person(), talkId),
                new Entries.Author(Member.PERSON, caller.person(), null))));
    }

    /** 화면이 보이스로 들은 말을 남긴다 — 말이 이어지는 동안 같은 {@code talkId} 로 지금까지의 글을 통째로 다시 보낸다. */
    @PostMapping(path = PATH + "/sessions/{id}/voice-talks/{talkId}", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> keepVoiceTalk(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                    @PathVariable("id") String id, @PathVariable("talkId") String talkId,
                                    @RequestBody SessionApi.VoiceTalkRequest body) {
        return withCaller(auth, caller -> {
            boolean isWithout = body.withoutPcNames() != null && pcFiles.get().hideWindowNames();
            service.keepVoiceTalk(id, caller.person(), talkId, isWithout ? body.withoutPcNames() : body.lines());
            return ResponseEntity.ok(Map.of());
        });
    }

    @PostMapping(path = PATH + "/sessions/{id}/words/withdraw", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> withdraw(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                               @PathVariable("id") String id, @RequestBody SessionApi.WithdrawRequest body) {
        return withCaller(auth, caller -> ResponseEntity.ok(new SessionApi.WithdrawResponse(
                service.withdraw(id, caller.person(), body.text()))));
    }

    @PostMapping(path = PATH + "/sessions/{id}/words/send-now", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> sendNow(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                              @PathVariable("id") String id, @RequestBody(required = false) JsonNode body) {
        return withCaller(auth, caller -> ResponseEntity.ok(new SessionApi.SendNowResponse(service.sendNow(id, caller.person()))));
    }

    @GetMapping(PATH + "/sessions/{id}/background")
    ResponseEntity<?> background(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                 @PathVariable("id") String id) {
        return withCaller(auth, caller -> {
            BackgroundTask.Running running = service.backgroundTasks(id, caller.person());
            return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store").body(new SessionApi.BackgroundWork(
                    running.tasks().stream().map(t -> new SessionApi.BackgroundTask(t.id(), t.kind(), t.title(), t.agent(),
                            t.workflow(), t.startedAt(), t.tokens(), t.toolCalls(), t.lastTool(), t.summary(), t.detail()))
                            .toList(), running.unlisted() == 0 ? null : running.unlisted()));
        });
    }

    @PostMapping(path = PATH + "/sessions/{id}/background/stop", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> stopBackground(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                     @PathVariable("id") String id, @RequestBody SessionApi.StopBackgroundRequest body) {
        return withCaller(auth, caller -> {
            SessionService.StoppedWork done = service.stopBackground(id, caller.person(), body.taskIds());
            return ResponseEntity.ok(new SessionApi.StopBackgroundResponse(done.stopped(), done.notRunning(), done.failed()));
        });
    }

    @PostMapping(path = PATH + "/sessions/{id}/messages/{entryId}/reactions", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> reactMessage(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                   @PathVariable("id") String id,
                                   @PathVariable("entryId") String entryId,
                                   @RequestBody SessionApi.ReactRequest body) {
        return withCaller(auth, caller -> {
            SubSessions.Reacted done = subSessions.react(id, caller.person(), entryId, body == null ? null : body.emoji(),
                    body == null ? null : body.add());
            return ResponseEntity.ok(new SessionApi.ReactResponse(true,
                    toSessionReactions(done.reactions(), store.memberNames(id)), done.readSessions()));
        });
    }

    private static List<SessionApi.Reaction> toSessionReactions(List<MessageReactions.ReactionItem> items,
                                                                Map<String, String> names) {
        if (items == null || items.isEmpty()) {
            return List.of();
        }
        return items.stream().map(r -> new SessionApi.Reaction(
                r.emoji(),
                r.userIds().size(),
                r.mine() ? Boolean.TRUE : null,
                r.userIds().stream().map(u -> new SessionApi.ReactionPerson(u, names.getOrDefault(u, u))).toList()
        )).toList();
    }

    // 질문 고치기의 앞 절반 — 고친 문장은 여기 실리지 않고 /messages 로 간다(실행을 여는 자리는 하나다).
    @PostMapping(path = PATH + "/sessions/{id}/messages/{entryId}/retract", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> retract(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                              @PathVariable("id") String id, @PathVariable("entryId") String entryId,
                              @RequestBody(required = false) JsonNode body) {
        return withCaller(auth, caller -> {
            SessionStore.Retraction done = service.retract(id, caller.person(), entryId);
            return ResponseEntity.ok(new SessionApi.RetractResponse(done.messages(), done.workflows()));
        });
    }

    @PostMapping(path = PATH + "/sessions/{id}/workflows/{workflowId}/share", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> share(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                            @PathVariable("id") String id, @PathVariable("workflowId") String workflowId,
                            @RequestBody(required = false) JsonNode body) {
        return withCaller(auth, caller -> ResponseEntity.ok(new SessionApi.ShareResponse(
                service.share(id, caller.person(), workflowId))));
    }

    @GetMapping(PATH + "/sessions/{id}/workflows/{workflowId}/nodes/{nodeId}/tables/{n}")
    ResponseEntity<?> table(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                            @PathVariable("id") String id, @PathVariable("workflowId") String workflowId,
                            @PathVariable("nodeId") String nodeId, @PathVariable("n") int n,
                            @RequestParam(value = "offset", required = false) Integer offset,
                            @RequestParam(value = "limit", required = false) Integer limit) {
        return withCaller(auth, caller -> ResponseEntity.ok(service.tablePage(id, caller.person(),
                sqlFloor.admits(caller.person(), id), workflowId, nodeId, n, offset == null ? 0 : Math.max(0, offset),
                tableLimit(limit))));
    }

    // Tool Screen — 이 호출이 낸 결과와 지금 그 도구에 붙은 화면. 도구를 다시 부르지 않는다.
    @GetMapping(PATH + "/sessions/{id}/workflows/{workflowId}/nodes/{nodeId}/tool-screen")
    ResponseEntity<?> toolScreen(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                 @PathVariable("id") String id, @PathVariable("workflowId") String workflowId,
                                 @PathVariable("nodeId") String nodeId,
                                 @RequestParam(value = "head", required = false) boolean head) {
        return withCaller(auth, caller -> ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(service.toolScreen(id, caller.person(), workflowId, nodeId, head)));
    }

    // 주소는 Canvas 문서의 것을 함께 쓴다 — 까닭은 canvasFrame 에 있다. 맡길 수 있는 사람은 그 결과를 받는 사람이다.
    @PostMapping(path = PATH + "/sessions/{id}/workflows/{workflowId}/nodes/{nodeId}/tool-screen/frame",
            consumes = MediaType.TEXT_HTML_VALUE)
    ResponseEntity<?> toolScreenFrame(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
            @PathVariable("id") String id, @PathVariable("workflowId") String workflowId,
            @PathVariable("nodeId") String nodeId, @RequestBody(required = false) byte[] body) {
        return withCaller(auth, caller -> {
            service.toolScreen(id, caller.person(), workflowId, nodeId, true);
            return handFrame(caller.person(), body);
        });
    }

    @PostMapping(path = PATH + "/sessions/{id}/workflows/{workflowId}/nodes/{nodeId}/tool-screen/failure",
            consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> toolScreenFailure(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
            @PathVariable("id") String id, @PathVariable("workflowId") String workflowId,
            @PathVariable("nodeId") String nodeId, @RequestBody SessionApi.ToolScreenFailure body) {
        return withCaller(auth, caller -> {
            service.toolScreenFailed(id, caller.person(), workflowId, nodeId, body.version());
            return ResponseEntity.noContent().build();
        });
    }

    // ===== 작업 공간의 데이터 =====

    // 작업 공간의 읽기 — 붙은 데이터 서버가 앱이 부른다고, 아무것도 바꾸지 않는다고 밝힌 도구를 부른 사람으로 부른다. 쿼리의 칸은 그
    // 도구의 입력 schema 가 밝힌 것만 받는다(workflowId 는 이 면의 것 — 감사에 남을 이 Session 의 Workflow 다).
    @GetMapping(PATH + "/sessions/{id}/data/{tool}")
    ResponseEntity<?> dataLookup(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                 @PathVariable("id") String id, @PathVariable("tool") String tool,
                                 @RequestParam MultiValueMap<String, String> query) {
        return withCaller(auth, caller -> {
            Map<String, List<String>> args = new LinkedHashMap<>(query);
            List<String> workflowId = args.remove("workflowId");
            String workflow = workflowId == null ? null : workflowId.stream().filter(w -> w != null && !w.isBlank())
                    .findFirst().orElse(null);
            return ResponseEntity.ok(service.lookup(id, caller.person(), sqlFloor.admits(caller.person(), id), workflow,
                    tool, args));
        });
    }

    // 문장 실행 — SQL 을 받는다고 밝힌 인자가 있는 도구에 문장 하나, 또는 앞 쪽이 준 이어 읽기 하나를 보낸다. 문장은 화면이 쓴다 — 이
    // 면은 문장을 짓지 않는다(표 미리보기의 SELECT 도 화면의 것이다). 이어 읽기는 cursor 하나만이다 — 데이터 서버가 sql 과 함께 준
    // cursor 를 거절하고, cursor 는 그 사람에게 서명돼 있다.
    @PostMapping(path = PATH + "/sessions/{id}/data/{tool}", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> dataRun(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                              @PathVariable("id") String id, @PathVariable("tool") String tool,
                              @RequestBody(required = false) SessionApi.SqlRunRequest body) {
        return withCaller(auth, caller -> {
            String sql = body == null ? null : blankToNull(body.sql());
            String cursor = body == null ? null : blankToNull(body.cursor());
            if (body != null && body.table() != null) {
                return invalid("table is not taken: send the statement to run as sql");
            }
            if ((sql == null) == (cursor == null)) {
                return invalid("exactly one of sql and cursor is required");
            }
            return ResponseEntity.ok(service.runSql(id, caller.person(), blankToNull(body.workflowId()), tool, sql,
                    cursor));
        });
    }

    // 화면 도구 — 붙은 데이터 서버가 앱이 부른다고 밝힌 도구를 화면이 부른 사람으로 부른다. 인자는 그 도구의 입력 schema 가 정한다.
    @PostMapping(path = PATH + "/sessions/{id}/screen/{tool}", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> screenRun(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                @CookieValue(value = AuthCookies.LOGIN, required = false) String login,
                                @PathVariable("id") String id, @PathVariable("tool") String tool,
                                @RequestBody(required = false) SessionApi.ScreenRequest body) {
        return withCaller(auth, caller -> ResponseEntity.ok(service.screen(id, caller.person(),
                sqlFloor.admits(caller.person(), id), loginSession(login, caller.person()),
                body == null ? null : blankToNull(body.workflowId()), tool, body == null ? null : body.arguments())));
    }

    // 도구의 화면 — 붙은 데이터 서버의 어느 도구가 자기 화면으로 밝힌 MCP Apps 자원을 그 서버에서 읽어 준다. 이 면은 그 본문을 해석하지 않는다.
    @GetMapping(PATH + "/sessions/{id}/ui-resource")
    ResponseEntity<?> uiResource(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                 @PathVariable("id") String id, @RequestParam(value = "uri", required = false) String uri) {
        return withCaller(auth, caller -> ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(service.uiResource(id, caller.person(), uri)));
    }

    // 주소는 Canvas 문서의 것을 함께 쓴다 — 까닭은 canvasFrame 에 있다. 파일이 아니라 대화의 화면이라 참가자면 맡긴다.
    @PostMapping(path = PATH + "/sessions/{id}/ui-resource/frame", consumes = MediaType.TEXT_HTML_VALUE)
    ResponseEntity<?> uiResourceFrame(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                      @PathVariable("id") String id, @RequestBody(required = false) byte[] body) {
        return withCaller(auth, caller -> {
            service.requireScreenReader(id, caller.person());
            return handFrame(caller.person(), body);
        });
    }

    // 파일 — 도구의 결과가 낸 resource_link 를 부른 사람의 토큰으로 읽어 그대로 흘린다. 답의 결과는 화면의 자리(node·table)로만
    // 가리키고, 파일은 이 면 어디에도 남지 않는다. 받는 것은 읽기지만 인자(문장·필터)가 쿼리에 담기지 않아 POST 다.
    @PostMapping(path = PATH + "/sessions/{id}/screen/{tool}/file", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> screenFile(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                 @PathVariable("id") String id, @PathVariable("tool") String tool,
                                 @RequestBody(required = false) SessionApi.ScreenRequest body) {
        return withCaller(auth, caller -> {
            SessionService.ScreenFile file = service.screenFile(id, caller.person(), sqlFloor.admits(caller.person(), id),
                    body == null ? null : blankToNull(body.workflowId()), tool, body == null ? null : body.arguments());
            MediaType type;
            try {
                type = file.mimeType() == null ? MediaType.APPLICATION_OCTET_STREAM : MediaType.parseMediaType(file.mimeType());
            } catch (IllegalArgumentException e) {
                type = MediaType.APPLICATION_OCTET_STREAM;
            }
            return ResponseEntity.ok()
                    .contentType(type)
                    .contentLength(file.bytes().length)
                    .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                            .filename(file.name(), StandardCharsets.UTF_8).build().toString())
                    .header("X-Content-Type-Options", "nosniff")
                    .header(HttpHeaders.CACHE_CONTROL, "no-store")
                    .body(file.bytes());
        });
    }

    // 조회 목적은 그것을 고른 브라우저 로그인이 든다 — 그 로그인 쿠키가 부른 사람의 살아 있는 세션을 가리킬 때만 그 세션이다.
    private String loginSession(String cookie, String person) {
        LoginSessions sessions = loginSessions.getIfAvailable();
        return cookie == null || sessions == null ? null : sessions.liveSessionOf(cookie, person).orElse(null);
    }

    // 화면 도구의 물음에 대한 부른 사람의 답 — 같은 도구·인자로 그 물음의 token·state 를 실어 보낸다. 물음을 받은 사람만 답한다.
    @PostMapping(path = PATH + "/sessions/{id}/screen/{tool}/answer", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> screenAnswer(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                   @CookieValue(value = AuthCookies.LOGIN, required = false) String login,
                                   @PathVariable("id") String id, @PathVariable("tool") String tool,
                                   @RequestBody(required = false) SessionApi.ScreenAnswerRequest body) {
        return withCaller(auth, caller -> ResponseEntity.ok(service.screenAnswer(id, caller.person(),
                sqlFloor.admits(caller.person(), id), loginSession(login, caller.person()), tool, body)));
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    @PostMapping(path = PATH + "/sessions/{id}/members", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> addMember(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                @PathVariable("id") String id, @RequestBody SessionApi.MemberAddRequest body) {
        return withCaller(auth, caller -> ResponseEntity.ok(member(service.addMember(id, caller.person(), body))));
    }

    @PostMapping(path = PATH + "/sessions/{id}/members/{memberId}/delete",
            consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> removeMember(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                   @PathVariable("id") String id, @PathVariable("memberId") String memberId,
                                   @RequestBody(required = false) JsonNode body) {
        return withCaller(auth, caller -> {
            service.removeMember(id, caller.person(), memberId);
            return ResponseEntity.ok(new SessionApi.EmptyRequest());
        });
    }

    @PostMapping(path = PATH + "/sessions/{id}/answers", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> answers(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                              @PathVariable("id") String id, @RequestBody SessionApi.AnswerRequest body) {
        return withCaller(auth, caller -> {
            if (body.questionId() == null || body.answer() == null || !body.answer().isTextual()) {
                return invalid("questionId and a text answer are required");
            }
            List<Answer.Part> parts = body.answers() == null ? List.of() : body.answers().stream()
                    .map(a -> a == null ? new Answer.Part(List.of(), null) : new Answer.Part(a.selected(), a.text()))
                    .toList();
            Answer answer = Answer.ofCard(body.answer().asText(), parts);
            if (AskCards.isAsk(body.questionId())) {
                askCards.answer(id, caller.person(), body.questionId(), answer, Boolean.TRUE.equals(body.passes()));
            } else {
                service.answer(id, caller.person(), body.questionId(), answer);
            }
            return ResponseEntity.ok(new SessionApi.EmptyRequest());
        });
    }

    @PostMapping(path = PATH + "/sessions/{id}/asks/open", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> openAsk(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                              @PathVariable("id") String id, @RequestBody SessionApi.AskOpenRequest body) {
        return withCaller(auth, caller -> body.questionId() == null ? invalid("questionId is required")
                : ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store")
                        .body(opened(askDecisions.open(id, caller.person(), body.questionId()))));
    }

    @PostMapping(path = PATH + "/sessions/{id}/asks/decide", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> decideAsk(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                @PathVariable("id") String id, @RequestBody SessionApi.AskDecisionRequest body) {
        return withCaller(auth, caller -> {
            boolean approves = "approve".equals(body.decision());
            Map<String, Object> content = formContent(body.content());
            if (body.questionId() == null || !approves && !"reject".equals(body.decision()) || content == null) {
                return invalid("questionId, a decision of approve or reject and the form's values are required");
            }
            return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store")
                    .body(opened(askDecisions.decide(id, caller.person(), body.questionId(),
                            new AskDecisions.Press(body.token(), body.state(), approves, content))));
        });
    }

    private static SessionApi.AskOpened opened(AskDecisions.Opened o) {
        return new SessionApi.AskOpened(o.card() == null ? null
                : Wire.entry(o.card(), false, "running"), o.token(), o.state(),
                o.message(), o.ended() ? Boolean.TRUE : null);
    }

    /** 요청의 form 칸 값을 옮긴다 — 칸마다 글·수·참거짓 하나. 한도를 넘거나 다른 꼴이 있으면 null — 받지 않는다. */
    private static Map<String, Object> formContent(Map<String, Object> given) {
        if (given == null || given.isEmpty()) {
            return Map.of();
        }
        if (given.size() > MAX_FORM_FIELDS) {
            return null;
        }
        for (Map.Entry<String, Object> e : given.entrySet()) {
            Object v = e.getValue();
            boolean fits = v instanceof String text ? text.length() <= MAX_FORM_STRING
                    : v instanceof Number || v instanceof Boolean;
            if (e.getKey() == null || !fits) {
                return null;
            }
        }
        return new LinkedHashMap<>(given);
    }

    /** 요청의 비밀 칸 값을 옮긴다. 값이 비었거나 한도를 넘으면 null — 받지 않는다. */
    private static CardSecrets cardSecrets(Map<String, String> given) {
        if (given == null || given.isEmpty()) {
            return CardSecrets.NONE;
        }
        for (Map.Entry<String, String> e : given.entrySet()) {
            String v = e.getValue();
            if (e.getKey() == null || v == null || v.isEmpty() || v.length() > CardSecrets.MAX_LENGTH) {
                return null;
            }
        }
        return new CardSecrets(given);
    }

    // 카드의 form 이 받는 만큼이다(ConfirmForm) — 그 이상은 카드가 그리지 않는다.
    private static final int MAX_FORM_FIELDS = 16;
    private static final int MAX_FORM_STRING = 2000;

    @PostMapping(path = PATH + "/sessions/{id}/decisions", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> decisions(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                @PathVariable("id") String id, @RequestBody SessionApi.DecisionRequest body) {
        return withCaller(auth, caller -> {
            Decision decision = "approve".equals(body.decision()) ? Decision.APPROVE
                    : "reject".equals(body.decision()) ? Decision.REJECT : null;
            if (body.confirmationId() == null || decision == null) {
                return invalid("confirmationId and decision (approve|reject) are required");
            }
            CardSecrets secrets = cardSecrets(body.secrets());
            if (secrets == null) {
                return invalid("secrets must be non-empty strings of at most " + CardSecrets.MAX_LENGTH + " characters");
            }
            Map<String, Object> content = formContent(body.content());
            if (content == null) {
                return invalid("content must be at most " + MAX_FORM_FIELDS + " fields, each a string of at most "
                        + MAX_FORM_STRING + " characters, a number or a boolean");
            }
            DecisionResult result = null;
            try {
                result = service.decide(id, caller.person(), body.confirmationId(), decision, secrets, content,
                        body.text());
            } finally {
                // 승인되어 브로커가 받은 비밀은 대기 중인 도구 스레드(ToolGate)가 쓴 뒤 비운다.
                // 여기서 비우면 도구 스레드가 읽기 전에 값이 사라진다.
                if (result == null || !result.accepted() || decision != Decision.APPROVE) {
                    secrets.clear();
                }
            }
            if (result.accepted()) {
                List<SessionApi.IssuedValue> issued = result.issued().isEmpty() ? null : result.issued().entrySet()
                        .stream().map(e -> new SessionApi.IssuedValue(e.getKey(), e.getValue())).toList();
                return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store")
                        .body(new SessionApi.Decided(issued));
            }
            // 소유자가 아닌 사람의 결정은 없는 확인과 같은 답이다 — 확인이 있다는 것도 알리지 않는다.
            HttpStatus status = "confirmation.notFound".equals(result.code()) || "auth.forbidden".equals(result.code())
                    ? HttpStatus.NOT_FOUND : HttpStatus.CONFLICT;
            String code = "auth.forbidden".equals(result.code()) ? "confirmation.notFound" : result.code();
            return error(status, code, result.said() == null ? "the confirmation cannot be decided" : result.said());
        });
    }

    // 카드가 내건 새 그림 — 아직 어디에도 저장되지 않은 것이라 카드가 기다리는 동안 그 카드의 주인에게만 준다.
    @GetMapping(PATH + "/sessions/{id}/confirmations/{confirmationId}/pictures/{field}")
    ResponseEntity<?> cardPicture(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                  @PathVariable("id") String id, @PathVariable("confirmationId") String confirmationId,
                                  @PathVariable("field") String field) {
        return withCaller(auth, caller -> {
            Optional<CardEdits.Picture> picture = service.cardEdits(id, caller.person(), confirmationId)
                    .flatMap(e -> e.proposed(field));
            if (picture.isEmpty()) {
                return error(HttpStatus.NOT_FOUND, "confirmation.notFound", "no such picture on a card waiting here");
            }
            // SVG 는 주소로 바로 열면 문서다 — 스크립트도 바깥 요청도 하지 못하게 가둔다.
            return ResponseEntity.ok().contentType(MediaType.parseMediaType(picture.get().mediaType()))
                    .header(HttpHeaders.CACHE_CONTROL, "no-store")
                    .header("X-Content-Type-Options", "nosniff")
                    .header("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; img-src data:; sandbox")
                    .body(picture.get().bytes());
        });
    }

    // 본문이 그림 그대로다. 올린 것은 승인할 때까지 카드의 것이고 대화의 파일이 되지 않는다.
    @PostMapping(path = PATH + "/sessions/{id}/confirmations/{confirmationId}/pictures/{field}",
            consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    ResponseEntity<?> putCardPicture(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                     @PathVariable("id") String id, @PathVariable("confirmationId") String confirmationId,
                                     @PathVariable("field") String field, @RequestParam("name") String name,
                                     HttpServletRequest request) throws IOException {
        InputStream body = request.getInputStream();
        try {
            byte[] bytes = body.readNBytes(Pictures.MAX_BYTES + 1);
            return withCaller(auth, caller -> {
                Optional<CardEdits> edits = service.cardEdits(id, caller.person(), confirmationId);
                if (edits.isEmpty()) {
                    return error(HttpStatus.CONFLICT, DecisionResult.ELSEWHERE.code(), "that card does not wait here");
                }
                try {
                    return ResponseEntity.ok(new SessionApi.CardPicture(edits.get().put(field, name, bytes)));
                } catch (CardEdits.Refused e) {
                    return error(HttpStatus.BAD_REQUEST, e.code(), e.getMessage());
                }
            });
        } finally {
            drain(body);
        }
    }

    @PostMapping(path = PATH + "/sessions/{id}/model", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> model(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                            @PathVariable("id") String id,
                            @RequestBody(required = false) SessionApi.SessionModelRequest body) {
        return withCaller(auth, caller -> {
            service.chooseModel(id, caller.person(), body == null ? null : body.model(),
                    body == null ? null : body.effort());
            return ResponseEntity.ok(new SessionApi.EmptyRequest());
        });
    }

    @PostMapping(path = PATH + "/sessions/{id}/orchestrator", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> orchestrator(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                   @PathVariable("id") String id,
                                   @RequestBody(required = false) SessionApi.SessionOrchestratorRequest body) {
        return withCaller(auth, caller -> {
            service.chooseOrchestrator(id, caller.person(), body == null ? null : body.orchestrator());
            return ResponseEntity.ok(new SessionApi.EmptyRequest());
        });
    }

    @PostMapping(path = PATH + "/sessions/{id}/interrupt", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> interrupt(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                @PathVariable("id") String id, @RequestBody(required = false) JsonNode body,
                                @RequestAttribute(value = ForwardFilter.STOP_UNANSWERED, required = false) Boolean unanswered) {
        return withCaller(auth, caller -> {
            if (Boolean.TRUE.equals(unanswered)) {
                service.noteStop(id, caller.person());
                return error(HttpStatus.GATEWAY_TIMEOUT, ForwardFilter.ANSWER_LOST_CODE, ForwardFilter.ANSWER_LOST);
            }
            service.interrupt(id, caller.person());
            return ResponseEntity.ok(new SessionApi.EmptyRequest());
        });
    }

    @PostMapping(path = PATH + "/sessions/{id}/nodes/{nodeId}/stop", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> stopTool(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                               @PathVariable("id") String id, @PathVariable("nodeId") String nodeId,
                               @RequestBody(required = false) JsonNode body) {
        return withCaller(auth, caller -> {
            service.interruptTool(id, caller.person(), nodeId);
            return ResponseEntity.ok(new SessionApi.EmptyRequest());
        });
    }

    @PostMapping(path = PATH + "/sessions/{id}/delete", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> delete(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                             @PathVariable("id") String id, @RequestBody(required = false) JsonNode body) {
        return withCaller(auth, caller -> {
            service.delete(id, caller.person());
            return ResponseEntity.ok(new SessionApi.EmptyRequest());
        });
    }

    // ===== 작업 공간의 파일 =====

    @GetMapping(PATH + "/sessions/{id}/files")
    ResponseEntity<?> files(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                            @PathVariable("id") String id) {
        return withCaller(auth, caller -> withFiles(() -> ResponseEntity.ok(fileList(id, caller.person(),
                service.files(id, caller.person())))));
    }

    // 본문이 파일 그대로다 — multipart 를 쓰지 않는다. 동영상까지 받으므로 메모리에 올리지 않고 흘려 받는다. 상한은 첨부의 것(CW-I21)이다.
    // 같은 이름은 비켜 둔다 — 덮는 것은 사람이 Canvas 의 저장 창에서 덮어쓰기를 골라 overwrite 를 실은 때만이다.
    @PostMapping(path = PATH + "/sessions/{id}/files", consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    ResponseEntity<?> upload(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                             @PathVariable("id") String id, @RequestParam("name") String name,
                             @RequestParam(value = "overwrite", defaultValue = "false") boolean overwrite,
                             HttpServletRequest request) throws IOException {
        InputStream body = request.getInputStream();
        try {
            return withCaller(auth, caller -> withFiles(() -> ResponseEntity.ok(fileList(id, caller.person(),
                    service.upload(id, caller.person(), name, overwrite, body, request.getContentLengthLong())))));
        } finally {
            drain(body);
        }
    }

    // 읽다 만 본문을 두고 답하면 서버가 연결을 끊어, 보내던 쪽은 거절의 까닭 대신 끊긴 연결을 본다. 끝없이 읽지는 않는다.
    static void drain(InputStream body) {
        byte[] chunk = new byte[64 * 1024];
        try {
            long left = UNREAD_BODY_MAX;
            for (int n; left > 0 && (n = body.read(chunk)) != -1; ) {
                left -= n;
            }
        } catch (IOException e) {
            log.debug("upload body ended early: {}", e.toString());
        }
    }

    // 앱 목록의 가져오기가 고른 파일 하나 — 첨부가 아니라 첨부의 상한을 거치지 않고, 가져오기가 읽는 상한이 한도다(QAP-C18).
    @PostMapping(path = PATH + "/sessions/{id}/files/app", consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    ResponseEntity<?> uploadAppFile(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                    @PathVariable("id") String id, @RequestParam("name") String name,
                                    @RequestBody(required = false) byte[] body) {
        return withCaller(auth, caller -> withFiles(() -> ResponseEntity.ok(fileList(id, caller.person(),
                service.uploadAppFile(id, caller.person(), name, body)))));
    }

    // 사람이 Canvas 에서 고친 파일을 저장한다. version 은 고치기 시작한 판(content 응답의 머리)이고, 그 사이 바뀌었으면 쓰지 않고 409 로 답한다.
    @PostMapping(path = PATH + "/sessions/{id}/files/edited", consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    ResponseEntity<?> saveEdited(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                 @PathVariable("id") String id, @RequestParam("name") String name,
                                 @RequestParam("version") String version, HttpServletRequest request) throws IOException {
        InputStream body = request.getInputStream();
        try {
            return withCaller(auth, caller -> withFiles(() -> {
                try {
                    SessionWorkspaceService.Entry saved = service.saveEdited(id, caller.person(), name, version, body);
                    return ResponseEntity.ok().header(FILE_VERSION, SessionWorkspaceService.versionOf(saved))
                            .body(fileList(id, caller.person(), List.of(saved)));
                } catch (SessionWorkspaceService.ChangedSinceRead e) {
                    return error(HttpStatus.CONFLICT, "file.changed", e.getMessage());
                }
            }));
        } finally {
            drain(body);
        }
    }

    // 올린 파일 하나를 대화에서 뺀다 — 화면이 첨부 칩을 내릴 때 부른다. 쓰기라 POST 다.
    @PostMapping(path = PATH + "/sessions/{id}/files/delete")
    ResponseEntity<?> removeUpload(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                   @PathVariable("id") String id, @RequestParam("name") String name) {
        return withCaller(auth, caller -> withFiles(() -> ResponseEntity.ok(fileList(id, caller.person(),
                service.removeUpload(id, caller.person(), name)))));
    }

    @GetMapping(PATH + "/sessions/{id}/files/content")
    ResponseEntity<?> fileContent(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                  @PathVariable("id") String id, @RequestParam("name") String name) {
        return withCaller(auth, caller -> withFiles(() -> {
            Optional<Path> file = service.file(id, caller.person(), name);
            if (file.isEmpty()) {
                return error(HttpStatus.NOT_FOUND, "file.notFound", "no such file");
            }
            Path path = file.get();
            String fileName = path.getFileName().toString();
            return ResponseEntity.ok()
                    .contentType(WorkspaceMediaTypes.of(fileName))
                    .contentLength(Files.size(path))
                    .header(FILE_VERSION, SessionWorkspaceService.versionOf(path))
                    .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                            .filename(fileName, StandardCharsets.UTF_8).build().toString())
                    .header("X-Content-Type-Options", "nosniff")
                    .body(new FileSystemResource(path));
        }));
    }

    @GetMapping(PATH + "/sessions/{id}/files/preview")
    ResponseEntity<?> filePreview(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                  @PathVariable("id") String id, @RequestParam("name") String name) {
        return withCaller(auth, caller -> withFiles(() -> {
            Optional<Path> file = service.file(id, caller.person(), name);
            return file.isEmpty() ? error(HttpStatus.NOT_FOUND, "file.notFound", "no such file")
                    : PreviewResponses.of(previews, file.get());
        }));
    }

    // 페이지는 에이전트가 쓴 글이다 — 화면은 sandbox 된 frame 에 그리고, 이 응답은 그 frame 밖으로 나가는 길(네트워크·같은 출처)을
    // 열지 않는다.
    @GetMapping(PATH + "/sessions/{id}/canvas")
    ResponseEntity<?> canvas(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                             @PathVariable("id") String id, @RequestParam("name") String name) {
        return withCaller(auth, caller -> withFiles(() -> {
            return pageOf(service.canvasPage(id, caller.person(), name));
        }));
    }

    // 첨부한 페이지 — 남이 쓴 글이라 화면은 말을 걸 수 없는 frame 에 그린다.
    @GetMapping(PATH + "/sessions/{id}/files/page")
    ResponseEntity<?> filePage(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                               @PathVariable("id") String id, @RequestParam("name") String name,
                               @RequestParam(value = "lang", required = false) String lang) {
        return withCaller(auth, caller -> withFiles(() -> {
            try {
                return pageOf(service.attachedPage(id, caller.person(), name, lang));
            } catch (PreviewException e) {
                return PreviewResponses.refused(e, 0);
            }
        }));
    }

    private static ResponseEntity<?> pageOf(Optional<CanvasPages.Page> page) {
        if (page.isEmpty()) {
            return error(HttpStatus.NOT_FOUND, "file.notFound", "no such file");
        }
        return ResponseEntity.ok()
                .contentType(new MediaType(MediaType.TEXT_HTML, StandardCharsets.UTF_8))
                .header("Content-Security-Policy", CANVAS_POLICY)
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header(LEFT_OUT, String.valueOf(page.get().leftOut()))
                .body(page.get().html());
    }

    // 페이지가 부르지만 너무 커서 싣지 못한 곁 파일의 수.
    private static final String LEFT_OUT = "X-Quring-Left-Out";

    // 사람이 Canvas 의 저장 단추를 눌렀다 — 에이전트의 SaveAsApp 과 같은 저장이고, 누른 것이 사람의 결정이라 확인 카드가 없다.
    @PostMapping(path = PATH + "/sessions/{id}/canvas/app", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> canvasApp(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                @PathVariable("id") String id, @RequestBody SessionApi.CanvasAppInput body) {
        return withCaller(auth, caller -> withFiles(() -> ResponseEntity.ok(
                service.saveCanvasAsApp(id, caller.person(), body))));
    }

    // Canvas 에 열린 초안의 페이지가 부른 읽기 — 페이지는 네트워크가 없어 화면이 대신 싣고, 무엇을 부를 수 있는지는 여기서 정한다.
    @PostMapping(path = PATH + "/sessions/{id}/canvas/tool-calls", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> canvasToolCall(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                     @PathVariable("id") String id, @RequestBody SessionApi.CanvasToolCall body) {
        return withCaller(auth, caller -> ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(service.callFromCanvas(id, caller.person(), body.name(), body.arguments())));
    }

    // 고친 것을 저장할 때 그대로 돌려받는다(files/edited 의 version).
    static final String FILE_VERSION = "X-Quring-File-Version";

    private static final String CANVAS_POLICY = "sandbox allow-scripts; default-src 'none'; style-src 'unsafe-inline'; "
            + "script-src 'unsafe-inline'; img-src data:; font-src data:; connect-src 'none'; form-action 'none'; "
            + "base-uri 'none'; frame-ancestors 'self'";

    // 화면이 srcdoc 으로 그리면 셸의 정책(script-src 'self')을 물려받아 페이지의 script 가 돌지 않는다 — 문서를 여기 맡기고 받은
    // 주소를 frame 의 src 로 건다. 맡기는 것은 인증된 주인만이고, 꺼내는 주소는 토큰 하나로 한 번만 연다(frame 의 탐색은 Authorization
    // 을 싣지 못한다).
    @PostMapping(path = PATH + "/sessions/{id}/canvas-frames", consumes = MediaType.TEXT_HTML_VALUE)
    ResponseEntity<?> canvasFrame(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                  @PathVariable("id") String id, @RequestBody(required = false) byte[] body) {
        return withCaller(auth, caller -> {
            service.requireCanvasOwner(id, caller.person());
            return handFrame(caller.person(), body);
        });
    }

    private ResponseEntity<?> handFrame(String person, byte[] body) {
        if (body == null || body.length == 0) {
            return invalid("the page is the request body");
        }
        Optional<String> token;
        try {
            token = frames.put(person, new String(body, StandardCharsets.UTF_8));
        } catch (IllegalArgumentException e) {
            return error(HttpStatus.PAYLOAD_TOO_LARGE, "canvas.tooLarge", e.getMessage());
        }
        if (token.isEmpty()) {
            return error(HttpStatus.TOO_MANY_REQUESTS, "canvas.busy", "too many pages are waiting to be opened");
        }
        return ResponseEntity.ok(new SessionApi.CanvasFrame(PATH + "/canvas-frames/" + token.get()));
    }

    @GetMapping(PATH + "/canvas-frames/{token}")
    ResponseEntity<?> canvasFrameDocument(@PathVariable("token") String token) {
        Optional<String> page = frames.take(token);
        if (page.isEmpty()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).contentType(MediaType.APPLICATION_JSON)
                    .header(HttpHeaders.CACHE_CONTROL, "no-store")
                    .body(new ErrorEnvelope("canvas.notFound", "no such page", null, null));
        }
        return ResponseEntity.ok()
                .contentType(new MediaType(MediaType.TEXT_HTML, StandardCharsets.UTF_8))
                .header("Content-Security-Policy", CANVAS_POLICY)
                .header("X-Content-Type-Options", "nosniff")
                .header("Referrer-Policy", "no-referrer")
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(page.get());
    }

    @FunctionalInterface
    private interface FileHandler {
        ResponseEntity<?> handle() throws IOException;
    }

    // 작업 공간의 거절(상한·이름)은 사람에게 그대로 보이고, 입출력 실패는 거처의 경로를 가린 이유만 보인다.
    private ResponseEntity<?> withFiles(FileHandler handler) {
        try {
            return handler.handle();
        } catch (NoRoomException e) {
            return error(HttpStatus.INSUFFICIENT_STORAGE, "file.noRoom", e.getMessage());
        } catch (IllegalArgumentException e) {
            return error(HttpStatus.BAD_REQUEST, "file.invalid", service.fileFailure(e));
        } catch (IOException | RuntimeException e) {
            if (e instanceof SessionService.Rejected rejected) {
                throw rejected;
            }
            log.warn("session file request failed: {}", e.toString());
            return error(HttpStatus.INTERNAL_SERVER_ERROR, "file.failed", service.fileFailure(e));
        }
    }

    // 사람이 올린 파일에는 attached 가 선다 — 화면이 첨부 칩으로 되살릴 것과 agent 가 만든 것·올린 문서에서 뽑은 글을 가른다.
    private SessionApi.FileList fileList(String id, String person, List<SessionWorkspaceService.Entry> entries)
            throws IOException {
        Set<String> attached = service.attachmentNames(id, person);
        Set<String> partly = service.partlyUnpacked(id, person);
        return new SessionApi.FileList(entries.stream().map(e -> new SessionApi.FileItem(e.name(), e.sizeBytes(),
                e.modifiedAt().toEpochMilli(), attached.contains(e.name()) ? Boolean.TRUE : null,
                partly.contains(e.name()) ? Boolean.TRUE : null,
                attached.contains(e.name()) && service.shownReduced(id, person, e.name()) ? Boolean.TRUE : null)).toList());
    }

    // ===== 스트림 =====

    @GetMapping(path = PATH + "/sessions/{id}/stream")
    ResponseEntity<?> stream(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                             @RequestHeader(value = "Last-Event-ID", required = false) String lastEventId,
                             @RequestHeader(value = "Quring-Recent-Turns", required = false, defaultValue = "0") int turns,
                             @PathVariable("id") String id) {
        Optional<Caller> caller = caller(auth);
        if (caller.isEmpty()) {
            return unauthorized();
        }
        Optional<Feed> feed = feeds.conversation(caller.get().person(), id, afterSeq(lastEventId), turns);
        if (feed.isEmpty()) {
            return notFound();
        }
        SseEmitter emitter = new SseEmitter(0L);
        StandingSink sink = new StandingSink(new SseSink(emitter), identity.standing(auth));
        streams.execute(() -> feed.get().run(sink));
        return ResponseEntity.ok().contentType(MediaType.TEXT_EVENT_STREAM).header(HttpHeaders.CACHE_CONTROL, "no-cache")
                .body(emitter);
    }

    /** 최근 턴부터 받은 스트림이 남긴 앞 — {@code upTo} 는 스트림의 {@code history.earlier} 나 앞 쪽의 {@code earlier}. */
    @GetMapping(PATH + "/sessions/{id}/events")
    ResponseEntity<?> events(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                             @PathVariable("id") String id, @RequestParam("upTo") long upTo,
                             @RequestParam(value = "turns", required = false, defaultValue = "50") int turns) {
        return withCaller(auth, caller -> feeds.earlier(caller.person(), id, upTo, turns)
                .<ResponseEntity<?>>map(page -> ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store").body(page))
                .orElseGet(SessionController::notFound));
    }

    // 모르는 모양의 Last-Event-ID 는 처음부터다 — 이어 받으려다 거절하면 화면이 영영 못 붙는다.
    private static long afterSeq(String lastEventId) {
        try {
            return lastEventId == null ? 0 : Math.max(0, Long.parseLong(lastEventId.strip()));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    // ===== 공통 =====

    @FunctionalInterface
    private interface Handler {
        ResponseEntity<?> handle(Caller caller);
    }

    private ResponseEntity<?> withCaller(String auth, Handler handler) {
        Optional<Caller> caller = caller(auth);
        if (caller.isEmpty()) {
            return unauthorized();
        }
        try {
            return handler.handle(caller.get());
        } catch (SessionService.Rejected e) {
            HttpStatus status = e.code().endsWith(".notFound") ? HttpStatus.NOT_FOUND
                    : "session.sandboxUnavailable".equals(e.code()) ? HttpStatus.SERVICE_UNAVAILABLE
                    : "auth.forbidden".equals(e.code()) || "table.refused".equals(e.code())
                            || "data.refused".equals(e.code()) || "auth.accountUnavailable".equals(e.code())
                            || "inquiryPurpose.required".equals(e.code()) || "ask.refused".equals(e.code())
                            || "universe.notYours".equals(e.code()) || "app.shareForbidden".equals(e.code())
                            ? HttpStatus.FORBIDDEN
                    : "table.unavailable".equals(e.code()) || "data.unavailable".equals(e.code()) ? HttpStatus.BAD_GATEWAY
                    : "session.notRecorded".equals(e.code()) || "words.unsettled".equals(e.code()) ? HttpStatus.SERVICE_UNAVAILABLE
                    : "session.busy".equals(e.code()) || "session.isRoom".equals(e.code()) || "session.agentLimit".equals(e.code())
                            || "workflow.running".equals(e.code()) || "files.unavailable".equals(e.code())
                            || "retract.unsupported".equals(e.code()) || "toolStop.unsupported".equals(e.code())
                            || "session.universeChanged".equals(e.code()) || "room.agentsClosed".equals(e.code())
                            || "confirmation.expired".equals(e.code()) || "ask.closed".equals(e.code())
                            || "inquiryPurpose.alreadyChosen".equals(e.code())
                            || "inquiryPurpose.noLogin".equals(e.code()) || "app.conflict".equals(e.code())
                            ? HttpStatus.CONFLICT : HttpStatus.BAD_REQUEST;
            return error(status, e.code(), e.getMessage());
        }
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ErrorEnvelope> unreadable() {
        return invalid("body is not valid JSON");
    }

    SessionApi.Session session(SessionInfo found, List<Member> members, String person) {
        SessionInfo c = service.shown(List.of(found)).get(0);
        Link link = subSessions.links(List.of(c.id())).get(c.id());
        boolean defaultChat = link == null && subSessions.isDefaultChat(c.id(), person);
        List<SessionApi.SubSession> sub = defaultChat
                ? subSessions.list(c.id(), person, null, null).items()
                : null;
        return new SessionApi.Session(c.id(), c.title(), c.state(), c.updatedAt(), c.unread(),
                members.stream().map(SessionController::member).toList(), service.effort(c.id()), c.answeredAt(),
                c.readAt(), c.pinned() || defaultChat ? Boolean.TRUE : null, service.model(c.id()),
                service.universe(c.id()), service.orchestrator(c.id()), link == null ? null : link.parentSessionId(),
                link == null ? null : link.task(), defaultChat ? Boolean.TRUE : null,
                link == null ? null : link.openedByWorkflowId(), link == null ? null : subSessions.brief(c.id())
                .map(b -> new SessionApi.SessionBrief(b.request(), b.requestFiles().isEmpty() ? null : b.requestFiles(),
                        b.goal(), b.constraints(), b.context(), b.scope(), b.tell())).orElse(null), sub);
    }

    private static SessionApi.SessionSummary summary(SessionInfo c, Link link, boolean defaultChat,
                                                     SubSessions.Doing now) {
        return new SessionApi.SessionSummary(c.id(), c.title(), c.state(), c.updatedAt(), c.unread(),
                c.startedAt(), c.answeredAt(), c.readAt(), c.pinned() || defaultChat ? Boolean.TRUE : null, c.groupId(),
                link == null ? null : link.parentSessionId(), link == null ? null : link.task(),
                defaultChat ? Boolean.TRUE : null, now.status(), now.startedAt(), now.endedAt(), now.doing(), c.saidAt(),
                c.triggerAnsweredAt());
    }

    private static SessionApi.Member member(Member m) {
        return new SessionApi.Member(m.id(), m.kind(), m.name(), m.joinedAt());
    }

    private static int tableLimit(Integer limit) {
        return limit == null || limit < 1 ? DEFAULT_TABLE_PAGE : Math.min(limit, MAX_TABLE_PAGE);
    }

    private static int pageSize(Integer limit) {
        return limit == null || limit < 1 ? DEFAULT_PAGE : Math.min(limit, MAX_PAGE);
    }

    private static ResponseEntity<ErrorEnvelope> unauthorized() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).header(HttpHeaders.WWW_AUTHENTICATE, "Bearer")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new ErrorEnvelope("auth.required", "identity token required", null, null));
    }

    private static ResponseEntity<ErrorEnvelope> notFound() {
        return error(HttpStatus.NOT_FOUND, "session.notFound", "no such session");
    }

    private static ResponseEntity<ErrorEnvelope> invalid(String message) {
        return error(HttpStatus.BAD_REQUEST, "request.invalid", message);
    }

    private static ResponseEntity<ErrorEnvelope> error(HttpStatus status, String code, String message) {
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON)
                .body(new ErrorEnvelope(code, message, null, null));
    }
}
