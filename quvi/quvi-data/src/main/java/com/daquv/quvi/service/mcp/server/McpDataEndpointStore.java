package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.entity.DataEndpointShareTarget;
import com.daquv.quvi.entity.DataEndpointToolName;
import com.daquv.quvi.entity.DataEndpointVisibility;
import com.daquv.quvi.entity.SavedSql;
import com.daquv.quvi.entity.SavedSqlSource;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.DataEndpointShareTargetRepository;
import com.daquv.quvi.repository.DataEndpointToolNameRepository;
import com.daquv.quvi.repository.SavedSqlRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.savedsql.SavedSqlBindingService;
import com.daquv.quvi.service.user.UserDeletionParticipant;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Data Endpoint — {@code source=ENDPOINT} 인 Saved SQL 행 하나다. 그 행이 소유자·SQL·실행 소스·시각을 들고, endpoint 만의 값(밖에서
 * 부르는 id, 도구 이름·제목·설명, 쓰기 승인 상태)은 같은 행의 컬럼이다. 질문은 긴 글이라 text_store 의 endpointId 칸에 있다. 도구
 * 이름이 한 사람 안에서 겹치지 않는 것은 {@code quvi_data_endpoint_tool_name} 의 선점이 DB 에서 지킨다. 공유 범위는 같은 행의 컬럼이고,
 * 지정 공유의 받는 사람은 {@code quvi_data_endpoint_share_target} 의 행이다.
 *
 * <p>why: 보고서 밖의 앱(아티팩트·캔버스)이 열 때마다 최신 행을 받으려면 SQL 이 다시 돌 수 있게 남아 있어야 한다. 같은 것을 두 곳에
 * 두지 않는다 — Saved SQL 행 밖에 endpoint 행을 따로 두면 소유자·소스·시각이 두 벌이 된다.
 *
 * <p>함정: text_store entity type({@code REPORT_MCP_QUERY})은 개명 전 저장 이름 그대로다 — 바꾸면 이미 저장된 칸을 못 찾는다.
 * 옛 endpointId 는 {@code query-} 접두사로 남아 있고 그대로 읽힌다.
 *
 * <p>MCP 서버가 꺼져 있어도 등록된다 — 켜져 있던 동안 만든 endpoint 도 계정 삭제가 거둬야 한다. 계정 삭제에서 endpoint 를 거두는
 * 것은 이 class 다. 행을 지우는 길은 어디서든 {@link SavedSqlBindingService} 의 정리라 endpoint 칸도 그것이 함께 지운다.
 */
@Component
@RequiredArgsConstructor
public class McpDataEndpointStore implements UserDeletionParticipant {

    private static final TextStoreEntityType TYPE = TextStoreEntityType.REPORT_MCP_QUERY;
    private static final String FIELD_QUESTION = "question";
    // 주인이 마지막으로 남긴 결과(snapshot) — endpoint 를 지우면 같은 칸이라 함께 간다.
    private static final String FIELD_SNAPSHOT = "snapshot";
    private static final String WRITE_PENDING = "PENDING";
    private static final String WRITE_ACTIVE = "ACTIVE";

    private final SavedSqlRepository savedSqlRepository;
    private final DataEndpointToolNameRepository toolNameRepository;
    private final DataEndpointShareTargetRepository shareTargetRepository;
    private final TextStoreService textStoreService;
    private final SavedSqlBindingService savedSqlBindingService;

