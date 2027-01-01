package com.daquv.quviagent.store;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiPredicate;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.store.SessionStore.Member;
import com.daquv.quviagent.store.SessionStore.SessionInfo;
import com.daquv.quviagent.store.SessionStore.StoredEntry;
import com.daquv.quviagent.storedvalue.StoredEnum;
import com.daquv.quviagent.storedvalue.StoredValues;
import com.daquv.quviagent.support.PersonTags;

/**
 * 사람의 방 — 1:1·단체방·공지방. AI 대화와 같은 표에 {@code room_kind} 로 갈라 두고, 말은 에이전트를 부르지 않은 Workflow 한 행이다.
 *
 * <p>불변식: 읽는 길은 모두 부른 사람이 지금 참가자인 방만 답한다 — 참가하지 않은 방·나간 방은 없는 방과 같다. 공지방의 참가자인지는
 * 줄만이 아니라 그 순간의 Group 으로 본다({@link #audience}). 방의 차례·읽은 자리는 {@code workflow_seq} 로 센다.
 */
@Component
public class RoomStore {

    public static final int TITLE_MAX = 255;

    private static final String NOTE = "note";
    // 회수하며 떼어 낸 파일의 올린 사람 — 누구의 id 도 아니라 다시 실리지 않는다. 빈 글을 NULL 로 보는 DBMS 가 있어 비우지 않는다.
    private static final String NOBODY = "+recalled";
    private static final int IN_CHUNK = 200;

    /** 방의 종류 — {@link #wire} 가 저장하는 값이자 화면에 나가는 값이다. */
    @StoredEnum
    public enum Kind {
        DIRECT, GROUP, NOTICE,
        /** 더 새 버전이 만든, 이 버전이 모르는 종류 — 목록에 서지 않고 열리지 않는다. */
        UNREAD;

        /** 이 버전이 다루는 종류. */
        static final List<Kind> KNOWN = List.of(DIRECT, GROUP, NOTICE);

        public String wire() {
            return name().toLowerCase(Locale.ROOT);
        }

        static Kind of(String stored) {
            return StoredValues.read(Kind.class, stored == null ? null : stored.toUpperCase(Locale.ROOT));
        }
    }

    /**
     * @param title      붙이지 않았으면 null
     * @param ownerId    방을 만든 사람
     * @param groupId    공지방의 참가자가 따라가는 Group. 다른 방은 null
     * @param agentsRead 에이전트가 읽는 방이다
     * @param updatedAt  마지막 말의 때(epoch ms)
     * @param cursor     이 방 다음 쪽을 여는 값
     * @param people     지금의 사람 참가자, 들어온 순서대로 — 멈춘 계정도 든다. 공지방은 비어 있고 {@code size} 만 있다
     * @param size       지금의 사람 참가자 수 — 멈춘 계정은 세지 않는다
     * @param writer     읽는 사람이 이 방에 쓸 수 있다
     * @param unread     읽는 사람이 읽지 않은 남의 말 수
     * @param answered   읽는 사람이 부른 에이전트의 답이 읽지 않은 채 있다
     * @param state      에이전트의 상태 — {@link SessionStore.SessionInfo#state} 와 같다
     */
    public record Room(String id, Kind kind, String title, String ownerId, Long groupId, boolean agentsRead,
                       long createdAt, long updatedAt, String cursor, List<Member> people, long size, boolean writer,
                       long unread, boolean answered, String state) {
    }

    /** 말과 함께 보낸 파일. */
    public record FileRef(String id, String name, long size) {
    }

    /**
     * 방의 일 — {@code kind} 는 {@code invited | left | agentsClosed | agentsOpened}.
     *
     * @param people 초대한 사람들의 id. 다른 일은 비어 있다
     */
    public record Note(String kind, List<String> people) {

        public static final String INVITED = "invited";
        public static final String LEFT = "left";
        public static final String AGENTS_CLOSED = "agentsClosed";
        public static final String AGENTS_OPENED = "agentsOpened";

        public Note {
            people = people == null ? List.of() : List.copyOf(people);
        }
    }

    /**
     * 방에 차례로 서는 것 하나 — 사람의 말, 읽는 사람에게 보이는 에이전트의 답, 방의 일 가운데 하나다.
     *
     * @param id         말의 id. 방의 일은 그 줄의 id
     * @param seq        방 안의 차례
     * @param authorId   말한 사람·일을 한 사람. 에이전트의 답은 그 답을 부른 사람
     * @param agent      에이전트의 답이다
     * @param text       회수했으면 빈 글
     * @param editedAt   고친 때(epoch ms). 고치지 않았으면 null
     * @param workflowId 에이전트의 턴에 든 말이면 그 턴. 아니면 null
     * @param note       방의 일. 말이면 null
     * @param askerOnly  아직 공유하지 않아 부른 사람만 보는 에이전트의 답이다
     * @param quote      답장이면 원본의 지금 모습. 답장이 아니거나, 답장을 채우지 않는 읽기({@link #page} 밖)면 null
     */
    public record Item(String roomId, String id, int seq, String authorId, boolean agent, String text, long at,
                       Long editedAt, boolean recalled, List<FileRef> files, String workflowId, Note note,
                       boolean askerOnly, Quote quote) {
    }

    /**
     * 답장이 가리키는 원본 — 읽는 때의 원본에서 지어진다.
     *
     * @param messageId 원본의 id
     * @param authorId  사라졌으면 null
     * @param text      원본의 글 전체. 사라졌으면 null
     * @param files     원본에 실린 파일 수
     * @param gone      원본이 회수됐거나 지워졌다
     */
    public record Quote(String messageId, String authorId, String text, int files, boolean gone) {
    }

    /** @param before 앞쪽을 이어 읽을 값. 더 없으면 null */
    public record Page(List<Item> items, Integer before) {
    }

    /** 참가자 한 사람이 어디까지 읽었나 — {@code from} 앞의 말은 들어오기 전의 것이라 세지 않는다. */
    public record Mark(String personId, int from, int read) {

        public boolean waits(int seq) {
            return seq > from && seq > read;
        }
    }

    /** @param workflowId 실은 말의 Workflow. 아직 보내지 않았으면 null */
    public record StoredFile(String id, String roomId, String workflowId, String uploadedBy, String name, long size) {
    }