    /**
     * @param sql              이 record 를 만드는 쪽이 채운 실행할 문장 — store 가 읽은 것은 null 이다(SQL 은 저장 SQL 에 있다)
     * @param universeSourceId 저장 SQL 이 박은 실행 소스. 소스를 지목할 수 없었으면 null
     * @param updatedAt        고친 적이 없으면 null
     * @param tool             소유자의 tools/list 에 제 이름으로 서는가 — 아니면 null
     * @param write            읽기 전용이 아닌 문장을 들었으면 그 승인 상태 — 읽기면 null
     * @param share            공유 범위 — 개인 것이면 {@link Share#PERSONAL}
     */
    public record Endpoint(String endpointId, String owner, String question, String sql, Long universeSourceId,
                           Long bookmarkId, Instant createdAt, Instant updatedAt, Tool tool, Write write,
                           Long universeId, Share share) {
        public Endpoint(String endpointId, String owner, String question, String sql, Long universeSourceId,
                        Long bookmarkId, Instant createdAt, Instant updatedAt) {
            this(endpointId, owner, question, sql, universeSourceId, bookmarkId, createdAt, updatedAt, null, null,
                    null, Share.PERSONAL);
        }

        public boolean writes() {
            return write != null;
        }
    }

    /** @param name 처음 붙일 때 정한 뒤로 바뀌지 않는다 — 밖의 client 가 이 이름으로 부른다 */
    public record Tool(String name, String title, String description) {
    }

    /**
     * 쓰기 endpoint 의 승인 상태.
     *
     * @param since      지금 상태가 된 때 — PENDING 의 수명은 이것부터 잰다
     * @param approvedBy ACTIVE 면 만들 때 승인한 사람, PENDING 이면 null
     */
    public record Write(boolean pending, Instant since, String approvedBy, Instant approvedAt) {
    }

    /**
     * 공유 범위.
     *
     * @param sharedAt 지금 범위로 연 때 — 개인 것이면 null
     */
    public record Share(DataEndpointVisibility visibility, Instant sharedAt) {
        public static final Share PERSONAL = new Share(DataEndpointVisibility.PERSONAL, null);

        public boolean personal() {
            return visibility == DataEndpointVisibility.PERSONAL;
        }
    }

    /**
     * 남에게 공유된 endpoint 하나 — 받는 사람 쪽에서 본 것.
     *
     * @param sharedAt 그 사람에게 공유된 때 — 그 사람의 tools/list 순서다
     */
    public record Shared(Endpoint endpoint, Instant sharedAt) {
    }

    /** 이 endpoint 를 승인 전 쓰기로 둔다 — 고친 쓰기도 다시 여기로 온다. 앞의 승인은 걷는다. */
    @Transactional
    public void markPendingWrite(String endpointId) {
        savedSqlRepository.setEndpointWrite(endpointId, WRITE_PENDING, LocalDateTime.now(), null, null);
    }

    /** 승인한 쓰기 — 부를 수 있게 된다. 호출자가 소유자와 다시 한 판정을 확인했다. */
    @Transactional
    public void approveWrite(String endpointId, String approvedBy, Instant at) {
        LocalDateTime when = localOf(at);
        savedSqlRepository.setEndpointWrite(endpointId, WRITE_ACTIVE, when, approvedBy, when);
    }

    /** 읽기로 고친 endpoint 의 쓰기 상태를 걷는다. */
    @Transactional
    public void clearWrite(String endpointId) {
        savedSqlRepository.setEndpointWrite(endpointId, null, null, null, null);
    }

    /**
     * 이 endpoint 를 도구로 세운다(이미 서 있으면 제목·설명을 바꾼다). 호출자가 소유자와 이름의 겹침을 확인했다.
     *
     * @throws ToolNameTaken 그 확인 뒤 같은 사람의 다른 endpoint 가 같은 이름을 먼저 가졌을 때 — 호출 트랜잭션은 물러야 한다
     */
    @Transactional
    public void setTool(String endpointId, Tool tool) {
        Optional<SavedSql> row = savedSqlRepository.findByEndpointId(endpointId);
        if (row.isEmpty()) {
            return;
        }
        SavedSql endpoint = row.get();
        if (!tool.name().equals(endpoint.getToolName())) {
            if (endpoint.getToolName() != null) {
                toolNameRepository.release(endpoint.getUserId(), endpoint.getToolName(), endpoint.getBookmarkId());
            }
            claimToolName(endpoint.getUserId(), tool.name(), endpoint.getBookmarkId());
        }
        savedSqlRepository.setEndpointTool(endpointId, tool.name(), tool.title(), tool.description());
    }