    /** 공지방 하나를 관리하는 쪽이 보는 모양 — 말은 없다. */
    public record NoticeRoom(String id, String title, Long groupId, List<Member> writers, long size,
                             boolean agentsRead) {
    }

    /** 고치거나 회수한 결과. */
    public enum Change { DONE, NOT_FOUND, NOT_YOURS, CALLED_AGENT, RECALLED }

    private final DbSessionStore store;
    private Predicate<String> roomsClosed = person -> false;
    private final QuringSessionRepository sessions;
    private final QuringSessionMemberRepository members;
    private final QuringWorkflowRepository workflows;
    private final QuringEventRepository events;
    private final QuringRoomFileRepository files;
    private final QuringTexts texts;
    private final TransactionTemplate tx;
    private final Clock clock = Clock.systemUTC();

    RoomStore(DbSessionStore store, QuringSessionRepository sessions, QuringSessionMemberRepository members,
              QuringWorkflowRepository workflows, QuringEventRepository events, QuringRoomFileRepository files,
              QuringTextStoreRepository texts, PlatformTransactionManager transactionManager) {
        this.store = store;
        this.sessions = sessions;
        this.members = members;
        this.workflows = workflows;
        this.events = events;
        this.files = files;
        this.texts = new QuringTexts(texts);
        this.tx = new TransactionTemplate(transactionManager);
    }

    /** 공지방에 그 사람이 지금 드는가를 답하는 곳 — {@code (Group id, 사람)}. 정하지 않으면 아무도 공지방을 읽지 못한다. */
    public void audience(BiPredicate<Long, String> audience) {
        store.audience(audience);
    }

    /** 방이 모두 닫힌 사람 — 참가자 줄이 있어도 그 사람에게는 없는 방이고, 다시 열리면 그대로 돌아온다. */
    public void closedTo(Predicate<String> closed) {
        roomsClosed = closed;
        store.roomsClosed(closed);
    }

    // ===== 읽기 =====

    public Optional<Room> find(String roomId, String person) {
        return tx.execute(status -> sessions.findById(roomId).filter(s -> s.getRoomKind() != null)
                .filter(s -> store.participates(s, person)).flatMap(s -> rooms(List.of(s), person).stream().findFirst()));
    }

    /** 그 id 들 가운데 그 사람이 지금 참가한 방. 순서는 없다. */
    public List<Room> findAll(Collection<String> roomIds, String person) {
        if (roomsClosed.test(person)) {
            return List.of();
        }
        return tx.execute(status -> {
            List<QuringSession> rows = new ArrayList<>();
            chunks(List.copyOf(roomIds)).forEach(chunk -> rows.addAll(sessions.findAllIn(chunk)));
            return rooms(rows.stream().filter(s -> s.getRoomKind() != null && s.getDeletedAt() == null
                    && store.inRoom(s, person)).toList(),
                    person);
        });
    }

    /** 그 사람이 이 방에서 부른 에이전트의 도는 턴 바로 앞의 스트림 번호. 그런 턴이 없으면 빈 값. */
    public Optional<Long> beforeRunningTurn(String roomId, String person) {
        return store.beforeRunningTurn(roomId, person);
    }

    /**
     * 그 사람의 방을 최근에 말이 온 것부터 {@code limit + 1} 개까지.
     *
     * @throws IllegalArgumentException 이 서버가 준 커서가 아니다
     */
    public List<Room> list(String person, String cursor, int limit) {
        LocalDateTime at = DbSessionStore.FAR_FUTURE;
        String after = "";
        if (cursor != null && !cursor.isBlank()) {
            int colon = cursor.indexOf(':');
            try {
                at = DbSessionStore.cursorTime(cursor.substring(0, colon));
                after = cursor.substring(colon + 1);
            } catch (RuntimeException e) {
                throw new IllegalArgumentException("cursor is not one this server gave", e);
            }
        }
        if (roomsClosed.test(person)) {
            return List.of();
        }
        LocalDateTime from = at;
        String afterId = after;
        return tx.execute(status -> rooms(sessions.findRooms(person, from, afterId, PageRequest.of(0, limit + 1))
                .stream().filter(s -> store.inRoom(s, person)).toList(), person));
    }

    private List<Room> rooms(List<QuringSession> all, String person) {
        List<QuringSession> rows = all.stream().filter(s -> Kind.of(s.getRoomKind()) != Kind.UNREAD).toList();
        List<String> ids = rows.stream().map(QuringSession::getSessionId).toList();
        List<String> small = rows.stream().filter(s -> Kind.of(s.getRoomKind()) != Kind.NOTICE)
                .map(QuringSession::getSessionId).toList();
        Map<String, List<Member>> people = new HashMap<>();
        Map<String, Long> unread = new HashMap<>();
        Map<String, QuringSessionMember> own = new HashMap<>();
        List<QuringSessionMember> inside = new ArrayList<>();
        for (List<String> chunk : chunks(small)) {
            members.activeOf(chunk).stream().filter(m -> Member.PERSON.equals(m.getKind())).forEach(inside::add);
        }
        // 계정은 모든 방의 사람을 모아 한 번에 읽는다.
        List<Member> named = store.named(inside.stream().map(DbSessionStore::view).toList());
        for (int i = 0; i < named.size(); i++) {
            people.computeIfAbsent(inside.get(i).getSessionId(), k -> new ArrayList<>()).add(named.get(i));
        }
        for (List<String> chunk : chunks(ids)) {
            workflows.unreadWords(chunk, person).forEach(r -> unread.put((String) r[0], ((Number) r[1]).longValue()));
            members.rowsOf(person, chunk).forEach(m -> own.put(m.getSessionId(), m));
        }
        Map<String, SessionInfo> infos = store.infos(rows, person).stream()
                .collect(Collectors.toMap(SessionInfo::id, i -> i));
        List<Room> out = new ArrayList<>();
        for (QuringSession s : rows) {
            SessionInfo info = infos.get(s.getSessionId());
            Kind kind = Kind.of(s.getRoomKind());
            List<Member> here = people.getOrDefault(s.getSessionId(), List.of());
            QuringSessionMember me = own.get(s.getSessionId());
            out.add(new Room(s.getSessionId(), kind, s.getTitle(), s.getUserId(), s.getAudienceGroupId(),
                    s.getAgentsClosedAt() == null, millis(s.getSessionStart()), millis(s.getUpdatedAt()),
                    DbSessionStore.cursorTime(s.getUpdatedAt()) + ":" + s.getSessionId(), here,
                    kind == Kind.NOTICE ? members.countPeople(s.getSessionId())
                            : here.stream().filter(m -> !m.stopped()).count(),
                    kind != Kind.NOTICE || me != null && me.getWriterAt() != null,
                    unread.getOrDefault(s.getSessionId(), 0L), info.unread(), info.state()));
        }
        return out;
    }

    /** 방마다 마지막 말 — 읽는 사람에게 보이는 것. 말이 없는 방은 빠진다. 부르는 쪽이 그 방들의 참가자임을 이미 보았다. */
    public Map<String, Item> lastWords(Collection<String> roomIds, String person) {
        return tx.execute(status -> {
            List<QuringWorkflow> rows = new ArrayList<>();
            chunks(List.copyOf(roomIds)).forEach(chunk -> rows.addAll(workflows.lastWords(chunk, person)));
            Map<String, Item> out = new HashMap<>();
            standing(rows, person, Map.of()).forEach((workflow, items) -> items.stream().reduce((a, b) -> b)
                    .ifPresent(last -> out.put(last.roomId(), last)));
            return out;
        });
    }

    /**
     * 방의 말과 방의 일을 오래된 것부터 한 쪽 — {@code before} 앞의 것 가운데 가장 나중 {@code limit} 줄이다.
     *
     * @param before {@link Page#before}. 처음이면 null
     * @return 참가자가 아니면 빈 값
     */
    public Optional<Page> page(String roomId, String person, Integer before, int limit) {
        return tx.execute(status -> {
            if (find(roomId, person).isEmpty()) {
                return Optional.<Page>empty();
            }
            List<QuringWorkflow> rows = workflows.placesBefore(roomId, before == null ? Integer.MAX_VALUE : before,
                    PageRequest.of(0, limit + 1));
            boolean more = rows.size() > limit;
            List<QuringWorkflow> shown = new ArrayList<>(more ? rows.subList(0, limit) : rows);
            Integer next = more ? shown.get(shown.size() - 1).getWorkflowSeq() : null;
            Collections.reverse(shown);
            return Optional.of(new Page(standing(shown, person, quotes(shown, person)).values().stream()
                    .flatMap(List::stream).toList(), next));
        });
    }

    /** 그 방의 말 하나 — 참가자에게 보이지 않거나 없으면 빈 값. */
    public Optional<Item> item(String roomId, String person, String messageId) {
        return tx.execute(status -> find(roomId, person).isEmpty() ? Optional.<Item>empty()
                : workflowOf(roomId, messageId).flatMap(w -> items(List.of(w), person).get(w.getWorkflowId()).stream()
                        .filter(i -> i.id().equals(messageId)).findFirst()));
    }

    /**
     * 그 방에서 {@code after} 뒤에 온 남의 말을 먼저 온 것부터 {@code limit} 줄까지 — 에이전트의 답과 회수한 말은 없다.
     *
     * @return 참가자가 아니면 빈 값
     */
    public Optional<List<Item>> othersAfter(String roomId, String person, int after, int limit) {
        return tx.execute(status -> {
            if (find(roomId, person).isEmpty()) {
                return Optional.<List<Item>>empty();
            }
            List<QuringWorkflow> rows = workflows.othersWordsAfter(roomId, person, after, PageRequest.of(0, limit));
            return Optional.of(standing(rows, person, quotes(rows, person)).values().stream().flatMap(List::stream)
                    .filter(i -> repliable(i) && !person.equals(i.authorId())).toList());
        });
    }

    /** 그 사람이 그 방에서 마지막으로 말한 차례 — 말한 적이 없으면 지금의 끝이다. 부르는 쪽이 참가자임을 이미 보았다. */
    public int lastWordsOf(String roomId, String person) {
        return tx.execute(status -> {
            Integer own = workflows.lastWordsOf(roomId, person);
            return own != null ? own : orZero(workflows.lastSeq(roomId));
        });
    }

    // 줄마다 그 차례에 서는 것 — 턴에 보탠 말과 그 뒤의 답은 턴의 줄이 아니라 보탠 말의 줄에 선다.
    private Map<String, List<Item>> standing(List<QuringWorkflow> rows, String person, Map<String, Quote> quotes) {
        Map<String, QuringWorkflow> holders = new LinkedHashMap<>();
        rows.stream().filter(w -> !DbSessionStore.TYPE_JOINED.equals(w.getWorkflowType()))
                .forEach(w -> holders.put(w.getWorkflowId(), w));
        List<String> turns = rows.stream().filter(w -> DbSessionStore.TYPE_JOINED.equals(w.getWorkflowType()))
                .map(QuringWorkflow::getParentWorkflowId).distinct().filter(id -> !holders.containsKey(id)).toList();
        chunks(turns).forEach(chunk -> workflows.findAllById(chunk).forEach(w -> holders.put(w.getWorkflowId(), w)));
        Map<String, List<Item>> held = items(List.copyOf(holders.values()), person, quotes);
        Map<String, List<Item>> out = new LinkedHashMap<>();
        for (QuringWorkflow w : rows) {
            String holder = DbSessionStore.TYPE_JOINED.equals(w.getWorkflowType()) ? w.getParentWorkflowId()
                    : w.getWorkflowId();
            out.put(w.getWorkflowId(), held.getOrDefault(holder, List.of()).stream()
                    .filter(i -> i.seq() == w.getWorkflowSeq()).toList());
        }
        return out;
    }

    // Workflow 마다 그 안에서 이 사람에게 보이는 것. 보관 기간이 지나 글이 없어진 줄은 빈 목록이다.
    private Map<String, List<Item>> items(List<QuringWorkflow> rows, String person) {
        return items(rows, person, Map.of());
    }