    private void claimToolName(String userId, String name, Long bookmarkId) {
        Optional<DataEndpointToolName> claim = toolNameRepository.findByUserIdAndToolName(userId, name);
        // 대소문자를 가리지 않는 collation(MySQL·MSSQL 기본)은 대소문자만 다른 이름의 선점도 돌려준다 — 그 선점은 이 이름의 것이
        // 아니라 낡았는지 따지지 않고 지우지도 않는다. 아래 INSERT 가 그 DB 에서는 기본키에 걸려 진다.
        if (claim.isPresent() && name.equals(claim.get().getToolName())) {
            Long holder = claim.get().getBookmarkId();
            if (holder.equals(bookmarkId)) {
                return;
            }
            // 선점한 행이 더는 그 이름을 들고 있지 않으면 낡은 선점이다 — 두면 그 이름이 영영 막힌다. 그 행의 선점만 지우므로
            // 그 사이 다른 등록이 다시 선점했으면 아무것도 지우지 않고 아래 INSERT 가 진다.
            if (!holdsToolName(holder, userId, name)) {
                toolNameRepository.release(userId, name, holder);
            }
        }
        try {
            toolNameRepository.insert(userId, name, bookmarkId);
        } catch (DataIntegrityViolationException e) {
            // 기본키 충돌과 그 밖의 무결성 실패를 가른다 — 뒤의 것을 "이름을 빼앗겼다"로 돌리면 원인이 가려진다.
            if (toolNameRepository.existsByUserIdAndToolName(userId, name)) {
                throw new ToolNameTaken(name, e);
            }
            throw e;
        }
    }

    private boolean holdsToolName(Long bookmarkId, String userId, String name) {
        return savedSqlRepository.findById(bookmarkId)
                .filter(row -> userId.equals(row.getUserId()) && name.equals(row.getToolName()))
                .isPresent();
    }

    /** 도구에서 내린다 — endpoint 는 그대로다. */
    @Transactional
    public void clearTool(String endpointId) {
        savedSqlRepository.findByEndpointId(endpointId)
                .filter(row -> row.getToolName() != null)
                .ifPresent(row -> toolNameRepository.release(row.getUserId(), row.getToolName(), row.getBookmarkId()));
        savedSqlRepository.setEndpointTool(endpointId, null, null, null);
    }

    /** 같은 사람의 다른 endpoint 가 그 도구 이름을 먼저 가졌다. */
    public static final class ToolNameTaken extends RuntimeException {
        public ToolNameTaken(String name, Throwable cause) {
            super("another of your Data Endpoints took the tool name '" + name + "' at the same moment", cause);
        }
    }

    /**
     * 막 만든 Data Endpoint 저장 SQL 을 endpoint 로 세운다.
     *
     * @param bookmarkId 같은 트랜잭션에서 {@code owner} 가 만든 저장 SQL — 아니면 던진다
     */
    @Transactional
    public Endpoint create(String owner, String question, Long bookmarkId) {
        String endpointId = "endpoint-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        SavedSql row = savedSqlRepository.findByBookmarkIdAndUserId(bookmarkId, owner)
                .filter(b -> b.resolveSource() == SavedSqlSource.ENDPOINT && b.getEndpointId() == null)
                .orElseThrow(() -> new IllegalStateException("not a new Data Endpoint Saved SQL of this person: "
                        + bookmarkId));
        savedSqlRepository.assignEndpointId(row.getBookmarkId(), endpointId);
        textStoreService.write(TYPE, endpointId, FIELD_QUESTION, question);
        return new Endpoint(endpointId, owner, question, null, row.getUniverseSourceId(), bookmarkId,
                instantOf(row.getCreatedAt()), null);
    }