    /** @param quotes 원본의 id 마다 그 모습 — {@link #quotes} */
    private Map<String, List<Item>> items(List<QuringWorkflow> rows, String person, Map<String, Quote> quotes) {
        Map<String, List<Item>> out = new LinkedHashMap<>();
        List<String> ids = rows.stream().map(QuringWorkflow::getWorkflowId).toList();
        Map<String, Map<String, String>> bodies = texts.readFields(QuringTexts.WORKFLOW, rows.stream()
                .filter(w -> !DbSessionStore.TYPE_AGENT.equals(w.getWorkflowType()))
                .map(QuringWorkflow::getWorkflowId).toList());
        Map<String, List<FileRef>> attached = new HashMap<>();
        for (List<String> chunk : chunks(ids)) {
            files.ofWorkflows(chunk).forEach(f -> attached.computeIfAbsent(f.getWorkflowId(), k -> new ArrayList<>())
                    .add(new FileRef(f.getFileId(), f.getFileName(), f.getSizeBytes())));
        }
        for (QuringWorkflow w : rows) {
            List<Item> here = new ArrayList<>();
            long at = millis(w.getWorkflowStart());
            Quote quote = w.getReplyToId() == null ? null : quotes.get(w.getReplyToId());
            if (DbSessionStore.TYPE_AGENT.equals(w.getWorkflowType())) {
                List<StoredEntry> entries = store.turnEntries(w.getSessionId(), w.getWorkflowId(), person);
                Map<String, QuringWorkflow> places = places(w.getWorkflowId(), entries);
                int seq = w.getWorkflowSeq();
                for (StoredEntry e : entries) {
                    if (e.entry() instanceof Entry.UserMessage m) {
                        QuringWorkflow place = places.get(DbSessionStore.placeOf(w.getWorkflowId(), m.id()));
                        seq = place == null ? seq : place.getWorkflowSeq();
                        here.add(new Item(w.getSessionId(), m.id(), seq, e.authorId(), false, m.text(),
                                place == null ? at : millis(place.getWorkflowStart()), null, false, m.joined() ? List.of()
                                : attached.getOrDefault(w.getWorkflowId(), List.of()), w.getWorkflowId(), null,
                                false, m.joined() ? null : quote));
                    } else if (e.entry() instanceof Entry.AgentMessage m && e.completed()
                            && m.text() != null && !m.text().isBlank()) {
                        here.add(new Item(w.getSessionId(), m.id(), seq, w.getUserId(), true, m.text(),
                                w.getWorkflowEnd() == null ? at : millis(w.getWorkflowEnd()), null, false, List.of(),
                                w.getWorkflowId(), null, DbSessionStore.onlyRequester(e.visibility()), null));
                    }
                }
            } else if (!DbSessionStore.onlyRequester(w.getVisibility()) || person.equals(w.getUserId())) {
                bodies.getOrDefault(w.getWorkflowId(), Map.of()).forEach((field, body) -> {
                    if (DbSessionStore.TYPE_NOTICE.equals(w.getWorkflowType())) {
                        here.add(new Item(w.getSessionId(), w.getWorkflowId(), w.getWorkflowSeq(), w.getUserId(), false,
                                null, at, null, false, List.of(), null, MessageJson.read(body, Note.class), false,
                                null));
                        return;
                    }
                    MessageJson.SaidBody said = MessageJson.read(body, MessageJson.SaidBody.class);
                    boolean recalled = w.getRecalledAt() != null;
                    here.add(new Item(w.getSessionId(), said.id(), w.getWorkflowSeq(), w.getUserId(), false,
                            recalled ? "" : said.text(), at, w.getEditedAt() == null || recalled ? null
                            : millis(w.getEditedAt()), recalled,
                            recalled ? List.of() : attached.getOrDefault(w.getWorkflowId(), List.of()), null, null, false,
                            recalled ? null : quote));
                });
            }
            out.put(w.getWorkflowId(), here);
        }
        return out;
    }

    // 그 턴에 보탠 말들의 자리 — 자리를 받기 전 버전이 저장한 말은 없고, 그런 말은 앞의 말의 자리에 선다.
    private Map<String, QuringWorkflow> places(String workflowId, List<StoredEntry> entries) {
        List<String> ids = entries.stream().map(StoredEntry::entry)
                .filter(e -> e instanceof Entry.UserMessage m && m.joined())
                .map(e -> DbSessionStore.placeOf(workflowId, e.id())).toList();
        return chunks(ids).stream().flatMap(chunk -> workflows.findAllById(chunk).stream())
                .collect(Collectors.toMap(QuringWorkflow::getWorkflowId, w -> w));
    }

    /** 그 방의 사람들이 어디까지 읽었나 — 부르는 쪽이 참가자임을 이미 보았다. */
    public List<Mark> marks(String roomId) {
        return tx.execute(status -> members.activeOf(List.of(roomId)).stream()
                .filter(m -> Member.PERSON.equals(m.getKind()))
                .map(m -> new Mark(m.getMemberId(), orZero(m.getJoinedSeq()), orZero(m.getReadSeq()))).toList());
    }

    /**
     * 그 사람이 참가한 방의 말 가운데 {@code words} 가 모두 든 것을 나중 것부터 — 대소문자를 가리지 않는다. 회수한 말과 이 사람에게
     * 보이지 않는 답은 찾지 않는다.
     *
     * @param everyRoom 거짓이면 에이전트가 읽는 방만 — 에이전트가 찾는 길은 늘 거짓이다
     * @param scan      훑는 말의 상한 — 넘으면 거기까지에서 찾은 것만이다
     */
    public List<Item> search(String person, List<String> words, boolean everyRoom, int limit, int scan) {
        String longest = words.stream().max((a, b) -> Integer.compare(a.length(), b.length())).orElseThrow();
        String pattern = "%" + likeInJson(longest.toLowerCase(Locale.ROOT)) + "%";
        return tx.execute(status -> {
            List<Item> found = new ArrayList<>();
            Map<String, Boolean> readable = new HashMap<>();
            for (int page = 0; page * IN_CHUNK < scan && found.size() < limit; page++) {
                List<Object[]> rows = workflows.findWords(person, pattern, everyRoom ? 1 : 0,
                        PageRequest.of(page, IN_CHUNK));
                List<String> ids = rows.stream().filter(r -> readable.computeIfAbsent((String) r[1],
                        room -> sessions.findById(room).filter(s -> store.participates(s, person)).isPresent()))
                        .map(r -> (String) r[0]).toList();
                Map<String, QuringWorkflow> byId = ids.isEmpty() ? Map.of() : workflows.findAllIn(ids).stream()
                        .collect(Collectors.toMap(QuringWorkflow::getWorkflowId, w -> w));
                items(ids.stream().map(byId::get).toList(), person).values().forEach(items -> items.stream()
                        .filter(i -> i.text() != null && containsAll(i.text(), words)).forEach(found::add));
                if (rows.size() < IN_CHUNK) {
                    break;
                }
            }
            return found.size() > limit ? List.copyOf(found.subList(0, limit)) : found;
        });
    }

    private static boolean containsAll(String text, List<String> words) {
        // 태그 속의 계정과 별칭은 화면에 없는 글자다 — 보이는 글에서만 찾는다.
        String lower = PersonTags.plain(text).toLowerCase(Locale.ROOT);
        return words.stream().allMatch(w -> lower.contains(w.toLowerCase(Locale.ROOT)));
    }

    // 저장된 말은 JSON 이라 따옴표·역슬래시는 이스케이프된 모양으로 들어 있다.
    static String likeInJson(String word) {
        String json = MessageJson.write(word);
        return json.substring(1, json.length() - 1).replace("!", "!!").replace("%", "!%").replace("_", "!_");
    }

    // ===== 방을 연다 =====

    /** 두 사람의 방의 id — 두 사람에서 정해져, 두 인스턴스가 함께 열어도 기본 키가 하나만 남긴다. */
    public static String directId(String a, String b) {
        String first = a.compareTo(b) <= 0 ? a : b;
        String second = first.equals(a) ? b : a;
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest((first.length() + ":" + first + second).getBytes(StandardCharsets.UTF_8));
            return "d-" + HexFormat.of().formatHex(digest, 0, 20);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * 두 사람의 1:1 을 연다 — 이미 있으면 그 방이다. 여는 사람의 목록에는 바로 서고, 상대의 목록에는 첫 말이 올 때 선다.
     *
     * @param agentsRead 새로 만들 때만 쓴다
     */
    public String openDirect(Member opener, Member other, boolean agentsRead) {
        String id = directId(opener.id(), other.id());
        try {
            tx.executeWithoutResult(status -> {
                if (sessions.findById(id).isEmpty()) {
                    saveRoom(id, Kind.DIRECT, opener.id(), null, null, agentsRead);
                    members.save(row(id, opener, 0));
                    members.save(row(id, other, 0));
                    members.hide(id, other.id(), 0);
                }
            });
        } catch (DataIntegrityViolationException raced) {
            // 다른 쪽이 같은 순간 먼저 열었다 — 그 방이 이 방이다.
            if (tx.execute(status -> sessions.findById(id)).isEmpty()) {
                throw raced;
            }
        }
        tx.executeWithoutResult(status -> members.hide(id, opener.id(), null));
        store.listChanged(List.of(id), null);
        return id;
    }

    /** @param people 만든 사람을 뺀 사람들 */
    public String openGroup(Member owner, List<Member> people, String title, boolean agentsRead) {
        String id = "r-" + UUID.randomUUID();
        tx.executeWithoutResult(status -> {
            saveRoom(id, Kind.GROUP, owner.id(), title, null, agentsRead);
            members.save(row(id, owner, 0));
            people.forEach(p -> members.save(row(id, p, 0)));
        });
        note(id, owner.id(), new Note(Note.INVITED, people.stream().map(Member::id).toList()));
        store.listChanged(List.of(id), null);
        return id;
    }

    public String openNotice(String owner, String title, long groupId, boolean agentsRead) {
        String id = "r-" + UUID.randomUUID();
        tx.executeWithoutResult(status -> saveRoom(id, Kind.NOTICE, owner, title, groupId, agentsRead));
        return id;
    }

    private void saveRoom(String id, Kind kind, String owner, String title, Long groupId, boolean agentsRead) {
        LocalDateTime now = now();
        QuringSession room = QuringSession.builder().sessionId(id).userId(owner)
                .sessionStatus(DbSessionStore.SESSION_ACTIVE).orchestratorAdapter(DbSessionStore.NO_ORCHESTRATOR)
                .orchestratorSessionId(UUID.randomUUID().toString()).now(now).build();
        room.setRoomKind(kind.wire());
        room.setTitle(title);
        room.setAudienceGroupId(groupId);
        room.setAgentsClosedAt(agentsRead ? null : now);
        sessions.save(room);
    }

    private QuringSessionMember row(String roomId, Member person, int joinedSeq) {
        QuringSessionMember m = QuringSessionMember.builder().sessionId(roomId).memberId(person.id())
                .kind(Member.PERSON).displayName(person.name()).joinedAt(now()).build();
        m.setJoinedSeq(joinedSeq);
        return m;
    }
    // 답장의 원본들 — 에이전트의 답과 방의 일은 원본이 되지 못하고, 보이지 않게 된 원본은 사라진 것이다.
    private Map<String, Quote> quotes(List<QuringWorkflow> rows, String person) {
        Map<String, Quote> out = new HashMap<>();
        List<String> originals = rows.stream().map(QuringWorkflow::getReplyToId).filter(Objects::nonNull).distinct()
                .toList();
        if (originals.isEmpty()) {
            return out;
        }
        originals.forEach(id -> out.put(id, new Quote(id, null, null, 0, true)));
        Set<String> holders = new HashSet<>();
        for (List<String> chunk : chunks(originals)) {
            events.findOf(rows.get(0).getSessionId(), chunk).forEach(e -> holders.add(e.getWorkflowId()));
        }
        for (List<String> chunk : chunks(List.copyOf(holders))) {
            items(workflows.findAllById(chunk), person).values().stream().flatMap(List::stream)
                    .filter(i -> out.containsKey(i.id()) && repliable(i))
                    .forEach(i -> out.put(i.id(), new Quote(i.id(), i.authorId(), i.text(), i.files().size(), false)));
        }
        return out;
    }

    /** 답장할 수 있는 말 — 회수하지 않은 사람의 말이다. */
    public static boolean repliable(Item i) {
        return i.note() == null && !i.agent() && !i.recalled();
    }

    // ===== 말 =====

    /** 답장이 아닌 말. */
    public Optional<String> say(String roomId, String person, String text, List<String> fileIds) {
        return say(roomId, person, text, fileIds, null);
    }

    /**
     * 말을 남긴다 — 말한 사람은 거기까지 읽은 것이다.
     *
     * @param fileIds 이 사람이 이 방에 올리고 아직 보내지 않은 파일
     * @param replyTo 답장이면 이 방의 원본의 id — 부르는 쪽이 {@link #repliable} 을 본 뒤다. 아니면 null
     * @return 남긴 말의 id. 실을 수 없는 파일이 있으면 빈 값이고 아무것도 남지 않는다
     */
    public Optional<String> say(String roomId, String person, String text, List<String> fileIds, String replyTo) {
        Map<String, QuringRoomFile> sent = new LinkedHashMap<>();
        tx.executeWithoutResult(status -> fileIds.forEach(id -> files.findById(id).ifPresent(f -> sent.put(id, f))));
        if (sent.size() != fileIds.size()) {
            return Optional.empty();
        }
        Entry.UserMessage message = new Entry.UserMessage("m-" + UUID.randomUUID(), text, false, person, sent.values()
                .stream().map(f -> new Entry.Attached(f.getFileName(), f.getSizeBytes())).toList());
        String workflowId;
        try {
            workflowId = store.postWords(roomId, message, null, workflow -> {
                if (replyTo != null) {
                    workflows.markReply(workflow, replyTo);
                }
                int seq = 0;
                for (String file : fileIds) {
                    if (files.attach(file, roomId, person, workflow, seq++) == 0) {
                        throw new NotAttachable();
                    }
                }
            });
        } catch (NotAttachable e) {
            return Optional.empty();
        }
        int seq = tx.execute(status -> workflows.findById(workflowId)).map(QuringWorkflow::getWorkflowSeq).orElse(0);
        advance(roomId, person, seq);
        return Optional.of(message.id());
    }

    private static final class NotAttachable extends RuntimeException {
        NotAttachable() {
            super(null, null, false, false);
        }
    }

    /** 그 사람이 한 말 하나의 글을 바꾼다. 아래의 말은 그대로다. */
    public Change edit(String roomId, String person, String messageId, String text) {
        return change(roomId, person, messageId, (w, said) -> store.rewriteWords(roomId, w.getWorkflowId(),
                new Entry.UserMessage(said.id(), text, false, person, said.attachments()), w.getVisibility(),
                () -> requireLive(workflows.markEdited(w.getWorkflowId(), now()))));
    }

    /**
     * 그 사람이 한 말 하나를 거둔다 — 글과 파일 줄이 사라지고 자리만 남는다. 파일의 바이트는 {@code detached} 로 받은 쪽이 지운다.
     *
     * @param detached 떼어 낸 파일이 담긴다 — 지우지 못하고 멈춰도 보내지 않은 파일의 정리가 거둔다
     */
    public Change recall(String roomId, String person, String messageId, List<StoredFile> detached) {
        return change(roomId, person, messageId, (w, said) -> store.rewriteWords(roomId, w.getWorkflowId(),
                new Entry.UserMessage(said.id(), "", false, person), w.getVisibility(), () -> {
                    requireLive(workflows.markRecalled(w.getWorkflowId(), now()));
                    detached.clear();
                    for (QuringRoomFile f : files.ofWorkflows(List.of(w.getWorkflowId()))) {
                        detached.add(view(f));
                        f.setWorkflowId(null);
                        f.setUploadedBy(NOBODY);
                        f.setCreatedAt(w.getWorkflowStart());
                        files.save(f);
                    }
                }));
    }

    private interface Rewrite {
        void run(QuringWorkflow workflow, MessageJson.SaidBody said);
    }

    private static final class AlreadyRecalled extends RuntimeException {
        AlreadyRecalled() {
            super(null, null, false, false);
        }
    }

    private static void requireLive(int changed) {
        if (changed == 0) {
            throw new AlreadyRecalled();
        }
    }

    private Change change(String roomId, String person, String messageId, Rewrite rewrite) {
        QuringWorkflow w = tx.execute(status -> find(roomId, person).isEmpty() ? null
                : workflowOf(roomId, messageId).orElse(null));
        if (w == null || DbSessionStore.TYPE_NOTICE.equals(w.getWorkflowType())) {
            return Change.NOT_FOUND;
        }
        if (!person.equals(w.getUserId())) {
            return Change.NOT_YOURS;
        }
        if (!DbSessionStore.TYPE_POSTED.equals(w.getWorkflowType())) {
            return Change.CALLED_AGENT;
        }
        if (w.getRecalledAt() != null) {
            return Change.RECALLED;
        }
        String body = tx.execute(status -> texts.read(QuringTexts.WORKFLOW, w.getWorkflowId(), messageId));
        if (body == null) {
            return Change.NOT_FOUND;
        }
        try {
            rewrite.run(w, MessageJson.read(body, MessageJson.SaidBody.class));
        } catch (AlreadyRecalled e) {
            return Change.RECALLED;
        }
        return Change.DONE;
    }

    private Optional<QuringWorkflow> workflowOf(String roomId, String messageId) {
        return events.findOf(roomId, List.of(messageId)).stream().findFirst()
                .flatMap(e -> workflows.findById(e.getWorkflowId()))
                // 방의 일은 사건이 없다 — 그 id 가 곧 줄의 id 다.
                .or(() -> workflows.findById(messageId).filter(w -> roomId.equals(w.getSessionId())
                        && DbSessionStore.TYPE_NOTICE.equals(w.getWorkflowType())));
    }

    /**
     * 읽은 자리를 앞으로 옮긴다 — 뒤로는 가지 않는다.
     *
     * @param messageId 읽은 마지막 말. null 이면 지금 있는 말까지
     * @return 참가자가 아니거나 그런 말이 없으면 거짓
     */
    public boolean read(String roomId, String person, String messageId) {
        Integer seq = tx.execute(status -> find(roomId, person).isEmpty() ? null
                : messageId == null ? Integer.valueOf(workflows.maxWorkflowSeq(roomId))
                : workflowOf(roomId, messageId).map(w -> items(List.of(w), person).get(w.getWorkflowId()).stream()
                        .filter(i -> i.id().equals(messageId)).findFirst().map(Item::seq)
                        .orElse(w.getWorkflowSeq())).orElse(null));
        if (seq == null) {
            return false;
        }
        advance(roomId, person, seq);
        return true;
    }

    private void advance(String roomId, String person, int seq) {
        // 에이전트의 답은 seq 가 아니라 끝난 때로 안 읽음을 가른다.
        store.spoke(roomId, person);
        boolean moved = Boolean.TRUE.equals(tx.execute(status -> members.advanceReadSeq(roomId, person, seq) > 0));
        if (!moved) {
            return;
        }
        // 공지방은 말한 사람에게 읽은 수를 밀어 주지 않는다 — 한 사람이 읽을 때마다 모든 참가자의 줄을 고치게 된다.
        if (tx.execute(status -> sessions.findById(roomId)).map(s -> Kind.NOTICE.wire().equals(s.getRoomKind()))
                .orElse(false)) {
            store.listFeed().changed(tx.execute(status -> members.findOne(roomId, person)).stream().toList());
        } else {
            store.listChanged(List.of(roomId), null);
        }
    }

    // ===== 사람과 방의 모양 =====

    /** 단체방에 사람을 더한다. 이미 있는 사람은 그대로다. @return 새로 든 사람의 id */
    public List<String> addPeople(String roomId, String inviter, List<Member> people) {
        List<String> added = tx.execute(status -> people.stream().filter(p -> enter(roomId, p, null)).map(Member::id)
                .toList());
        if (!added.isEmpty()) {
            note(roomId, inviter, new Note(Note.INVITED, added));
            store.announceMembersChanged(roomId, null);
        }
        return added;
    }

    // 이미 참가자면 거짓. 들어오기 전의 말은 읽을 수 있지만 안 읽음은 아니다.
    private boolean enter(String roomId, Member person, LocalDateTime writerAt) {
        QuringSessionMember row = members.findOne(roomId, person.id()).orElse(null);
        if (row != null && row.getLeftAt() == null) {
            return false;
        }
        int seq = workflows.maxWorkflowSeq(roomId);
        if (row == null) {
            row = row(roomId, person, seq);
        } else {
            store.departed(roomId, person.id(), SessionDepartures.ACTOR);
            row.setLeftAt(null);
            row.setJoinedAt(now());
            row.setJoinedSeq(seq);
            row.setDisplayName(person.name());
        }
        row.setWriterAt(writerAt);
        members.save(row);
        members.resetRead(roomId, person.id());
        return true;
    }

    /** 단체방에서 나간다 — 남은 사람들에게 나갔다는 줄이 남는다. */
    public boolean leave(String roomId, String person) {
        // 줄을 먼저 남긴다 — 마지막 사람이 나가면 방이 숨는다.
        note(roomId, person, new Note(Note.LEFT, null));
        return store.removePerson(roomId, person);
    }

    /** 1:1 을 그 사람의 목록에서만 지운다 — 새 말이 오면 다시 나온다. */
    public void hide(String roomId, String person) {
        tx.executeWithoutResult(status -> {
            int seq = workflows.maxWorkflowSeq(roomId);
            members.advanceReadSeq(roomId, person, seq);
            members.hide(roomId, person, seq);
        });
        store.listFeed().changed(tx.execute(status -> members.findOne(roomId, person)).stream().toList());
    }

    /** @param title null 이면 이름을 뗀다 */
    public void title(String roomId, String title) {
        tx.executeWithoutResult(status -> sessions.findById(roomId).ifPresent(s -> {
            s.setTitle(title);
            sessions.save(s);
        }));
        store.announceMembersChanged(roomId, null);
    }

    /** 에이전트가 이 방을 읽는지를 바꾸고 방에 표시를 남긴다. @return 이미 그 상태면 거짓 */
    public boolean agentsRead(String roomId, String person, boolean read) {
        boolean changed = tx.execute(status -> read ? sessions.openToAgents(roomId)
                : sessions.closeToAgents(roomId, now())) > 0;
        if (changed) {
            note(roomId, person, new Note(read ? Note.AGENTS_OPENED : Note.AGENTS_CLOSED, null));
            store.announceMembersChanged(roomId, null);
        }
        return changed;
    }

    /** 그 방이 부를 오케스트레이터와 에이전트 참가자를 세운다 — 이미 섰으면 그대로다. */
    public void callable(String roomId, String adapter, String agentName) {
        tx.executeWithoutResult(status -> sessions.assignOrchestrator(roomId, adapter, DbSessionStore.NO_ORCHESTRATOR));
        try {
            store.addAgent(roomId, agentName);
        } catch (SessionStore.AgentLimitException already) {
            // 앞서 부른 방이다.
        }
    }

    private void note(String roomId, String actor, Note note) {
        store.noteInRoom(roomId, actor, NOTE, MessageJson.write(note));
    }

    // ===== 공지방 =====

    public List<NoticeRoom> noticeRooms() {
        return tx.execute(status -> sessions.noticeRooms().stream().map(this::notice).toList());
    }

    public Optional<NoticeRoom> noticeRoom(String roomId) {
        return tx.execute(status -> sessions.findById(roomId).filter(s -> s.getDeletedAt() == null
                && Kind.NOTICE.wire().equals(s.getRoomKind())).map(this::notice));
    }

    private NoticeRoom notice(QuringSession s) {
        return new NoticeRoom(s.getSessionId(), s.getTitle(), s.getAudienceGroupId(),
                store.named(members.writersOf(s.getSessionId()).stream().map(DbSessionStore::view).toList()),
                members.countPeople(s.getSessionId()), s.getAgentsClosedAt() == null);
    }

    /** 공지방의 이름과 따라갈 Group 을 바꾼다. 참가자는 {@link #sync} 가 맞춘다. */
    public void changeNotice(String roomId, String title, long groupId) {
        tx.executeWithoutResult(status -> sessions.findById(roomId).ifPresent(s -> {
            s.setTitle(title);
            s.setAudienceGroupId(groupId);
            sessions.save(s);
        }));
    }

    /**
     * 공지방의 참가자 줄을 {@code people}(id → 이름)에 맞춘다 — 빠진 사람은 나가고 쓰기 권한도 잃는다. 방에 표시는 남기지 않는다.
     *
     * @param writers 쓸 사람을 이 사람들로 바꾼다. null 이면 쓸 사람은 그대로다
     * @return 줄이 바뀌었으면 참
     */
    public boolean sync(String roomId, Map<String, String> people, Set<String> writers) {
        boolean[] changed = {false};
        List<String> gone = new ArrayList<>();
        try {
            tx.executeWithoutResult(status -> {
                Map<String, QuringSessionMember> here = members.activeOf(List.of(roomId)).stream()
                        .filter(m -> Member.PERSON.equals(m.getKind()))
                        .collect(Collectors.toMap(QuringSessionMember::getMemberId, m -> m));
                here.values().stream().filter(m -> !people.containsKey(m.getMemberId())).forEach(m -> {
                    m.setLeftAt(now());
                    m.setWriterAt(null);
                    members.save(m);
                    store.departed(roomId, m.getMemberId(), SessionDepartures.ACTOR);
                    gone.add(m.getMemberId());
                });
                people.forEach((id, name) -> {
                    boolean writes = writers != null && writers.contains(id);
                    QuringSessionMember m = here.get(id);
                    if (m == null) {
                        changed[0] |= enter(roomId, new Member(id, Member.PERSON, name, 0), writes ? now() : null);
                    } else if (writers != null && writes != (m.getWriterAt() != null)) {
                        m.setWriterAt(writes ? now() : null);
                        members.save(m);
                        changed[0] = true;
                    }
                });
            });
        } catch (DataIntegrityViolationException raced) {
            // 다른 인스턴스가 같은 사람을 같은 순간 들였다 — 남은 것은 다음 맞추기가 거둔다.
            return true;
        }
        gone.forEach(person -> store.announceMembersChanged(roomId, person));
        if (changed[0]) {
            store.announceMembersChanged(roomId, null);
        }
        return changed[0] || !gone.isEmpty();
    }

    /** 그 사람의 공지방 줄만 그 사람의 지금 Group 에 맞춘다 — 목록을 읽기 전에 부른다. */
    public void syncPerson(Member person, Set<Long> groups) {
        List<String> left = new ArrayList<>();
        List<String> entered = new ArrayList<>();
        try {
            tx.executeWithoutResult(status -> {
                for (QuringSession s : sessions.noticeRooms()) {
                    boolean belongs = groups.contains(s.getAudienceGroupId());
                    QuringSessionMember row = members.findOne(s.getSessionId(), person.id())
                            .filter(m -> m.getLeftAt() == null).orElse(null);
                    if (belongs && row == null) {
                        enter(s.getSessionId(), person, null);
                        entered.add(s.getSessionId());
                    } else if (!belongs && row != null) {
                        row.setLeftAt(now());
                        row.setWriterAt(null);
                        members.save(row);
                        store.departed(s.getSessionId(), person.id(), SessionDepartures.ACTOR);
                        left.add(s.getSessionId());
                    }
                }
            });
        } catch (DataIntegrityViolationException raced) {
            return;
        }
        left.forEach(id -> store.announceMembersChanged(id, person.id()));
        entered.forEach(id -> store.announceMembersChanged(id, null));
    }

    // ===== 파일 =====

    public StoredFile addFile(String roomId, String person, String name, long size) {
        QuringRoomFile saved = tx.execute(status -> files.save(QuringRoomFile.builder()
                .fileId("f-" + UUID.randomUUID()).sessionId(roomId).uploadedBy(person).fileName(name).sizeBytes(size)
                .createdAt(now()).build()));
        return view(saved);
    }

    /** 에이전트를 부른 말의 파일을 그 턴에 매단다 — 이미 다른 말에 실린 것은 그대로다. */
    public void attachToTurn(String roomId, String person, String workflowId, List<String> fileIds) {
        tx.executeWithoutResult(status -> {
            int seq = 0;
            for (String file : fileIds) {
                files.attach(file, roomId, person, workflowId, seq++);
            }
        });
    }

    /** 그 방의 파일 — 말에 실린 것은 참가자 누구나, 아직 보내지 않은 것은 올린 사람만. */
    public Optional<StoredFile> file(String roomId, String person, String fileId) {
        return tx.execute(status -> find(roomId, person).isEmpty() ? Optional.<StoredFile>empty()
                : files.findById(fileId).filter(f -> roomId.equals(f.getSessionId()))
                        .filter(f -> f.getWorkflowId() != null || person.equals(f.getUploadedBy()))
                        .map(RoomStore::view));
    }

    /** 보내지 않은 채 {@code before} 앞에 올라온(또는 회수하며 떼어 낸) 파일. */
    public List<StoredFile> unsentFiles(Instant before, int limit) {
        return tx.execute(status -> files.unsentBefore(LocalDateTime.ofInstant(before, ZoneOffset.UTC),
                PageRequest.of(0, limit)).stream().map(RoomStore::view).toList());
    }

    public void forgetFiles(Collection<String> fileIds) {
        for (List<String> chunk : chunks(List.copyOf(fileIds))) {
            tx.executeWithoutResult(status -> files.deleteAllIn(chunk));
        }
    }

    private static StoredFile view(QuringRoomFile f) {
        return new StoredFile(f.getFileId(), f.getSessionId(), f.getWorkflowId(), f.getUploadedBy(), f.getFileName(),
                f.getSizeBytes());
    }

    // ===== 공통 =====

    private static List<List<String>> chunks(List<String> ids) {
        List<List<String>> out = new ArrayList<>();
        for (int from = 0; from < ids.size(); from += IN_CHUNK) {
            out.add(ids.subList(from, Math.min(from + IN_CHUNK, ids.size())));
        }
        return out;
    }

    private static int orZero(Integer seq) {
        return seq == null ? 0 : seq;
    }

    private static long millis(LocalDateTime utc) {
        return utc.toInstant(ZoneOffset.UTC).toEpochMilli();
    }

    private LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    }
}