    /** 정의를 바꾼 뒤 부른다 — 질문과 고친 시각. SQL 과 소스는 호출자가 저장 SQL 에서 바꿨다. 호출자가 소유자를 확인했다. */
    @Transactional
    public void update(String endpointId, String question) {
        savedSqlRepository.touchEndpoint(endpointId, LocalDateTime.now());
        textStoreService.write(TYPE, endpointId, FIELD_QUESTION, question);
    }

    /** 소유자로 읽는다 — 고치기·지우기·문서에 끼우기의 조회. 남의 endpointId 는 없는 endpointId 와 구분하지 않는다. */
    public Optional<Endpoint> load(String endpointId, String userId) {
        if (endpointId == null || endpointId.isBlank() || userId == null) {
            return Optional.empty();
        }
        return savedSqlRepository.findByEndpointId(endpointId)
                .filter(row -> userId.equals(row.getUserId()) && row.resolveSource() == SavedSqlSource.ENDPOINT)
                .map(row -> endpointOf(row, textStoreService.read(TYPE, endpointId, FIELD_QUESTION)));
    }

    /**
     * 이 사람이 부를 수 있는 endpoint — 제 것이거나, 이 사람에게 공유되었고 이 사람이 그 Universe 에 서 있는 것. 그 밖은 없는
     * endpointId 와 구분하지 않는다.
     *
     * @param standsIn 이 사람이 지금 선 Universe. null 이면 제 것만 읽는다
     */
    public Optional<Endpoint> loadCallable(String endpointId, String userId, Long standsIn) {
        if (endpointId == null || endpointId.isBlank() || userId == null) {
            return Optional.empty();
        }
        return savedSqlRepository.findByEndpointId(endpointId)
                .filter(row -> row.resolveSource() == SavedSqlSource.ENDPOINT)
                .filter(row -> userId.equals(row.getUserId()) || sharedAt(row, userId, standsIn) != null)
                .map(row -> endpointOf(row, textStoreService.read(TYPE, endpointId, FIELD_QUESTION)));
    }

    /**
     * 남이 이 사람에게 공유한 endpoint — 공유된 순서. 제 것은 없다.
     *
     * @param standsIn 이 사람이 지금 선 Universe — 다른 Universe 의 공유는 싣지 않는다. null 이면 빈 목록
     */
    public List<Shared> listSharedTo(String userId, Long standsIn) {
        if (userId == null || standsIn == null) {
            return List.of();
        }
        Map<Long, Instant> when = new HashMap<>();
        List<SavedSql> rows = new ArrayList<>();
        for (SavedSql row : savedSqlRepository.findEndpointsSharedIn(standsIn, DataEndpointVisibility.UNIVERSE.name())) {
            if (!userId.equals(row.getUserId())) {
                rows.add(row);
                when.put(row.getBookmarkId(), sharedAtOf(row.getEndpointSharedAt(), row));
            }
        }
        for (DataEndpointShareTarget target : shareTargetRepository.findByUserId(userId)) {
            savedSqlRepository.findById(target.getBookmarkId())
                    .filter(row -> row.getEndpointId() != null && !userId.equals(row.getUserId())
                            && Objects.equals(row.getUniverseId(), standsIn)
                            && visibilityOf(row) == DataEndpointVisibility.USERS)
                    .ifPresent(row -> {
                        rows.add(row);
                        when.put(row.getBookmarkId(), instantOf(target.getSharedAt()));
                    });
        }
        if (rows.isEmpty()) {
            return List.of();
        }
        Map<String, String> questions = textStoreService.readBatch(TYPE,
                rows.stream().map(SavedSql::getEndpointId).toList(), FIELD_QUESTION);
        return rows.stream()
                .sorted(Comparator.<SavedSql, Instant>comparing(row -> when.get(row.getBookmarkId()))
                        .thenComparing(SavedSql::getBookmarkId))
                .map(row -> new Shared(endpointOf(row, questions.get(row.getEndpointId())), when.get(row.getBookmarkId())))
                .toList();
    }

    /** 지정 공유의 받는 사람 — 받은 순서. 지정 공유가 아니면 빈 목록. 소유자에게만 낸다. */
    public List<String> shareTargets(Endpoint endpoint) {
        if (endpoint.share().visibility() != DataEndpointVisibility.USERS) {
            return List.of();
        }
        return shareTargetRepository.findByBookmarkIdOrderBySharedAtAscUserIdAsc(endpoint.bookmarkId()).stream()
                .map(DataEndpointShareTarget::getUserId).toList();
    }

    /**
     * 공유 범위를 통째로 바꾼다 — 받는 사람 목록도 통째다. 목록에 남는 사람은 처음 받은 때를 그대로 둔다: 고쳐 저장할 때마다
     * 받은 때가 움직이면 그 사람의 tools/list 에서 앞서 서 있던 도구가 밀려난다. 호출자가 소유자·역할·받는 사람을 확인했다.
     *
     * @param users USERS 일 때의 받는 사람 — 비면 개인 것으로 돌린다. 다른 범위면 무시한다
     */
    @Transactional
    public void setShare(Endpoint endpoint, DataEndpointVisibility visibility, List<String> users) {
        DataEndpointVisibility to = visibility == DataEndpointVisibility.USERS && (users == null || users.isEmpty())
                ? DataEndpointVisibility.PERSONAL : visibility;
        Map<String, DataEndpointShareTarget> kept = new LinkedHashMap<>();
        for (DataEndpointShareTarget target
                : shareTargetRepository.findByBookmarkIdOrderBySharedAtAscUserIdAsc(endpoint.bookmarkId())) {
            kept.put(target.getUserId(), target);
        }
        LocalDateTime now = LocalDateTime.now();
        if (to == DataEndpointVisibility.USERS) {
            for (String user : kept.keySet()) {
                if (!users.contains(user)) {
                    shareTargetRepository.deleteOne(endpoint.bookmarkId(), user);
                }
            }
            for (String user : users) {
                if (!kept.containsKey(user)) {
                    shareTargetRepository.save(DataEndpointShareTarget.builder().bookmarkId(endpoint.bookmarkId())
                            .userId(user).sharedAt(now).build());
                }
            }
        } else if (!kept.isEmpty()) {
            shareTargetRepository.deleteByBookmarkId(endpoint.bookmarkId());
        }
        // 같은 범위로 다시 열면 연 때를 그대로 둔다 — Universe 공유의 도구가 받는 사람들의 목록 뒤로 밀리지 않게.
        boolean same = endpoint.share().visibility() == to;
        LocalDateTime sharedAt = to == DataEndpointVisibility.PERSONAL ? null
                : same && endpoint.share().sharedAt() != null ? localOf(endpoint.share().sharedAt()) : now;
        savedSqlRepository.setEndpointShare(endpoint.endpointId(),
                to == DataEndpointVisibility.PERSONAL ? null : to.name(), sharedAt);
    }

    // 이 사람에게 공유된 때 — 공유되지 않았거나 그 Universe 에 서 있지 않으면 null.
    private Instant sharedAt(SavedSql row, String userId, Long standsIn) {
        if (row.getEndpointId() == null || standsIn == null || !Objects.equals(row.getUniverseId(), standsIn)) {
            return null;
        }
        return switch (visibilityOf(row)) {
            case UNIVERSE -> sharedAtOf(row.getEndpointSharedAt(), row);
            case USERS -> shareTargetRepository.findByBookmarkIdAndUserId(row.getBookmarkId(), userId)
                    .map(target -> instantOf(target.getSharedAt())).orElse(null);
            case PERSONAL -> null;
        };
    }

    // 연 때를 잃은 행은 만든 때로 읽는다 — 순서에만 쓰이는 값이라 없다고 공유를 거두지 않는다.
    private static Instant sharedAtOf(LocalDateTime at, SavedSql row) {
        return instantOf(at != null ? at : row.getCreatedAt());
    }

    // 읽지 못하는 값은 개인 것으로 읽는다 — 넓은 쪽으로 잘못 읽으면 소유자가 열지 않은 사람이 부른다.
    private static DataEndpointVisibility visibilityOf(SavedSql row) {
        String value = row.getEndpointVisibility();
        if (value == null) {
            return DataEndpointVisibility.PERSONAL;
        }
        try {
            return DataEndpointVisibility.valueOf(value);
        } catch (IllegalArgumentException e) {
            return DataEndpointVisibility.PERSONAL;
        }
    }

    /** 이 사람의 endpoint — 만든 순서. */
    public List<Endpoint> list(String owner) {
        List<SavedSql> rows = savedSqlRepository.findByUserIdAndEndpointIdIsNotNullOrderByCreatedAtAscBookmarkIdAsc(owner);
        if (rows.isEmpty()) {
            return List.of();
        }
        Map<String, String> questions = textStoreService.readBatch(TYPE,
                rows.stream().map(SavedSql::getEndpointId).toList(), FIELD_QUESTION);
        List<Endpoint> out = new ArrayList<>();
        for (SavedSql row : rows) {
            out.add(endpointOf(row, questions.get(row.getEndpointId())));
        }
        return out;
    }

    public int count(String owner) {
        return Math.toIntExact(savedSqlRepository.countByUserIdAndEndpointIdIsNotNull(owner));
    }

    /** 주인이 남긴 결과 — 없으면 null. 남긴 때의 문장 지문을 함께 들고 있으니 읽는 쪽이 지금 정의와 맞춰 본다. */
    public String snapshot(String endpointId) {
        return textStoreService.read(TYPE, endpointId, FIELD_SNAPSHOT);
    }

    /**
     * 주인이 방금 받은 결과로 바꿔 둔다 — 이전 것은 남기지 않는다. watermark 는 그 결과와 함께 바뀐다: 예약 갱신만 주고, 사람의
     * 새로고침은 null 로 비워 다음 예약 갱신이 돌게 한다.
     */
    @Transactional
    public void keepSnapshot(String endpointId, String json, String watermark) {
        textStoreService.write(TYPE, endpointId, FIELD_SNAPSHOT, json);
        savedSqlRepository.setEndpointWatermark(endpointId, watermark);
    }

    /** 남긴 결과를 비운다 — 정의가 바뀌어 앞의 결과도 표시도 그 문장의 것이 아닐 때. */
    @Transactional
    public void clearSnapshot(String endpointId) {
        textStoreService.deleteByField(TYPE, endpointId, FIELD_SNAPSHOT);
        savedSqlRepository.setEndpointWatermark(endpointId, null);
    }

    /** 남긴 결과 때 잰 감시 대상의 watermark — 없으면 null. */
    public String keptWatermark(String endpointId) {
        return savedSqlRepository.findByEndpointId(endpointId).map(SavedSql::getEndpointWatermark).orElse(null);
    }

    /** endpoint 와 그 저장 SQL 을 함께 지운다. @return 지웠으면 true — 소유자가 아니거나 없으면 false */
    @Transactional
    public boolean delete(String endpointId, String userId) {
        Optional<Endpoint> endpoint = load(endpointId, userId);
        if (endpoint.isEmpty()) {
            return false;
        }
        savedSqlBindingService.deleteEndpointSql(endpoint.get().bookmarkId(), userId);
        return true;
    }

    /**
     * 지운 보고서에 끼워 있던 endpoint 를 지운다 — {@code owner} 의 것 중 {@code stillEmbedded} 에 없는 것만. 남의 id 는 건너뛴다.
     *
     * <p>계약: 부르는 쪽의 트랜잭션에 끼지 않고 제 트랜잭션을 commit 한 뒤에 돌아온다 — 보고서 삭제가 commit 된 뒤에 부른다.
     * 주인의 줄(울타리)은 잡지 않는다 — MCP 서버가 켜져 있으면 줄 안에서 부르는 쪽이 {@code McpDataEndpointService} 이다.
     *
     * @param stillEmbedded {@code owner} 의 남은 보고서에 끼워 있는 id. {@code owner} 의 것이 하나도 없으면 부르지 않는다
     * @return 지운 id
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public List<String> deleteLeftByReport(String owner, Collection<String> endpointIds, Supplier<Set<String>> stillEmbedded) {
        List<String> owned = endpointIds.stream().distinct().filter(id -> load(id, owner).isPresent()).toList();
        if (owned.isEmpty()) {
            return List.of();
        }
        Set<String> kept = stillEmbedded.get();
        List<String> deleted = new ArrayList<>();
        for (String id : owned) {
            if (!kept.contains(id) && delete(id, owner)) {
                deleted.add(id);
            }
        }
        return deleted;
    }

    @Override
    @Transactional
    public void purgeForUserDeletion(String userId) {
        // 보정 전의 옛 칸은 보정이 지운 계정의 칸으로 보고 지운다(DataEndpointColumnsMigration).
        // endpoint 가 선 행만이 아니라 그 사람의 Data Endpoint Saved SQL 전부다 — 행을 지우면 그 endpoint 의 칸도 함께 간다.
        savedSqlBindingService.deleteAllEndpointSql(userId);
        // 행 없이 남은 선점도 함께 — 같은 id 로 새로 만든 계정의 이름을 막지 않게.
        toolNameRepository.deleteByUserId(userId);
        // 받은 공유에서 빠진다 — 같은 id 로 새로 만든 계정이 그 공유를 물려받지 않게. 받는 사람이 다 빠진 endpoint 는 개인 것이 된다.
        for (DataEndpointShareTarget target : shareTargetRepository.findByUserId(userId)) {
            shareTargetRepository.deleteOne(target.getBookmarkId(), userId);
            if (shareTargetRepository.findByBookmarkIdOrderBySharedAtAscUserIdAsc(target.getBookmarkId()).isEmpty()) {
                savedSqlRepository.findById(target.getBookmarkId())
                        .filter(row -> row.getEndpointId() != null
                                && visibilityOf(row) == DataEndpointVisibility.USERS)
                        .ifPresent(row -> savedSqlRepository.setEndpointShare(row.getEndpointId(), null, null));
            }
        }
    }

    private static Endpoint endpointOf(SavedSql row, String question) {
        Tool tool = row.getToolName() == null ? null
                : new Tool(row.getToolName(), row.getToolTitle(), row.getToolDescription());
        DataEndpointVisibility visibility = visibilityOf(row);
        Share share = visibility == DataEndpointVisibility.PERSONAL ? Share.PERSONAL
                : new Share(visibility, sharedAtOf(row.getEndpointSharedAt(), row));
        return new Endpoint(row.getEndpointId(), row.getUserId(), question, null,
                row.getUniverseSourceId(), row.getBookmarkId(), instantOf(row.getCreatedAt()),
                row.getUpdatedAt() == null ? null : instantOf(row.getUpdatedAt()), tool, writeOf(row),
                row.getUniverseId(), share);
    }

    // 상태를 읽지 못하는 행은 승인 전으로 읽는다 — 부를 수 있는 쪽으로 잘못 읽으면 승인 없이 쓰기가 선다.
    private static Write writeOf(SavedSql row) {
        String state = row.getWriteState();
        if (state == null || state.isBlank()) {
            return null;
        }
        boolean active = WRITE_ACTIVE.equals(state) && row.getWriteApprovedBy() != null;
        Instant since = row.getWriteStateSince() == null ? Instant.EPOCH : instantOf(row.getWriteStateSince());
        return new Write(!active, since, active ? row.getWriteApprovedBy() : null,
                active && row.getWriteApprovedAt() != null ? instantOf(row.getWriteApprovedAt()) : null);
    }

    private static Instant instantOf(LocalDateTime at) {
        return at.atZone(ZoneId.systemDefault()).toInstant();
    }

    private static LocalDateTime localOf(Instant at) {
        return LocalDateTime.ofInstant(at, ZoneId.systemDefault());
    }
}
