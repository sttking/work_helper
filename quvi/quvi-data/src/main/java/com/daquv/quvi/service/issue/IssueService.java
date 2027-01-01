package com.daquv.quvi.service.issue;

import com.daquv.quvi.agent.common.tool.UserQuestions;
import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.agent.UserQuestion;
import com.daquv.quvi.dto.issue.IssueAnswerRequest;
import com.daquv.quvi.dto.issue.IssueAssigneeDto;
import com.daquv.quvi.dto.issue.IssueCreateRequest;
import com.daquv.quvi.dto.issue.IssueDto;
import com.daquv.quvi.dto.issue.IssueEventDto;
import com.daquv.quvi.dto.issue.IssueLinkDto;
import com.daquv.quvi.dto.issue.IssueLinkRequest;
import com.daquv.quvi.dto.issue.IssuePageDto;
import com.daquv.quvi.dto.issue.IssueQuestion;
import com.daquv.quvi.dto.issue.IssueUpdateRequest;
import com.daquv.quvi.dto.issue.IssueVoc;
import com.daquv.quvi.entity.Issue;
import com.daquv.quvi.entity.IssueCloseReason;
import com.daquv.quvi.entity.IssueEvent;
import com.daquv.quvi.entity.IssueEventType;
import com.daquv.quvi.entity.IssueKind;
import com.daquv.quvi.entity.IssueLink;
import com.daquv.quvi.entity.IssueLinkType;
import com.daquv.quvi.entity.IssueState;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.MaskFormat;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.IssueEventRepository;
import com.daquv.quvi.repository.IssueLinkRepository;
import com.daquv.quvi.repository.IssueRepository;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sql.mask.MaskingView;
import com.daquv.quvi.service.sql.mask.MaskingViewer;
import com.daquv.quvi.service.user.UserNameService;
import com.daquv.quvi.service.user.UserRoleService;
import com.daquv.quvi.service.workflow.TurnAccess;
import com.daquv.quvi.util.InListChunks;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.util.LikePatterns;
import com.daquv.quvi.util.ListSort;
import com.daquv.quvi.util.PageBounds;
import com.daquv.quvi.util.ProductZone;
import com.daquv.quvi.util.Utf8Text;
import com.fasterxml.jackson.core.JsonProcessingException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Issue 의 단일 쓰기 경로. 화면(REST)·operator tool·초안 카드가 모두 이리 온다.
 *
 * <p>invariant: 모든 연산은 호출자가 넘긴 Universe 안에서만 Issue 를 찾는다 — 남의 Universe 의 Issue 는 없는 것과 같이
 * 답한다(존재를 흘리지 않는다). Universe 는 호출자 신원에서 유도한 값이어야 하고 요청이 실어 온 값이면 안 된다. 예외는
 * {@link Actor#allUniverses()} 하나다 — 시스템 전체의 문제를 보는 System Admin 이다.
 */
@Slf4j
@Service
@Transactional
public class IssueService {

    /**
     * Issue 를 처리하는 역할 — 그 Universe 에서 Semantic Layer·Gold 일을 하는 사람. 만들고, 맡기고, 기한을 두고, 닫는다.
     * 담당자 후보도 이 역할의 사람이다. {@code SL_EDITOR} 는 펼친 역할이라 Semantic Layer 세 단계를 다 받는다.
     */
    public static final Set<QuviRole> HANDLERS = QuviRole.CURATORS;

    /** Issue 를 읽고 말(댓글·Question)을 남기는 역할 — 처리하는 사람에 더해, 기록을 읽는 Auditor. */
    public static final Set<QuviRole> READERS = QuviRole.CURATION_READERS;

    public static final ListSort<ListSort.Property> SORT = ListSort.of("updated", Sort.Direction.DESC, Map.of(
            "updated", ListSort.Property.of("updatedAt"),
            "created", ListSort.Property.of("createdAt"),
            "due", ListSort.Property.nullable("dueDate"),
            "id", ListSort.Property.of("issueId")));

    // 컬럼 폭(바이트 — Oracle VARCHAR2 는 바이트로 센다). 사람이 쓴 글을 담는 칸은 cutColumn 으로 자른다.
    static final int TITLE_MAX = 300;
    static final int REF_MAX = 200;
    static final int LABEL_MAX = 300;
    static final int DETAIL_MAX = 500;
    static final int BODY_MAX = 20_000;
    private static final int PAGE_MAX = 200;
    static final String BODY = "body";
    private static final String QUESTION = "question";
    private static final String VOC = "voc";
    /** 열린 신고 Issue 의 차례 — {@link IssueDto#vocTurn()} 의 값. */
    public static final String VOC_TURN_OPERATOR = "OPERATOR";
    public static final String VOC_TURN_REPORTER = "REPORTER";
    /** 신고 Issue 의 CREATED 줄 detail 머리 — 뒤에 신고 id 가 붙는다. */
    public static final String VOC_MARK = "voc:";
    /** 질문 Issue 의 CREATED 줄 detail 머리 — 목록이 형태(질문·작업)를 이 줄로 가른다. */
    public static final String QUESTION_MARK = "question:";
    static final int OPTION_MAX = 200;
    private static final Set<IssueLinkType> CLOSING_LINKS = EnumSet.copyOf(
            Stream.of(IssueLinkType.values()).filter(IssueLinkType::closesOnMerge).toList());
    private static final Set<IssueLinkType> BRANCH_LINKS = EnumSet.copyOf(
            Stream.of(IssueLinkType.values()).filter(IssueLinkType::pointsAtBranch).toList());
    static final int EVIDENCE_ROWS_MAX = 20;

    private final IssueRepository issueRepository;
    private final IssueEventRepository eventRepository;
    private final IssueLinkRepository linkRepository;
    private final TextStoreService textStore;
    private final UserRepository userRepository;
    private final UserNameService userNames;
    private final UserRoleService userRoleService;
    private final SettingService settingService;
    private final LayerVersionRepository versionRepository;
    private final ApplicationEventPublisher events;
    private final UniverseRepository universeRepository;
    private final TurnAccess turnAccess;
    private final IssueRecorder recorder;
    // 기한은 사람이 고른 제품의 달력 날짜다 — "오늘"을 JVM zone 으로 세면 배포마다 TZ 가 달라 지남·7일 이내의 경계가 엉뚱한 시각에 바뀐다.
    private final Clock clock;

    @Autowired
    public IssueService(IssueRepository issueRepository, IssueEventRepository eventRepository,
                        IssueLinkRepository linkRepository, TextStoreService textStore, UserRepository userRepository,
                        UserNameService userNames, UserRoleService userRoleService, SettingService settingService,
                        LayerVersionRepository versionRepository, ApplicationEventPublisher events,
                        UniverseRepository universeRepository, WorkflowRepository workflowRepository,
                        TurnAccess turnAccess) {
        this(issueRepository, eventRepository, linkRepository, textStore, userRepository, userNames, userRoleService,
                settingService, versionRepository, events, universeRepository, workflowRepository, turnAccess,
                Clock.system(ProductZone.ZONE));
    }

    IssueService(IssueRepository issueRepository, IssueEventRepository eventRepository,
                 IssueLinkRepository linkRepository, TextStoreService textStore, UserRepository userRepository,
                 UserNameService userNames, UserRoleService userRoleService, SettingService settingService,
                 LayerVersionRepository versionRepository, ApplicationEventPublisher events,
                 UniverseRepository universeRepository, WorkflowRepository workflowRepository, TurnAccess turnAccess,
                 Clock clock) {
        this.issueRepository = issueRepository;
        this.eventRepository = eventRepository;
        this.linkRepository = linkRepository;
        this.textStore = textStore;
        this.userRepository = userRepository;
        this.userNames = userNames;
        this.userRoleService = userRoleService;
        this.settingService = settingService;
        this.versionRepository = versionRepository;
        this.events = events;
        this.universeRepository = universeRepository;
        this.turnAccess = turnAccess;
        this.recorder = new IssueRecorder(eventRepository, linkRepository, workflowRepository, turnAccess);
        this.clock = clock;
    }

    /**
     * 누가 어느 Universe 에서 부르는가. {@code viaAgent} 면 agent 가 그 사람을 위해 남긴 줄로 기록된다.
     * {@code allUniverses} 면 모든 Universe 의 Issue 를 읽고 다룬다 — 만들기는 여전히 자기 Universe 에만 한다.
     * 계약: universeId 가 null 이면 allUniverses 가 아닌 한 모든 연산이 거절된다.
     */
    public record Actor(String userId, Long universeId, boolean viaAgent, boolean allUniverses) {

        public Actor(String userId, Long universeId, boolean viaAgent) {
            this(userId, universeId, viaAgent, false);
        }

        // 수정 카드에서 누른 쓰기는 "agent 를 거쳐" 로 남긴다 — 누른 것은 사람이다.
        public Actor viaCard(Boolean pressedOnCard) {
            return viaAgent || !Boolean.TRUE.equals(pressedOnCard) ? this
                    : new Actor(userId, universeId, true, allUniverses);
        }
    }

    /**
     * 목록 조건. 모르는 값은 거르지 않는 것으로 읽는다. {@code assignee} 는 userId 이거나 {@code none}(담당자 없음),
     * {@code due} 는 {@code overdue}(오늘 전)·{@code week}(7일 안)·{@code none}(기한 없음).
     * {@code withOpenVoc} 는 {@code assignee} 가 걸렸을 때 담당자 없는 열린 신고 Issue 중 운영자 차례인 것도 함께 고른다.
     * {@code turn} 은 {@code operator}·{@code reporter} — 그 차례인 열린 신고 Issue 만 고른다.
     */
    public record Search(String state, String kind, String assignee, String createdBy, String due, String q,
                         String sort, String form, boolean withOpenVoc, String turn) {

        public Search(String state, String kind, String assignee, String createdBy, String due, String q,
                      String sort, String form, boolean withOpenVoc) {
            this(state, kind, assignee, createdBy, due, q, sort, form, withOpenVoc, null);
        }

        public Search(String state, String kind, String assignee, String createdBy, String due, String q,
                      String sort, String form) {
            this(state, kind, assignee, createdBy, due, q, sort, form, false, null);
        }

        public Search(String state, String kind, String assignee, String createdBy, String due, String q, String sort) {
            this(state, kind, assignee, createdBy, due, q, sort, null, false, null);
        }
    }

    /** 질문에 답했다. 이 답으로 Semantic Layer 를 고치는 일은 따로다 — 듣는 쪽이 없다. */
    public record QuestionAnswered(Long issueId, Long universeId, String userId, Long branchVersionId) {
    }

    /**
     * 운영자가 신고자에게 답했다. 계약: 같은 트랜잭션 안에서 동기로 듣는다 — 신고자의 새 답변 표시가 답과 함께 서거나 함께
     * 사라져야 한다.
     */
    public record VocAnswered(Long issueId) {
    }

    /**
     * Issue 가 일거리로 열렸다 — 커밋 뒤에 그 종류를 구독한 Notification 받는 곳으로 알린다. 옛 신고 옮기기는 내지 않는다. QuFeed Issue 는
     * 받는 곳마다 하나라 열릴 때가 아니라 배달마다의 첫 응답 때 낸다.
     *
     * @param openedAt 이번 열림의 시각 — null 이면 Issue 를 만든 시각이다. QuFeed Issue 는 그 배달의 첫 응답 시각을 준다: 만든 시각을
     *                 쓰면 배달마다의 열림이 같은 근거가 되어 중복 억제에 걸린다
     */
    public record IssueOpened(Long issueId, LocalDateTime openedAt) {

        public IssueOpened(Long issueId) {
            this(issueId, null);
        }
    }

    /** 신고 대화 한 줄 — 옛 신고를 옮길 때 쓴다. {@code operator} 가 아니면 신고자의 말이다. */
    public record VocLine(boolean operator, String actorId, String body, LocalDateTime at) {
    }

    // ─── 읽기 ────────────────────────────────────────────────────────────────

    @Transactional(readOnly = true)
    public IssuePageDto search(Long universeId, Search s, int page, int size) {
        return search(new Actor(null, universeId, false), s, page, size);
    }

    @Transactional(readOnly = true)
    public IssuePageDto search(Actor actor, Search s, int page, int size) {
        boolean all = actor != null && actor.allUniverses();
        Long universeId = actor == null ? null : actor.universeId();
        if (!all) {
            requireUniverse(universeId);
        }
        Search c = s == null ? new Search(null, null, null, null, null, null, null) : s;
        ListSort.Resolved<ListSort.Property> sort = SORT.resolve(c.sort());
        boolean unassigned = "none".equalsIgnoreCase(trim(c.assignee()));
        String assigneeId = unassigned ? null : trim(c.assignee());
        String due = trim(c.due());
        LocalDate today = LocalDate.now(clock);
        LocalDate dueBefore = "overdue".equalsIgnoreCase(due) ? today.minusDays(1)
                : "week".equalsIgnoreCase(due) ? today.plusDays(7) : null;
        String q = trim(c.q());
        Page<Issue> rows = issueRepository.search(IssueRepository.Filter.builder()
                        .allUniverses(all).universeId(universeId)
                        .state(parse(IssueState.class, c.state())).kind(parse(IssueKind.class, c.kind()))
                        .assigneeId(assigneeId).withOpenVoc(c.withOpenVoc())
                        .turn(parse(IssueRepository.Turn.class, c.turn()))
                        .unassigned(unassigned).createdBy(trim(c.createdBy()))
                        .dueBefore(dueBefore).noDue("none".equalsIgnoreCase(due))
                        .titlePattern(q == null ? null : LikePatterns.containsLower(q))
                        .form(parse(IssueRepository.Form.class, c.form()))
                        .hideQuietFeeds(trim(c.kind()) == null)
                        .build(),
                PageBounds.of(Math.max(0, page), Math.min(PAGE_MAX, Math.max(1, size)),
                        ListSort.toSort(sort, "issueId")));
        return new IssuePageDto(toListDtos(rows.getContent()), rows.getTotalElements(),
                sort.isDefault() ? null : sort.param());
    }

    @Transactional(readOnly = true)
    public IssueDto get(Long universeId, Long id) {
        return toDetailDto(requireInScope(universeId, id));
    }

    @Transactional(readOnly = true)
    public IssueDto get(Actor actor, Long id) {
        return toDetailDto(requireInScope(actor, id));
    }

    /** 한 Branch(또는 그 Pull Request)를 가리키는 Issue — 닫는 연결과 참조 모두. 목록 모양이고 Issue 번호순이다. */
    @Transactional(readOnly = true)
    public List<IssueDto> linkedTo(Actor actor, Long branchVersionId) {
        boolean all = actor != null && actor.allUniverses();
        Long universeId = actor == null ? null : actor.universeId();
        if (!all) {
            requireUniverse(universeId);
        }
        if (branchVersionId == null) {
            return List.of();
        }
        List<Long> ids = linkRepository.findByTypeInAndRefId(BRANCH_LINKS, String.valueOf(branchVersionId)).stream()
                .map(IssueLink::getIssueId).distinct().sorted().toList();
        List<Issue> issues = issueRepository.findAllById(ids).stream()
                .filter(i -> all || universeId.equals(i.getUniverseId()))
                .sorted((a, b) -> a.getIssueId().compareTo(b.getIssueId()))
                .toList();
        return toListDtos(issues);
    }

    /**
     * Pull Request 에 연결할 Issue 후보 — 그 Branch 의 Universe 의 열린 Issue 모두, 최근 갱신순.
     * 목록({@link #search})을 쓰지 않는다: System Admin 의 목록은 남의 Universe 의 Issue 를 싣는데 연결은 그것을 늘 거절하고,
     * 한 page 로 자르면 오래된 열린 Issue 를 고를 수 없다.
     */
    @Transactional(readOnly = true)
    public List<IssueDto> linkChoices(Actor actor, Long branchVersionId) {
        LayerVersion branch = versionRepository.findById(branchVersionId == null ? -1L : branchVersionId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND, "Branch 를 찾을 수 없습니다: " + branchVersionId));
        Long universeId = branch.getUniverseId();
        if (actor == null || !(actor.allUniverses() || universeId.equals(actor.universeId()))) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED);
        }
        IssueRepository.Filter open = IssueRepository.Filter.builder().universeId(universeId).state(IssueState.OPEN)
                .hideQuietFeeds(true).build();
        // page 마다 DTO 로 바꾼다 — 링크·이름을 읽는 IN 목록이 page 크기를 넘지 않게.
        PageRequest pageable = PageRequest.of(0, PAGE_MAX, ListSort.toSort(SORT.resolve(null), "issueId"));
        Page<Issue> rows;
        List<IssueDto> choices = new ArrayList<>();
        do {
            rows = issueRepository.search(open, pageable);
            choices.addAll(toListDtos(rows.getContent()));
            pageable = pageable.next();
        } while (rows.hasNext());
        return choices;
    }

    /**
     * 그 Issue 의 담당자 후보 — 후보는 Issue 의 Universe 에서 고른다. System Admin 이 남의 Universe 의 Issue 를 다룰 때 자기
     * Universe 의 사람을 내밀면 편집이 그 누구도 받지 않는다.
     */
    @Transactional(readOnly = true)
    public List<IssueAssigneeDto> assignees(Actor actor, Long issueId) {
        return assignees(requireInScope(actor, issueId).getUniverseId());
    }

    /** 담당자 후보 — 같은 Universe 에서 {@link #HANDLERS} 중 하나를 가진 사람. userId 순. */
    @Transactional(readOnly = true)
    public List<IssueAssigneeDto> assignees(Long universeId) {
        requireUniverse(universeId);
        List<User> people = new ArrayList<>(userRepository.findLiveByUniverseId(universeId));
        // 배정이 빈 사람은 기본 범위에 선다 — 그 범위가 이 Universe 면 후보다.
        List<User> unassigned = userRepository.findLiveUnassigned();
        if (!unassigned.isEmpty() && universeId.equals(settingService.universeIdOf(unassigned.get(0).getUserId()))) {
            people.addAll(unassigned);
        }
        return people.stream()
                .filter(u -> userRoleService.rolesOf(u).stream().anyMatch(HANDLERS::contains))
                .sorted((a, b) -> a.getUserId().compareTo(b.getUserId()))
                .map(u -> new IssueAssigneeDto(u.getUserId(), u.getUserNm()))
                .toList();
    }

    /**
     * 연 이 후보 — 호출자의 목록 범위에서 Issue 를 연 사람. userId 순. 담당자 후보와 달리 역할을 보지 않는다: 신고만 하는
     * 사람도 Issue 를 연다.
     */
    @Transactional(readOnly = true)
    public List<IssueAssigneeDto> openers(Actor actor) {
        boolean all = actor != null && actor.allUniverses();
        Long universeId = actor == null ? null : actor.universeId();
        if (!all) {
            requireUniverse(universeId);
        }
        List<String> ids = issueRepository.findOpeners(all, universeId).stream()
                .filter(id -> !id.isBlank()).sorted().toList();
        Map<String, String> names = userNames.namesOf(ids);
        return ids.stream().map(id -> new IssueAssigneeDto(id, names.get(id))).toList();
    }

    /** 메뉴 점의 담당 수 — 범위는 그 사람의 "나에게 맡겨진 것" 목록과 같다. */
    @Transactional(readOnly = true)
    public long countOpenAssigned(Actor actor) {
        if (actor == null || actor.userId() == null || (!actor.allUniverses() && actor.universeId() == null)) {
            return 0;
        }
        return issueRepository.countOpenAssigned(actor.allUniverses(), actor.universeId(), actor.userId());
    }

    /**
     * 답을 기다리는 신고 — 담당자 없는 운영자 차례의 열린 신고 Issue. 신고자의 답을 기다리는 것은 세지 않는다. 범위는 목록과 같다.
     * 담당자가 있는 신고는 그 사람의 {@link #countOpenAssigned} 에 들어가므로 여기서 세면 두 번 센다.
     */
    @Transactional(readOnly = true)
    public long countOpenVoc(Actor actor) {
        if (actor == null || (!actor.allUniverses() && actor.universeId() == null)) {
            return 0;
        }
        // 메뉴 점은 관리 화면을 열 때마다 묻는다 — search() 는 첫 줄을 DTO 로 채우느라 text store 까지 읽으니 수만 센다.
        return issueRepository.search(IssueRepository.Filter.builder()
                        .allUniverses(actor.allUniverses()).universeId(actor.universeId())
                        .state(IssueState.OPEN).kind(IssueKind.VOC).unassigned(true)
                        .turn(IssueRepository.Turn.OPERATOR)
                        .build(), PageRequest.of(0, 1))
                .getTotalElements();
    }

    /** 이 중 닫힌 Issue — 신고자 화면의 "완료". 계약: 범위를 보지 않는다 — 신고자 본인인지는 부르는 쪽이 판정했다. */
    @Transactional(readOnly = true)
    public Set<Long> closedIds(Collection<Long> issueIds) {
        List<Long> ids = issueIds == null ? List.of() : issueIds.stream().filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return Set.of();
        }
        return issueRepository.findAllById(ids).stream().filter(i -> !i.isOpen()).map(Issue::getIssueId)
                .collect(Collectors.toSet());
    }

    // ─── 쓰기 ────────────────────────────────────────────────────────────────

    /**
     * 만들기 전의 검사와 정리 — 만들기와 초안 카드가 같은 규칙을 쓴다. 아무것도 쓰지 않는다. 같은 대상을 두 번 가리키는 연결은 하나로 줄이고,
     * Branch·Pull Request 연결의 이름이 비었으면 그 Branch 의 이름으로 채운다.
     */
    @Transactional(readOnly = true)
    public Draft draft(Actor actor, IssueCreateRequest r) {
        requireActor(actor);
        Long universeId = actor.universeId();
        requireUniverse(universeId);
        if (r == null) {
            throw invalid("내용이 없습니다.");
        }
        String title = requireTitle(r.title());
        IssueKind kind = requireKind(r.kind());
        String assigneeId = trim(r.assigneeId());
        if (assigneeId != null) {
            requireAssignee(universeId, assigneeId);
        }
        LocalDate dueDate = parseDate(r.dueDate());
        List<IssueLinkRequest> links = new ArrayList<>();
        for (IssueLinkRequest l : r.links() == null ? List.<IssueLinkRequest>of() : r.links()) {
            ResolvedLink one = resolveLink(actor, universeId, kind, l);
            boolean seen = links.stream().anyMatch(x -> x.type().equals(one.type().name()) && x.refId().equals(one.refId()));
            if (!seen) {
                // link 와 같은 규칙 — 같은 Branch 를 다른 쪽으로 가리키는 앞의 것은 나중 것에 자리를 내준다.
                links.removeIf(x -> otherWayToSameBranch(IssueLinkType.parse(x.type()), x.refId(), one.type(), one.refId()));
                links.add(new IssueLinkRequest(one.type().name(), one.refId(), one.label()));
            }
        }
        return new Draft(title, kind, assigneeId, dueDate, limitBody(r.body()), links);
    }

    public record Draft(String title, IssueKind kind, String assigneeId, LocalDate dueDate, String body,
                        List<IssueLinkRequest> links) {
    }

    public IssueDto create(Actor actor, IssueCreateRequest r) {
        requireActor(actor);
        requireUniverse(actor.universeId());
        // 판정과 만들기가 따로 돌면 같은 카드를 거푸 누른 두 요청이 둘 다 판정을 지나 Issue 를 둘 연다. 초안 id 는 줄의 detail 이라
        // 유일 제약을 걸 수 없으니 Universe 행으로 줄 세운다 — 트랜잭션의 첫 조회여야 판정이 잠금 뒤의 저장본을 읽는다.
        universeRepository.lockForDraftCardCreate(actor.universeId());
        Draft d = draft(actor, r);
        // Work Issue 는 agent 가 올린 초안 카드에서만 만든다(ISS-I3) — 카드가 없는 만들기를 받으면 카드 밖의 두 번째 출구가 되고,
        // 같은 요청을 다시 보내면 "카드 하나에 한 번"(ISS-I4) 판정을 지나지 않는 중복이 생긴다.
        if (trim(r.draftId()) == null) {
            throw invalid("Work Issue 는 초안 카드에서만 만들 수 있습니다.");
        }
        String draftMark = cut("draft:" + trim(r.draftId()), DETAIL_MAX);
        // 모든 Universe 에서 찾는다 — 카드를 누른 뒤 Universe 가 바뀐 사람이 다시 연 대화에서 누르면 그 Universe 에는 아무것도 없다.
        // 초안 id 는 카드를 세울 때 매긴 random UUID 라 남의 카드와 겹치지 않는다. 남의 Universe 의 Issue 면 번호는 말하지 않는다.
        Issue made = createdFromDraft(draftMark);
        if (made != null) {
            throw invalid(actor.universeId().equals(made.getUniverseId())
                    ? "이 초안 카드로는 이미 Issue #" + made.getIssueId() + " 를 만들었습니다."
                    : "이 초안 카드로는 이미 Issue 를 만들었습니다.");
        }
        String title = d.title();
        IssueKind kind = d.kind();
        String assigneeId = d.assigneeId();
        LocalDate dueDate = d.dueDate();
        String body = d.body();

        Issue issue = issueRepository.save(Issue.builder()
                .universeId(actor.universeId())
                .title(title)
                .kind(kind)
                .assigneeId(assigneeId)
                .dueDate(dueDate)
                .createdBy(actor.userId())
                .build());
        if (body != null) {
            textStore.write(TextStoreEntityType.ISSUE, String.valueOf(issue.getIssueId()), BODY, body);
        }
        // 초안 카드에서 누른 생성이면 "agent 를 거쳐 열림" 으로 남긴다 — 누른 것은 사람이다.
        Actor creator = new Actor(actor.userId(), actor.universeId(),
                actor.viaAgent() || Boolean.TRUE.equals(r.viaAgent()));
        recorder.record(issue, creator, IssueEventType.CREATED, draftMark);
        if (assigneeId != null) {
            recorder.record(issue, creator, IssueEventType.ASSIGNED, assigneeId);
        }
        if (dueDate != null) {
            recorder.record(issue, creator, IssueEventType.DUE_CHANGED, dueDate.toString());
        }
        for (IssueLinkRequest l : d.links()) {
            linkRepository.save(IssueLink.builder().issueId(issue.getIssueId())
                    .type(IssueLinkType.parse(l.type())).refId(l.refId()).label(l.label()).build());
        }
        events.publishEvent(new IssueOpened(issue.getIssueId()));
        return toDetailDto(issue);
    }

    public IssueDto update(Actor caller, Long id, IssueUpdateRequest r) {
        requireActor(caller);
        Issue issue = requireInScope(caller, id);
        if (r == null) {
            return toDetailDto(issue);
        }
        Actor actor = caller.viaCard(r.viaAgent());
        String title = trim(r.title());
        if (title != null) {
            title = requireTitle(title);
            if (!title.equals(issue.getTitle())) {
                issue.rename(title);
                recorder.record(issue, actor, IssueEventType.TITLE_CHANGED, title);
            }
        }
        if (trim(r.kind()) != null) {
            IssueKind kind = requireKindChange(issue, r.kind());
            if (kind != issue.getKind()) {
                issue.changeKind(kind);
                recorder.record(issue, actor, IssueEventType.KIND_CHANGED, kind.name());
            }
        }
        if (Boolean.TRUE.equals(r.clearAssignee())) {
            if (issue.getAssigneeId() != null) {
                issue.assign(null);
                recorder.record(issue, actor, IssueEventType.ASSIGNED, null);
            }
        } else if (trim(r.assigneeId()) != null) {
            String assigneeId = trim(r.assigneeId());
            requireAssignee(issue.getUniverseId(), assigneeId);
            if (!assigneeId.equals(issue.getAssigneeId())) {
                issue.assign(assigneeId);
                recorder.record(issue, actor, IssueEventType.ASSIGNED, assigneeId);
            }
        }
        if (Boolean.TRUE.equals(r.clearDueDate())) {
            if (issue.getDueDate() != null) {
                issue.due(null);
                recorder.record(issue, actor, IssueEventType.DUE_CHANGED, null);
            }
        } else if (trim(r.dueDate()) != null) {
            LocalDate due = parseDate(r.dueDate());
            if (!due.equals(issue.getDueDate())) {
                issue.due(due);
                recorder.record(issue, actor, IssueEventType.DUE_CHANGED, due.toString());
            }
        }
        return toDetailDto(issue);
    }

    /**
     * 수정 카드에 설 것 — {@link #update}·{@link #link} 와 같은 검사를 하고 아무것도 쓰지 않는다. 지금 값과 같은 칸과 이미 달린 연결은
     * 빼고, 남는 것이 없으면 거절한다.
     */
    @Transactional(readOnly = true)
    public EditDraft editDraft(Actor actor, Long id, IssueUpdateRequest r, List<IssueLinkRequest> links) {
        return editDraft(actor, id, r, links, Lifecycle.NONE);
    }

    /** {@link #close}·{@link #reopen}·{@link #unlink} 의 검사도 한다 — 지금 상태와 같은 닫기·다시 열기는 뺀다. */
    @Transactional(readOnly = true)
    public EditDraft editDraft(Actor actor, Long id, IssueUpdateRequest r, List<IssueLinkRequest> links,
                               Lifecycle lifecycle) {
        requireActor(actor);
        Issue issue = requireInScope(actor, id);
        List<EditChange> changes = new ArrayList<>();
        if (r != null) {
            String title = trim(r.title()) == null ? null : requireTitle(r.title());
            if (title != null && !title.equals(issue.getTitle())) {
                changes.add(new EditChange("title", issue.getTitle(), title));
            }
            if (trim(r.kind()) != null) {
                IssueKind kind = requireKindChange(issue, r.kind());
                if (kind != issue.getKind()) {
                    changes.add(new EditChange("kind", issue.getKind().name(), kind.name()));
                }
            }
            if (Boolean.TRUE.equals(r.clearAssignee())) {
                if (issue.getAssigneeId() != null) {
                    changes.add(new EditChange("assigneeId", issue.getAssigneeId(), null));
                }
            } else if (trim(r.assigneeId()) != null) {
                String assigneeId = trim(r.assigneeId());
                requireAssignee(issue.getUniverseId(), assigneeId);
                if (!assigneeId.equals(issue.getAssigneeId())) {
                    changes.add(new EditChange("assigneeId", issue.getAssigneeId(), assigneeId));
                }
            }
            String due = issue.getDueDate() == null ? null : issue.getDueDate().toString();
            if (Boolean.TRUE.equals(r.clearDueDate())) {
                if (due != null) {
                    changes.add(new EditChange("dueDate", due, null));
                }
            } else if (trim(r.dueDate()) != null) {
                String next = parseDate(r.dueDate()).toString();
                if (!next.equals(due)) {
                    changes.add(new EditChange("dueDate", due, next));
                }
            }
        }
        List<IssueLinkRequest> added = new ArrayList<>();
        for (IssueLinkRequest l : links == null ? List.<IssueLinkRequest>of() : links) {
            ResolvedLink one = resolveLink(actor, issue.getUniverseId(), issue.getKind(), l);
            boolean seen = added.stream().anyMatch(x -> x.type().equals(one.type().name()) && x.refId().equals(one.refId()))
                    || linkRepository.findByIssueIdAndTypeAndRefId(issue.getIssueId(), one.type(), one.refId()).isPresent();
            if (!seen) {
                added.add(new IssueLinkRequest(one.type().name(), one.refId(), one.label()));
            }
        }
        String closeReason = null;
        IssueState wanted = parse(IssueState.class, lifecycle.state());
        if (wanted == null && trim(lifecycle.state()) != null) {
            throw invalid("state 는 OPEN·CLOSED 중 하나여야 합니다: " + lifecycle.state());
        }
        if (wanted == IssueState.CLOSED && issue.isOpen()) {
            IssueCloseReason why = parse(IssueCloseReason.class, lifecycle.closeReason());
            if (why == null && trim(lifecycle.closeReason()) != null) {
                throw invalid("닫는 사유는 COMPLETED·NOT_PLANNED 중 하나여야 합니다: " + lifecycle.closeReason());
            }
            closeReason = (why == null ? IssueCloseReason.COMPLETED : why).name();
            changes.add(new EditChange("state", IssueState.OPEN.name(), IssueState.CLOSED.name()));
        } else if (wanted == IssueState.OPEN && !issue.isOpen()) {
            requireReopenable(issue);
            changes.add(new EditChange("state", IssueState.CLOSED.name(), IssueState.OPEN.name()));
        }
        List<IssueLinkDto> removed = new ArrayList<>();
        for (Long linkId : lifecycle.unlinkIds() == null ? List.<Long>of() : lifecycle.unlinkIds()) {
            IssueLink link = requireLink(issue, linkId);
            if (removed.stream().noneMatch(x -> x.id().equals(link.getIssueLinkId()))) {
                removed.add(new IssueLinkDto(link.getIssueLinkId(), link.getType().name(), link.getRefId(),
                        link.getLabel()));
            }
        }
        if (changes.isEmpty() && added.isEmpty() && removed.isEmpty()) {
            throw invalid("Issue #" + issue.getIssueId() + " 에 바뀌는 것이 없습니다 — 칸은 지금 값과 같고 연결은 이미 달려 있습니다.");
        }
        return new EditDraft(issue.getIssueId(), issue.getTitle(), changes, added, closeReason, removed);
    }

    /** 수정 카드의 닫기·다시 열기와 뗄 연결. {@code state} 가 비면 그대로다. */
    public record Lifecycle(String state, String closeReason, List<Long> unlinkIds) {

        public static final Lifecycle NONE = new Lifecycle(null, null, List.of());
    }

    /** {@code current}·{@code suggested} 가 null 이면 비어 있음(담당자 없음·기한 없음)이다. */
    public record EditChange(String field, String current, String suggested) {
    }

    /** {@code closeReason} 은 changes 가 닫기를 실을 때만 있다. */
    public record EditDraft(Long id, String title, List<EditChange> changes, List<IssueLinkRequest> links,
                            String closeReason, List<IssueLinkDto> unlinks) {

        public EditDraft(Long id, String title, List<EditChange> changes, List<IssueLinkRequest> links) {
            this(id, title, changes, links, null, List.of());
        }
    }

    /** 닫힌 Issue 에도 남길 수 있다 — 닫은 뒤의 확인·이의가 같은 자리에 이어져야 한다. */
    public IssueEventDto comment(Actor actor, Long id, String body) {
        requireActor(actor);
        Issue issue = requireInScope(actor, id);
        String text = limitBody(body);
        if (text == null) {
            throw invalid("댓글이 비었습니다.");
        }
        IssueEvent event = recorder.record(issue, actor, IssueEventType.COMMENTED, null);
        textStore.write(TextStoreEntityType.ISSUE_EVENT, String.valueOf(event.getIssueEventId()), BODY, text);
        issue.touch();
        return toEventDto(event, text, userNames.namesOf(Stream.of(event.getActorId()).toList()));
    }

    /** 고치거나 지울 댓글 카드에 설 지금 글 — {@link #amendComment}·{@link #removeComment} 와 같은 검사를 한다. */
    @Transactional(readOnly = true)
    public IssueEventDto ownComment(Actor actor, Long id, Long eventId) {
        requireActor(actor);
        IssueEvent event = requireOwnComment(actor, id, eventId);
        String text = textStore.read(TextStoreEntityType.ISSUE_EVENT, String.valueOf(event.getIssueEventId()), BODY);
        return toEventDto(event, text, userNames.namesOf(Stream.of(event.getActorId()).toList()));
    }

    public IssueEventDto amendComment(Actor actor, Long id, Long eventId, String body) {
        requireActor(actor);
        IssueEvent event = requireOwnComment(actor, id, eventId);
        String text = limitBody(body);
        if (text == null) {
            throw invalid("댓글이 비었습니다.");
        }
        textStore.write(TextStoreEntityType.ISSUE_EVENT, String.valueOf(event.getIssueEventId()), BODY, text);
        return toEventDto(event, text, userNames.namesOf(Stream.of(event.getActorId()).toList()));
    }

    public void removeComment(Actor actor, Long id, Long eventId) {
        requireActor(actor);
        IssueEvent event = requireOwnComment(actor, id, eventId);
        textStore.deleteByEntity(TextStoreEntityType.ISSUE_EVENT, String.valueOf(event.getIssueEventId()));
        eventRepository.delete(event);
    }

    // 남의 댓글·댓글이 아닌 줄·다른 Issue 의 줄은 모두 같은 "없음"으로 답한다 — 어느 쪽인지 흘리지 않는다.
    private IssueEvent requireOwnComment(Actor actor, Long id, Long eventId) {
        Issue issue = requireInScope(actor, id);
        return eventRepository.findById(eventId == null ? -1L : eventId)
                .filter(e -> e.getIssueId().equals(issue.getIssueId()) && e.getType() == IssueEventType.COMMENTED
                        && actor.userId().equals(e.getActorId()))
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND, "댓글을 찾을 수 없습니다."));
    }

    public IssueDto link(Actor caller, Long id, IssueLinkRequest r) {
        requireActor(caller);
        Issue issue = requireInScope(caller, id);
        Actor actor = caller.viaCard(r == null ? null : r.viaAgent());
        ResolvedLink l = resolveLink(caller, issue.getUniverseId(), issue.getKind(), r);
        if (linkRepository.findByIssueIdAndTypeAndRefId(issue.getIssueId(), l.type(), l.refId()).isEmpty()) {
            if (l.type().pointsAtBranch()) {
                for (IssueLink other : linkRepository.findByIssueIdOrderByIssueLinkIdAsc(issue.getIssueId())) {
                    if (otherWayToSameBranch(other.getType(), other.getRefId(), l.type(), l.refId())) {
                        linkRepository.delete(other);
                        recorder.record(issue, actor, IssueEventType.UNLINKED,
                                IssueRecorder.linkDetail(other.getType(), other.getRefId(), other.getLabel()));
                    }
                }
            }
            linkRepository.save(IssueLink.builder().issueId(issue.getIssueId())
                    .type(l.type()).refId(l.refId()).label(l.label()).build());
            recorder.record(issue, actor, IssueEventType.LINKED,
                    IssueRecorder.linkDetail(l.type(), l.refId(), l.label()));
            issue.touch();
        }
        return toDetailDto(issue);
    }

    public IssueDto unlink(Actor actor, Long id, Long linkId) {
        requireActor(actor);
        Issue issue = requireInScope(actor, id);
        IssueLink link = requireLink(issue, linkId);
        linkRepository.delete(link);
        recorder.record(issue, actor, IssueEventType.UNLINKED,
                IssueRecorder.linkDetail(link.getType(), link.getRefId(), link.getLabel()));
        issue.touch();
        return toDetailDto(issue);
    }

    private IssueLink requireLink(Issue issue, Long linkId) {
        return linkRepository.findById(linkId == null ? -1L : linkId)
                .filter(l -> l.getIssueId().equals(issue.getIssueId()))
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND,
                        "연결을 찾을 수 없습니다: " + linkId));
    }

    public IssueDto close(Actor actor, Long id, String reason, String comment) {
        requireActor(actor);
        Issue issue = lockInScope(actor, id);
        if (!issue.isOpen()) {
            throw invalid("이미 닫힌 Issue 입니다.");
        }
        IssueCloseReason why = parse(IssueCloseReason.class, reason);
        if (why == null && trim(reason) != null) {
            throw invalid("닫는 사유는 COMPLETED·NOT_PLANNED 중 하나여야 합니다: " + reason);
        }
        if (why == null) {
            why = IssueCloseReason.COMPLETED;
        }
        if (limitBody(comment) != null) {
            comment(actor, id, comment);
        }
        issue.close(why);
        recorder.record(issue, actor, IssueEventType.CLOSED, why.name());
        return toDetailDto(issue);
    }

    public IssueDto reopen(Actor actor, Long id) {
        requireActor(actor);
        Issue issue = lockInScope(actor, id);
        if (issue.isOpen()) {
            throw invalid("이미 열린 Issue 입니다.");
        }
        requireReopenable(issue);
        issue.reopen();
        recorder.record(issue, actor, IssueEventType.REOPENED, null);
        return toDetailDto(issue);
    }

    // 답은 질문 몸에 남는다 — 다시 열면 답을 받을 수 없는데 답을 기다리는 질문으로 세어져 상한만 차지한다.
    private void requireReopenable(Issue issue) {
        IssueQuestion q = parseQuestion(issue.getIssueId(),
                textStore.read(TextStoreEntityType.ISSUE, String.valueOf(issue.getIssueId()), QUESTION));
        if (q != null && q.answer() != null) {
            throw invalid("답한 질문은 다시 열 수 없습니다.");
        }
    }

    /**
     * Branch 가 merge 됐다 — 그 Branch(또는 그 Pull Request)를 가리키는 열린 Issue 를 일을 마침으로 닫는다. 닫은 사람은 merge 한
     * 사람이다. 가리키는 Issue 의 Universe 를 다시 보지 않는 것은 연결을 만들 때 같은 Universe 의 Branch 만 받았기 때문이다.
     *
     * <p>계약: merge 트랜잭션이 커밋된 뒤에 부른다 — 자기 트랜잭션을 새로 연다(AFTER_COMMIT 에서 기존 트랜잭션에 얹히면 쓰기가
     * 커밋되지 않는다).
     *
     * @return 닫은 Issue 수
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public int closeMerged(Long branchVersionId, String mergedBy) {
        return closeMergedInCurrentTransaction(branchVersionId, mergedBy);
    }

    /** {@link #closeMerged} 의 본체 — 부른 쪽의 트랜잭션에 얹힌다. */
    public int closeMergedInCurrentTransaction(Long branchVersionId, String mergedBy) {
        if (branchVersionId == null) {
            return 0;
        }
        List<IssueLink> links = linkRepository.findByTypeInAndRefId(
                CLOSING_LINKS, String.valueOf(branchVersionId));
        int closed = 0;
        for (Long issueId : links.stream().map(IssueLink::getIssueId).distinct().toList()) {
            Issue issue = issueRepository.findById(issueId).orElse(null);
            // 신고는 merge 로 닫지 않는다 — 고쳐졌어도 신고자에게 답하는 것은 사람이다.
            if (issue == null || !issue.isOpen() || issue.getKind() == IssueKind.VOC) {
                continue;
            }
            issue.close(IssueCloseReason.COMPLETED);
            String label = links.stream().filter(l -> l.getIssueId().equals(issueId))
                    .map(l -> l.getLabel() == null ? l.getRefId() : l.getLabel()).findFirst().orElse("");
            recorder.record(issue, new Actor(mergedBy == null ? "system" : mergedBy, issue.getUniverseId(), false),
                    IssueEventType.CLOSED, IssueCloseReason.COMPLETED.name() + "\nmerged " + label);
            closed++;
        }
        return closed;
    }

    // ─── 질문 ────────────────────────────────────────────────────────────────

    /**
     * agent 가 질문 Issue 를 연다 — 초안 카드 없이 여는 유일한 길이다. 담당자·기한은 비워 둔다: 일을 누구에게 맡길지는
     * 사람이 정한다(넘기기).
     *
     * <p>계약: {@code actor} 는 agent 가 대신 일하는 사람이고 {@code viaAgent} 로 기록된다. 질문은 {@link UserQuestions} 의
     * 모양을 따르고 선택지가 2개 이상이어야 한다 — 선택지 없는 질문은 사람이 버튼으로 답할 수 없다. 상한·되묻기 판정을 하지
     * 않는다 — 그 판정과 함께 열려면 {@link #openQuestionUnlessAsked}.
     */
    public IssueDto openQuestion(Actor actor, IssueQuestion q, String title) {
        requireActor(actor);
        if (q == null) {
            throw invalid("질문이 비었습니다.");
        }
        UserQuestion asked = new UserQuestion(q.header(), q.question(), q.options(), q.multiSelect());
        String why = UserQuestions.invalidReason(List.of(asked));
        if (why == null && (q.options() == null || q.options().isEmpty())) {
            why = "options are required — a Question is answered by picking.";
        }
        if (why != null) {
            throw invalid(why);
        }
        UserQuestion n = UserQuestions.normalized(List.of(asked)).get(0);
        for (UserQuestion.Option o : n.options()) {
            if (o.label().length() > OPTION_MAX) {
                throw invalid("선택지는 " + OPTION_MAX + "자 이내여야 합니다.");
            }
        }
        IssueQuestion.Evidence ev = q.evidence() == null ? null : new IssueQuestion.Evidence(
                limitBody(q.evidence().sql()), q.evidence().columns(),
                q.evidence().rows() == null ? null
                        : q.evidence().rows().subList(0, Math.min(EVIDENCE_ROWS_MAX, q.evidence().rows().size())),
                limitBody(q.evidence().note()),
                // 행은 이 run 의 ExecuteSql 이 이 스레드의 판정으로 가린 것을 옮겨 적은 것이다.
                MaskingView.defaultOf(MaskingViewer.currentIsOperator()).name());
        IssueQuestion stored = new IssueQuestion(trim(q.source()), trim(q.runId()), cut(trim(q.target()), LABEL_MAX),
                n.header(), n.question(), n.options(), n.multiSelect(), ev, null);
        Issue issue = issueRepository.save(Issue.builder()
                .universeId(actor.universeId())
                .title(requireTitle(cutColumn(trim(title) == null ? n.question() : trim(title), TITLE_MAX)))
                .kind(IssueKind.SEMANTIC_LAYER)
                .createdBy(actor.userId())
                .build());
        textStore.write(TextStoreEntityType.ISSUE, String.valueOf(issue.getIssueId()), QUESTION, json(stored));
        recorder.record(issue, actor, IssueEventType.CREATED,
                QUESTION_MARK + (stored.source() == null ? "" : stored.source())
                        + (stored.runId() == null ? "" : ":" + stored.runId()));
        events.publishEvent(new IssueOpened(issue.getIssueId()));
        return toDetailDto(issue);
    }

    /** {@link #openQuestionUnlessAsked} 의 결과 — 연 질문, 이미 있던 같은 target 의 질문, 상한에 닿음 중 하나만 찬다. */
    public record QuestionOpening(IssueDto opened, IssueDto alreadyAsked, boolean capReached) {
    }

    /**
     * 같은 target 의 질문이 없고 답을 기다리는 질문이 {@code cap} 밑일 때만 {@link #openQuestion} 으로 연다. 같은 target 의
     * 질문이 여럿이면 가장 먼저 연 것을 돌려준다.
     *
     * <p>계약: 트랜잭션 밖에서 부른다 — Universe 행 잠금이 트랜잭션의 첫 조회여야 판정이 잠금 뒤의 저장본을 읽는다.
     */
    public QuestionOpening openQuestionUnlessAsked(Actor actor, IssueQuestion q, String title, int cap) {
        requireActor(actor);
        if (q == null) {
            throw invalid("질문이 비었습니다.");
        }
        // 판정과 열기가 따로 돌면 같은 때 부른 두 대화(Conversation Trigger 둘, Trigger 와 사람)가 둘 다 판정을 지나 같은
        // target 을 두 번 묻고 상한도 넘긴다. target 은 text store JSON 안에 있어 유일 제약을 걸 수 없으니 Universe 행으로 줄 세운다.
        universeRepository.lockForQuestionOpen(actor.universeId());
        List<IssueDto> same = questionsOn(actor.universeId(), q.target());
        if (!same.isEmpty()) {
            return new QuestionOpening(null, same.get(0), false);
        }
        if (countOpenQuestions(actor.universeId()) >= cap) {
            return new QuestionOpening(null, null, true);
        }
        return new QuestionOpening(openQuestion(actor, q, title), null, false);
    }

    /** Universe 의 답을 기다리는 질문 수 — 질문을 여는 쪽의 상한 판정이 쓴다. */
    @Transactional(readOnly = true)
    public long countOpenQuestions(Long universeId) {
        requireUniverse(universeId);
        return issueRepository.search(questions(universeId).state(IssueState.OPEN).build(), PageRequest.of(0, 1))
                .getTotalElements();
    }

    /** 이 target 의 질문 — 기다리는 것, 답한 것, 잘못된 질문으로 닫은 것 모두. target 은 {@link IssueQuestion#targetKey} 로 견준다. */
    @Transactional(readOnly = true)
    public List<IssueDto> questionsOn(Long universeId, String target) {
        requireUniverse(universeId);
        // 저장된 target 은 LABEL_MAX 에서 잘려 있다 — 견주는 쪽도 같게 잘라야 긴 target 이 자기 질문을 다시 찾는다.
        String key = IssueQuestion.targetKey(cut(trim(target), LABEL_MAX));
        // target 은 text store 의 JSON 안에 있어 조건으로 걸 수 없다 — 질문 형태만 걸러 page 단위로 훑는다.
        // 훑는 동안엔 질문 몸만 읽고, 링크·이름·신고 몸은 맞은 것에만 읽는다 — 질문을 여는 쪽은 Universe 행 잠금을 쥔 채 이걸 부른다.
        PageRequest pageable = PageRequest.of(0, PAGE_MAX, Sort.by("issueId"));
        Page<Issue> rows;
        List<Issue> hits = new ArrayList<>();
        do {
            rows = issueRepository.search(questions(universeId).build(), pageable);
            List<String> keys = rows.getContent().stream().map(i -> String.valueOf(i.getIssueId())).toList();
            Map<String, String> bodies = keys.isEmpty() ? Map.of()
                    : textStore.readBatch(TextStoreEntityType.ISSUE, keys, QUESTION);
            for (Issue i : rows.getContent()) {
                IssueQuestion q = parseQuestion(i.getIssueId(), bodies.get(String.valueOf(i.getIssueId())));
                if (q != null && key.equals(IssueQuestion.targetKey(q.target()))) {
                    hits.add(i);
                }
            }
            pageable = pageable.next();
        } while (rows.hasNext());
        return toListDtos(hits);
    }

    private static IssueRepository.Filter.FilterBuilder questions(Long universeId) {
        return IssueRepository.Filter.builder().universeId(universeId).form(IssueRepository.Form.QUESTION);
    }

    /** 답 카드에 설 것 — {@link #answer} 와 같은 검사를 하고 아무것도 쓰지 않는다. */
    @Transactional(readOnly = true)
    public AnswerDraft answerDraft(Actor actor, Long id, IssueAnswerRequest r) {
        requireActor(actor);
        Issue issue = requireInScope(actor, id);
        return checkAnswer(actor, issue, r);
    }

    /** {@code labels} 는 고른 선택지(겹친 것을 뺀 순서 그대로), {@code text} 는 자유 답이다. 둘 다 비지는 않는다. */
    public record AnswerDraft(Long id, String title, IssueQuestion question, List<String> labels, String text,
                              Long branchVersionId) {
    }

    private AnswerDraft checkAnswer(Actor actor, Issue issue, IssueAnswerRequest r) {
        String body = textStore.read(TextStoreEntityType.ISSUE, String.valueOf(issue.getIssueId()), QUESTION);
        if (body == null || body.isBlank()) {
            throw invalid("질문 Issue 가 아닙니다.");
        }
        IssueQuestion q = parseQuestion(issue.getIssueId(), body);
        if (q == null) {
            throw invalid("질문 Issue 의 몸을 읽지 못해 답할 수 없습니다.");
        }
        if (!issue.isOpen() || q.answer() != null) {
            throw invalid("이미 닫힌 질문입니다.");
        }
        // System Admin 은 남의 Universe 의 질문도 읽고 다루지만 답하지는 못한다 — 답은 agent 가 답한 사람으로 그 사람의
        // Universe 에 서서 Semantic Layer 를 고치게 하므로, 남의 질문에 받으면 그 Universe 에는 아무것도 쓰지 못한 채 질문만 닫힌다.
        if (!issue.getUniverseId().equals(actor.universeId())) {
            throw invalid("다른 Universe 의 질문에는 답할 수 없습니다. 그 Universe 에 서서 답해 주세요.");
        }
        List<String> labels = new ArrayList<>();
        for (String raw : r == null || r.labels() == null ? List.<String>of() : r.labels()) {
            String label = trim(raw);
            if (label == null || labels.contains(label)) {
                continue;
            }
            if (q.options().stream().noneMatch(o -> o.label().equals(label))) {
                throw invalid("이 질문의 선택지가 아닙니다: " + label);
            }
            labels.add(label);
        }
        if (!q.multiSelect() && labels.size() > 1) {
            throw invalid("하나만 고르는 질문입니다.");
        }
        String text = limitBody(r == null ? null : r.text());
        if (labels.isEmpty() && text == null) {
            throw invalid("선택지를 고르거나 자유 답을 적어 주세요.");
        }
        Long branch = r == null ? null : r.branchVersionId();
        if (branch != null) {
            LayerVersion v = versionRepository.findById(branch).orElse(null);
            // main 도 이름과 ACTIVE 를 가진다 — 빼지 않으면 답 run 이 Branch 를 못 열고 main 이 그 사람의 답 Branch 로 남는다.
            if (v == null || v.getBranchName() == null || LayerVersion.MAIN_BRANCH_NAME.equals(v.getBranchName())
                    || !issue.getUniverseId().equals(v.getUniverseId()) || v.getStatus() != LayerVersionStatus.ACTIVE) {
                throw invalid("이 Universe 의 열린 Branch 가 아닙니다: " + branch);
            }
        }
        return new AnswerDraft(issue.getIssueId(), issue.getTitle(), q, labels, text, branch);
    }

    /**
     * 질문에 답한다. 답은 편집이 아니다 — 답을 기록하고 질문을 닫을 뿐, Semantic Layer 는 고치지 않는다.
     * 계약: 고른 선택지는 그 질문의 것이어야 하고, 하나만 고르는 질문에서는 하나까지다. 고른 것도 자유 답도 없으면 거절한다. 답하는 사람은 그 질문의 Universe 에 서 있어야 하고(System Admin 도), 지정한 Branch 는 이
     * Universe 의 열린 Branch 여야 한다.
     */
    public IssueDto answer(Actor actor, Long id, IssueAnswerRequest r) {
        requireActor(actor);
        // 행을 잠그고 읽는다 — 같은 질문에 두 요청이 함께 들어오면 둘 다 아직 답 없음을 보고 지나, 답을 덮어쓴다.
        Issue issue = lockInScope(actor, id);
        String key = String.valueOf(issue.getIssueId());
        AnswerDraft draft = checkAnswer(actor, issue, r);
        IssueQuestion q = draft.question();
        List<String> labels = draft.labels();
        String text = draft.text();
        Long branch = draft.branchVersionId();
        IssueQuestion answered = q.withAnswer(new IssueQuestion.Answer(labels, text, actor.userId(),
                LocalDateTime.now(), branch, null));
        textStore.write(TextStoreEntityType.ISSUE, key, QUESTION, json(answered));
        IssueEvent event = recorder.record(issue, actor, IssueEventType.ANSWERED, String.join(" · ", labels));
        if (text != null) {
            textStore.write(TextStoreEntityType.ISSUE_EVENT, String.valueOf(event.getIssueEventId()), BODY, text);
        }
        issue.close(IssueCloseReason.COMPLETED);
        recorder.record(issue, actor, IssueEventType.CLOSED, IssueCloseReason.COMPLETED.name());
        events.publishEvent(new QuestionAnswered(issue.getIssueId(), issue.getUniverseId(), actor.userId(), branch));
        return toDetailDto(issue);
    }

    /**
     * 답으로 돈 agent run 을 질문에 잇는다 — Trace 와, 고친 Branch 가 있으면 그 Branch. merge 가 그 Branch 의 Issue 를 닫는
     * 규칙은 이미 닫힌 질문에 아무것도 하지 않는다.
     */
    public void recordAnswerRun(Long universeId, Long id, String workflowId, Long branchVersionId, String actorId) {
        Issue issue = requireInScope(universeId, id);
        String key = String.valueOf(issue.getIssueId());
        IssueQuestion q = parseQuestion(issue.getIssueId(), textStore.read(TextStoreEntityType.ISSUE, key, QUESTION));
        if (q == null || q.answer() == null) {
            return;
        }
        Actor bot = new Actor(actorId, universeId, true);
        // 실패를 남기는 길에서는 run 의 행이 아직 없을 수 있다 — 연결을 거절하면 실패 까닭이 남지 않으니 가리키지만 않는다.
        String turn = workflowId != null && canPointAt(bot, issue.getUniverseId(), workflowId) ? workflowId : null;
        textStore.write(TextStoreEntityType.ISSUE, key, QUESTION,
                json(q.withAnswer(q.answer().withRun(branchVersionId, turn))));
        if (turn != null) {
            link(bot, id, new IssueLinkRequest(IssueLinkType.TRACE.name(), turn, null));
        }
        if (branchVersionId != null) {
            link(bot, id, new IssueLinkRequest(IssueLinkType.BRANCH.name(),
                    String.valueOf(branchVersionId), null));
        }
    }

    /** 질문 Issue 의 몸. 질문이 아니면 null. */
    @Transactional(readOnly = true)
    public IssueQuestion question(Long universeId, Long id) {
        Issue issue = requireInScope(universeId, id);
        return parseQuestion(issue.getIssueId(),
                textStore.read(TextStoreEntityType.ISSUE, String.valueOf(issue.getIssueId()), QUESTION));
    }

    private static IssueQuestion parseQuestion(Long issueId, String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return JsonMappers.DATE_AS_STRING.readValue(raw, IssueQuestion.class);
        } catch (JsonProcessingException e) {
            log.warn("질문 Issue #{} 의 몸을 읽지 못했습니다: {}", issueId, e.getOriginalMessage());
            return null;
        }
    }

    private static String json(IssueQuestion q) {
        try {
            return JsonMappers.DATE_AS_STRING.writeValueAsString(q);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    // ─── 신고 ────────────────────────────────────────────────────────────────

    /**
     * 사용자가 낸 신고를 Issue 로 연다 — 초안 카드 없이 여는 둘째 길이다. 담당자·기한은 비워 둔다. 신고자의 말은 열리는
     * 줄({@code createdBy})과 {@code thread} 의 신고자 줄이고, 운영자의 말은 {@code thread} 의 운영자 줄이다.
     *
     * <p>계약: 신원 판정은 부르는 쪽이 했다 — 신고 등록은 신고자 본인이, 옛 신고 옮기기는 기동이 부른다. {@code at} 이 null
     * 이면 지금이다. {@code closedAt} 이 있으면 답한 신고로 닫아 둔다.
     *
     * @return 연 Issue 의 id
     */
    public Long openVoc(Long universeId, String reporterId, IssueVoc voc, String title, String content,
                        LocalDateTime at, List<VocLine> thread, LocalDateTime closedAt) {
        requireUniverse(universeId);
        Issue issue = issueRepository.save(Issue.builder()
                .universeId(universeId)
                .title(requireTitle(cutColumn(trim(title) == null ? "VOC" : trim(title), TITLE_MAX)))
                .kind(IssueKind.VOC)
                .createdBy(reporterId == null ? "unknown" : reporterId)
                .createdAt(at)
                .build());
        String key = String.valueOf(issue.getIssueId());
        // 신고 본문은 사용자가 쓴 그대로다 — 상한을 넘었다고 신고를 거절하면 신고가 사라지고, 자르면 운영자가 뒷부분이 있었는지도 모른다.
        String body = trim(content);
        if (body != null) {
            textStore.write(TextStoreEntityType.ISSUE, key, BODY, body);
        }
        // 신고 기록의 turn 도 Issue 화면이 가리킨다 — 연결과 같이, 이 Universe 의 읽는 사람이 못 보는 turn 이면 싣지 않는다.
        IssueVoc kept = voc == null || recorder.readersSee(universeId, voc.workflowId()) ? voc
                : new IssueVoc(voc.vocId(), voc.reporterId(), null, voc.sessionId(), voc.utterance());
        textStore.write(TextStoreEntityType.ISSUE, key, VOC, json(kept));
        Actor reporter = new Actor(issue.getCreatedBy(), universeId, false);
        recorder.record(issue, reporter, IssueEventType.CREATED, VOC_MARK + (voc == null ? "" : voc.vocId()), at);
        if (kept != null && kept.workflowId() != null) {
            recorder.linkTrace(issue, kept.workflowId());
        }
        LocalDateTime last = issue.getCreatedAt();
        for (VocLine line : thread == null ? List.<VocLine>of() : thread) {
            String text = trim(line.body());
            if (text == null) {
                continue;
            }
            Actor who = new Actor(line.actorId() == null ? (line.operator() ? "operator" : issue.getCreatedBy())
                    : line.actorId(), universeId, false);
            IssueEvent e = recorder.record(issue, who, line.operator() ? IssueEventType.VOC_ANSWERED : IssueEventType.VOC_REPLIED,
                    null, line.at());
            textStore.write(TextStoreEntityType.ISSUE_EVENT, String.valueOf(e.getIssueEventId()), BODY, text);
            if (line.at() != null && line.at().isAfter(last)) {
                last = line.at();
            }
        }
        issue.touch(last);
        if (closedAt != null) {
            issue.close(IssueCloseReason.COMPLETED, closedAt);
            recorder.record(issue, new Actor("system", universeId, false), IssueEventType.CLOSED,
                    IssueCloseReason.COMPLETED.name(), closedAt);
        }
        return issue.getIssueId();
    }

    /** 신고자 답 카드에 설 것 — {@link #answerVoc} 와 같은 검사를 하고 아무것도 쓰지 않는다. */
    @Transactional(readOnly = true)
    public VocAnswerDraft vocAnswerDraft(Actor actor, Long id, String body, String reason) {
        requireActor(actor);
        return checkVocAnswer(requireInScope(actor, id), body, reason);
    }

    /** {@code closeReason} 은 답과 함께 닫을 때만 있다 — 이미 닫힌 신고에는 null 이다(닫힌 채 답을 받는다). */
    public record VocAnswerDraft(Long id, String title, boolean open, String text, String closeReason) {
    }

    private VocAnswerDraft checkVocAnswer(Issue issue, String body, String reason) {
        if (issue.getKind() != IssueKind.VOC) {
            throw invalid("VOC Issue 가 아닙니다.");
        }
        String text = limitBody(body);
        if (text == null) {
            throw invalid("답변이 비었습니다.");
        }
        // 답은 기록되는 순간 신고자에게 닿아 되돌릴 수 없다 — 사유를 알아볼 수 없으면 닫히지도 않은 채 답만 가니, 기록 전에 거절한다.
        IssueCloseReason why = parse(IssueCloseReason.class, reason);
        if (why == null && trim(reason) != null) {
            throw invalid("닫는 사유는 COMPLETED·NOT_PLANNED 중 하나여야 합니다: " + reason);
        }
        return new VocAnswerDraft(issue.getIssueId(), issue.getTitle(), issue.isOpen(), text,
                issue.isOpen() && why != null ? why.name() : null);
    }

    /**
     * 운영자가 신고자에게 답한다 — 이 줄만 신고자에게 보인다(댓글은 운영자끼리의 말이다). 답은 차례를 신고자에게 넘길 뿐 닫지 않는다:
     * 되묻는 답도 같은 칸으로 간다. {@code reason} 이 있으면 열린 신고를 그 사유로 함께 닫는다. 닫힌 신고에 다시 답해도 닫힌 채다.
     */
    public IssueDto answerVoc(Actor actor, Long id, String body, String reason) {
        requireActor(actor);
        Issue issue = lockInScope(actor, id);
        VocAnswerDraft draft = checkVocAnswer(issue, body, reason);
        String text = draft.text();
        IssueCloseReason why = draft.closeReason() == null ? null : IssueCloseReason.valueOf(draft.closeReason());
        IssueEvent event = recorder.record(issue, actor, IssueEventType.VOC_ANSWERED, null);
        textStore.write(TextStoreEntityType.ISSUE_EVENT, String.valueOf(event.getIssueEventId()), BODY, text);
        if (issue.isOpen() && why != null) {
            issue.close(why);
            recorder.record(issue, actor, IssueEventType.CLOSED, why.name());
        } else {
            issue.touch();
        }
        events.publishEvent(new VocAnswered(issue.getIssueId()));
        return toDetailDto(issue);
    }

    /**
     * 신고자가 이어 말한다 — 닫힌 신고면 다시 연다. 계약: 신고자 본인인지는 부르는 쪽이 신고 행으로 판정했다.
     */
    public void replyVoc(Long id, String reporterId, String body) {
        Issue issue = issueRepository.lockById(id == null ? -1L : id)
                .filter(i -> i.getKind() == IssueKind.VOC)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND, "VOC 를 찾을 수 없습니다."));
        String text = limitBody(body);
        if (text == null) {
            throw invalid("빈 답글은 남길 수 없습니다.");
        }
        Actor reporter = new Actor(reporterId, issue.getUniverseId(), false);
        IssueEvent event = recorder.record(issue, reporter, IssueEventType.VOC_REPLIED, null);
        textStore.write(TextStoreEntityType.ISSUE_EVENT, String.valueOf(event.getIssueEventId()), BODY, text);
        if (issue.isOpen()) {
            issue.touch();
        } else {
            issue.reopen();
            recorder.record(issue, reporter, IssueEventType.REOPENED, null);
        }
    }

    /**
     * 신고 Issue 행을 잠근다 — 신고 행도 잠그는 쪽이 신고 행보다 먼저 부른다. 답({@link #answerVoc})이 이 행을 잡은 채 신고 행을
     * 기다리므로, 거꾸로 잡으면 둘이 서로를 기다린다.
     *
     * <p>계약: 트랜잭션 안에서, 그 트랜잭션의 첫 Issue 조회로 부른다.
     */
    public void lockVoc(Long id) {
        issueRepository.lockById(id == null ? -1L : id);
    }

    /**
     * 신고자에게 보이는 대화 — 운영자의 답과 신고자의 답글만, 쓴 순서대로. 계약: 범위를 보지 않는다 — 신고자 본인인지는 부르는
     * 쪽이 판정했다.
     */
    @Transactional(readOnly = true)
    public Map<Long, List<IssueEventDto>> vocConversations(Collection<Long> issueIds) {
        List<Long> ids = issueIds == null ? List.of() : issueIds.stream().filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return Map.of();
        }
        List<IssueEvent> lines = new ArrayList<>();
        for (IssueEventType t : List.of(IssueEventType.VOC_ANSWERED, IssueEventType.VOC_REPLIED)) {
            lines.addAll(eventRepository.findByIssueIdInAndType(ids, t));
        }
        lines.sort((a, b) -> a.getIssueEventId().compareTo(b.getIssueEventId()));
        Map<String, String> bodies = lines.isEmpty() ? Map.of() : textStore.readBatch(TextStoreEntityType.ISSUE_EVENT,
                lines.stream().map(e -> String.valueOf(e.getIssueEventId())).toList(), BODY);
        Map<Long, List<IssueEventDto>> out = new LinkedHashMap<>();
        for (IssueEvent e : lines) {
            out.computeIfAbsent(e.getIssueId(), k -> new ArrayList<>())
                    .add(toEventDto(e, bodies.get(String.valueOf(e.getIssueEventId())), Map.of()));
        }
        return out;
    }

    /**
     * 운영자가 이 신고 Issue 에 한 번이라도 답했는지 — 대화의 답 줄로 가른다. 계약: 범위를 보지 않는다 — 신고자 본인인지는
     * 부르는 쪽이 판정했다.
     */
    @Transactional(readOnly = true)
    public boolean vocAnswered(Long id) {
        return id != null && !eventRepository.findByIssueIdInAndType(List.of(id), IssueEventType.VOC_ANSWERED).isEmpty();
    }

    /**
     * 이 중 대화의 마지막 줄이 운영자의 답인 신고 Issue 와 그 답의 시각 — 본문은 읽지 않는다. 계약: 범위를 보지 않는다 — 신고자
     * 본인인지는 부르는 쪽이 판정했다.
     */
    @Transactional(readOnly = true)
    public Map<Long, LocalDateTime> vocAnsweredLast(Collection<Long> issueIds) {
        List<Long> ids = issueIds == null ? List.of() : issueIds.stream().filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return Map.of();
        }
        Map<Long, Long> lastReply = new LinkedHashMap<>();
        for (IssueEvent e : eventRepository.findByIssueIdInAndType(ids, IssueEventType.VOC_REPLIED)) {
            lastReply.merge(e.getIssueId(), e.getIssueEventId(), Math::max);
        }
        Map<Long, IssueEvent> lastAnswer = new LinkedHashMap<>();
        for (IssueEvent e : eventRepository.findByIssueIdInAndType(ids, IssueEventType.VOC_ANSWERED)) {
            lastAnswer.merge(e.getIssueId(), e, (a, b) -> a.getIssueEventId() > b.getIssueEventId() ? a : b);
        }
        return lastAnswer.values().stream()
                .filter(a -> !lastReply.containsKey(a.getIssueId()) || a.getIssueEventId() > lastReply.get(a.getIssueId()))
                .collect(Collectors.toMap(IssueEvent::getIssueId, IssueEvent::getCreatedAt));
    }

    private Issue createdFromDraft(String draftMark) {
        for (IssueEvent e : eventRepository.findByTypeAndDetailOrderByIssueEventIdDesc(IssueEventType.CREATED, draftMark)) {
            Issue i = issueRepository.findById(e.getIssueId()).orElse(null);
            if (i != null) {
                return i;
            }
        }
        return null;
    }

    /** 신고자가 신고를 내렸다 — 그 신고 Issue 를 타임라인·연결·본문째 지운다. 계약: 철회할 수 있는지는 부르는 쪽이 판정했다. */
    public void deleteVoc(Long id) {
        issueRepository.findById(id == null ? -1L : id)
                .filter(i -> i.getKind() == IssueKind.VOC)
                .ifPresent(i -> deleteIssues(List.of(i.getIssueId())));
    }

    private static String json(IssueVoc v) {
        try {
            return JsonMappers.DATE_AS_STRING.writeValueAsString(v);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static IssueVoc parseVoc(Long issueId, String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return JsonMappers.DATE_AS_STRING.readValue(raw, IssueVoc.class);
        } catch (JsonProcessingException e) {
            log.warn("신고 Issue #{} 의 몸을 읽지 못했습니다: {}", issueId, e.getOriginalMessage());
            return null;
        }
    }

    /** Universe 해체 — 그 Universe 의 Issue 와 타임라인·연결·본문을 자식부터 지운다. */
    public void deleteUniverse(Long universeId) {
        deleteIssues(issueRepository.findByUniverseId(universeId).stream().map(Issue::getIssueId).toList());
    }

    private void deleteIssues(List<Long> ids) {
        // Issue 가 IN 한도(Oracle 1000)를 넘는 Universe 도 해체가 끝나도록 청크마다 자식부터 지운다.
        for (int from = 0; from < ids.size(); from += InListChunks.SIZE) {
            deleteIssueChunk(ids.subList(from, Math.min(from + InListChunks.SIZE, ids.size())));
        }
    }

    private void deleteIssueChunk(List<Long> ids) {
        List<String> commentIds = new ArrayList<>();
        for (IssueEventType withBody : IssueEventType.values()) {
            if (withBody.hasBody()) {
                eventRepository.findByIssueIdInAndType(ids, withBody)
                        .forEach(e -> commentIds.add(String.valueOf(e.getIssueEventId())));
            }
        }
        if (!commentIds.isEmpty()) {
            textStore.deleteByEntityIds(TextStoreEntityType.ISSUE_EVENT, commentIds);
        }
        textStore.deleteByEntityIds(TextStoreEntityType.ISSUE, ids.stream().map(String::valueOf).toList());
        eventRepository.deleteByIssueIdIn(ids);
        linkRepository.deleteByIssueIdIn(ids);
        issueRepository.deleteAllById(ids);
    }

    // ─── 내부 ────────────────────────────────────────────────────────────────

    private record ResolvedLink(IssueLinkType type, String refId, String label) {
    }

    private ResolvedLink resolveLink(Actor linker, Long universeId, IssueKind issueKind, IssueLinkRequest r) {
        if (r == null) {
            throw invalid("연결이 비었습니다.");
        }
        IssueLinkType type = parse(IssueLinkType.class, r.type());
        if (type == null) {
            throw invalid("연결 종류를 알 수 없습니다: " + r.type());
        }
        // merge 는 신고 Issue 를 닫지 않는다 — 닫는 연결이 달리면 화면은 닫힌다 하고 merge 는 닫지 않는다.
        if (issueKind == IssueKind.VOC && type.closesOnMerge()) {
            throw invalid("VOC Issue 에는 닫는 연결을 걸 수 없습니다 — merge 는 VOC 를 닫지 않습니다. 참조(PULL_REQUEST_REF)로 연결하거나,"
                    + " 이 VOC Issue 를 연결한 Work Issue 에 거세요.");
        }
        String ref = trim(r.refId());
        if (ref == null || ref.length() > REF_MAX) {
            throw invalid("연결 대상이 비었거나 깁니다.");
        }
        // 모르는 turn 과 못 보는 turn 을 같은 말로 거절한다 — 어느 쪽인지 흘리지 않는다.
        if (type == IssueLinkType.TRACE && !canPointAt(linker, universeId, ref)) {
            throw invalid("이 Universe 에서 볼 수 있는 Trace turn 이 아닙니다: " + ref);
        }
        String label = cutColumn(trim(r.label()), LABEL_MAX);
        if (type.pointsAtBranch()) {
            // merge 가 이 연결로 Issue 를 닫으므로 같은 Universe 의 Branch 만 받는다 — 남의 Branch 의 merge 가 이 Issue 를 닫지 않게.
            // main commit 도 이름(main)을 갖지만 Branch 가 아니다 — merge 가 main commit 을 합친 Branch 로 부르는 일이 없어 영영 닫히지 않는다.
            LayerVersion branch = parseLong(ref) == null ? null : versionRepository.findById(parseLong(ref)).orElse(null);
            if (branch == null || branch.getBranchName() == null || !universeId.equals(branch.getUniverseId())
                    || LayerVersion.MAIN_BRANCH_NAME.equals(branch.getBranchName())) {
                throw invalid("이 Universe 의 Branch 가 아닙니다: " + ref);
            }
            ref = String.valueOf(branch.getVersionId());
            if (label == null) {
                label = cutColumn(type != IssueLinkType.BRANCH && branch.getPrTitle() != null
                        ? branch.getPrTitle() : branch.getBranchName(), LABEL_MAX);
            }
        }
        return new ResolvedLink(type, ref, label);
    }

    // 연결은 그 Issue 를 읽는 모든 사람에게 보인다 — 거는 사람이 볼 수 있어도 다른 Universe 에서 답한 turn 이면 읽는 사람들은 못 보는
    // turn 을 가리키게 되고, 그 Universe 에서 답했어도 거는 사람이 못 보는 turn 이면 연결이 그 사람에게 turn 을 여는 길이 된다.
    private boolean canPointAt(Actor linker, Long universeId, String workflowId) {
        Workflow turn = recorder.turnOf(workflowId);
        return turn != null && turnAccess.readersIn(universeId, turn)
                && turnAccess.canSee(turn, linker.userId(), userRoleService.rolesOfUserId(linker.userId()));
    }

    // 같은 Branch 를 닫는 연결과 참조는 함께 서지 않는다 — 둘 다 서면 화면은 참조라 하는데 merge 가 닫는다.
    private static boolean otherWayToSameBranch(IssueLinkType a, String aRef, IssueLinkType b, String bRef) {
        return a.pointsAtBranch() && b.pointsAtBranch() && aRef.equals(bRef) && a.closesOnMerge() != b.closesOnMerge();
    }

    private Issue requireInScope(Actor actor, Long id) {
        if (actor != null && actor.allUniverses()) {
            return issueRepository.findById(id == null ? -1L : id)
                    .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND, "Issue 를 찾을 수 없습니다: " + id));
        }
        return requireInScope(actor == null ? null : actor.universeId(), id);
    }

    // 차례를 보고 닫거나 다시 여는 길은 행을 잠그고 읽는다 — 닫기의 차례 판정과 커밋 사이에 신고자의 답글이 들면, 답글은 아직
    // 열린 신고 Issue 를 보고 다시 열지 않고 닫기는 그 답글 위에서 닫아, 신고자의 마지막 말이 답 없이 큐에서 사라진다.
    private Issue lockInScope(Actor actor, Long id) {
        return issueRepository.lockById(id == null ? -1L : id)
                .filter(i -> actor.allUniverses() || actor.universeId().equals(i.getUniverseId()))
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND, "Issue 를 찾을 수 없습니다: " + id));
    }

    private Issue requireInScope(Long universeId, Long id) {
        requireUniverse(universeId);
        return issueRepository.findById(id == null ? -1L : id)
                .filter(i -> universeId.equals(i.getUniverseId()))
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND, "Issue 를 찾을 수 없습니다: " + id));
    }

    private void requireAssignee(Long universeId, String assigneeId) {
        boolean known = assignees(universeId).stream().anyMatch(a -> a.userId().equals(assigneeId));
        if (!known) {
            throw invalid("담당자는 이 Universe 에서 Issue 를 다루는 사람이어야 합니다: " + assigneeId);
        }
    }

    private static void requireActor(Actor actor) {
        if (actor == null || actor.userId() == null) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHENTICATED);
        }
        if (!actor.allUniverses()) {
            requireUniverse(actor.universeId());
        }
    }

    static void requireUniverse(Long universeId) {
        if (universeId == null) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED, "Issue 에는 Universe 배정이 필요합니다.");
        }
    }

    static String requireTitle(String raw) {
        String title = trim(raw);
        if (title == null) {
            throw invalid("제목이 비었습니다.");
        }
        if (Utf8Text.prefixEndWithinBytes(title, TITLE_MAX) < title.length()) {
            throw invalid("제목은 UTF-8 " + TITLE_MAX + "바이트(한글 약 " + TITLE_MAX / 3 + "자) 이내여야 합니다.");
        }
        return title;
    }

    private static IssueKind requireKind(String raw) {
        IssueKind kind = parse(IssueKind.class, raw);
        // 신고 Issue 는 신고 등록만, QuFeed Issue 는 알림 응답만 연다 — 사람이 고르는 종류가 아니다.
        if (kind == null || !kind.pickable()) {
            throw invalid("종류는 SEMANTIC_LAYER·GOLD_SQL·BUSINESS_REQUEST 중 하나여야 합니다: " + raw);
        }
        return kind;
    }

    private static IssueKind requireKindChange(Issue issue, String raw) {
        // 지금 종류를 그대로 보낸 것은 바꾸는 것이 아니다 — 고를 수 있는 종류인지 보기 전에 견줘야 신고·QuFeed Issue 의
        // 수정이 통째로 거절되지 않는다.
        if (parse(IssueKind.class, raw) == issue.getKind()) {
            return issue.getKind();
        }
        IssueKind kind = requireKind(raw);
        if (!issue.getKind().pickable()) {
            throw invalid((issue.getKind() == IssueKind.VOC ? "VOC" : "QuFeed")
                    + " Issue 의 종류는 바꿀 수 없습니다 — 고칠 일이 있으면 이 Issue 를 연결한 Issue 를 따로 만드세요.");
        }
        return kind;
    }


    private static LocalDate parseDate(String raw) {
        String s = trim(raw);
        if (s == null) {
            return null;
        }
        try {
            return LocalDate.parse(s);
        } catch (DateTimeParseException e) {
            throw invalid("기한은 yyyy-MM-dd 여야 합니다: " + raw);
        }
    }

    private static String limitBody(String raw) {
        String s = raw == null || raw.isBlank() ? null : raw.strip();
        if (s != null && s.length() > BODY_MAX) {
            throw invalid("본문은 " + BODY_MAX + "자 이내여야 합니다.");
        }
        return s;
    }

    private List<IssueDto> toListDtos(List<Issue> issues) {
        if (issues.isEmpty()) {
            return List.of();
        }
        List<Long> ids = issues.stream().map(Issue::getIssueId).toList();
        Map<Long, List<IssueLinkDto>> links = linkRepository.findByIssueIdIn(ids).stream()
                .sorted((a, b) -> a.getIssueLinkId().compareTo(b.getIssueLinkId()))
                .collect(Collectors.groupingBy(IssueLink::getIssueId, LinkedHashMap::new,
                        Collectors.mapping(IssueService::toLinkDto, Collectors.toList())));
        Map<String, String> names = userNames.namesOf(issues.stream()
                .flatMap(i -> Stream.of(i.getAssigneeId(), i.getCreatedBy())).toList());
        List<String> keys = ids.stream().map(String::valueOf).toList();
        Map<String, String> questions = textStore.readBatch(TextStoreEntityType.ISSUE, keys, QUESTION);
        Map<String, String> vocs = textStore.readBatch(TextStoreEntityType.ISSUE, keys, VOC);
        Set<Long> reporterTurn = reporterTurn(issues.stream()
                .filter(i -> i.getKind() == IssueKind.VOC && i.isOpen()).map(Issue::getIssueId).toList());
        return issues.stream()
                .map(i -> toDto(i, links.getOrDefault(i.getIssueId(), List.of()), names, null, null,
                        parseQuestion(i.getIssueId(), questions.get(String.valueOf(i.getIssueId()))),
                        parseVoc(i.getIssueId(), vocs.get(String.valueOf(i.getIssueId()))),
                        vocTurn(i, reporterTurn.contains(i.getIssueId()))))
                .toList();
    }

    private IssueDto toDetailDto(Issue issue) {
        String id = String.valueOf(issue.getIssueId());
        List<IssueEvent> events = eventRepository.findByIssueIdOrderByIssueEventIdAsc(issue.getIssueId());
        List<String> commentIds = events.stream()
                .filter(e -> e.getType().hasBody())
                .map(e -> String.valueOf(e.getIssueEventId())).toList();
        Map<String, String> bodies = commentIds.isEmpty() ? Map.of()
                : textStore.readBatch(TextStoreEntityType.ISSUE_EVENT, commentIds, BODY);
        List<String> people = new ArrayList<>();
        people.add(issue.getAssigneeId());
        people.add(issue.getCreatedBy());
        for (IssueEvent e : events) {
            people.add(e.getActorId());
            if (e.getType() == IssueEventType.ASSIGNED) {
                people.add(e.getDetail());
            }
        }
        Map<String, String> names = userNames.namesOf(people);
        List<IssueEventDto> eventDtos = events.stream()
                .map(e -> toEventDto(e, bodies.get(String.valueOf(e.getIssueEventId())), names))
                .toList();
        List<IssueLinkDto> links = linkRepository.findByIssueIdOrderByIssueLinkIdAsc(issue.getIssueId()).stream()
                .map(IssueService::toLinkDto).toList();
        boolean operatorSpokeLast = issue.getKind() == IssueKind.VOC && issue.isOpen()
                && reporterTurn(List.of(issue.getIssueId())).contains(issue.getIssueId());
        return toDto(issue, links, names, textStore.read(TextStoreEntityType.ISSUE, id, BODY), eventDtos,
                parseQuestion(issue.getIssueId(), textStore.read(TextStoreEntityType.ISSUE, id, QUESTION)),
                parseVoc(issue.getIssueId(), textStore.read(TextStoreEntityType.ISSUE, id, VOC)),
                vocTurn(issue, operatorSpokeLast));
    }

    /**
     * 운영자가 마지막으로 말한 신고 Issue — 신고자 차례다. 대화 줄의 순서는 줄 id 순서이고, 운영자가 다시 연 줄도 차례를 끊는다.
     * 함정: 같은 판정이 {@link IssueRepository#REPORTER_TURN} 에 한 벌 더 있다 — 한쪽을 고치면 다른 쪽도 고친다.
     */
    private Set<Long> reporterTurn(Collection<Long> vocIssueIds) {
        if (vocIssueIds.isEmpty()) {
            return Set.of();
        }
        Map<Long, Long> lastAnswer = lastLineIds(vocIssueIds, IssueEventType.VOC_ANSWERED);
        Map<Long, Long> lastReply = lastLineIds(vocIssueIds, IssueEventType.VOC_REPLIED);
        Map<Long, Long> lastReopen = lastLineIds(vocIssueIds, IssueEventType.REOPENED);
        return lastAnswer.entrySet().stream()
                .filter(e -> Math.max(lastReply.getOrDefault(e.getKey(), Long.MIN_VALUE),
                        lastReopen.getOrDefault(e.getKey(), Long.MIN_VALUE)) < e.getValue())
                .map(Map.Entry::getKey)
                .collect(Collectors.toSet());
    }

    private Map<Long, Long> lastLineIds(Collection<Long> issueIds, IssueEventType type) {
        return eventRepository.findByIssueIdInAndType(issueIds, type).stream()
                .collect(Collectors.toMap(IssueEvent::getIssueId, IssueEvent::getIssueEventId, Math::max));
    }

    /** 차례는 열린 신고 Issue 에만 있다. */
    private static String vocTurn(Issue i, boolean operatorSpokeLast) {
        if (i.getKind() != IssueKind.VOC || !i.isOpen()) {
            return null;
        }
        return operatorSpokeLast ? VOC_TURN_REPORTER : VOC_TURN_OPERATOR;
    }

    private static IssueDto toDto(Issue i, List<IssueLinkDto> links, Map<String, String> names, String body,
                                  List<IssueEventDto> events, IssueQuestion question, IssueVoc voc, String vocTurn) {
        return new IssueDto(i.getIssueId(), i.getUniverseId(), i.getTitle(), i.getKind().name(), i.getState().name(),
                i.getCloseReason() == null ? null : i.getCloseReason().name(),
                i.getAssigneeId(), i.getAssigneeId() == null ? null : names.getOrDefault(i.getAssigneeId(), i.getAssigneeId()),
                i.getDueDate(), i.getCreatedBy(), i.getCreatedBy() == null ? null : names.get(i.getCreatedBy()), i.getCreatedAt(), i.getUpdatedAt(), i.getClosedAt(),
                links, body, events, forReader(question), voc, vocTurn);
    }

    /**
     * 근거 표는 질문을 연 run 의 판정으로 가린 사본이라 원본이 없다 — 원본 예외는 역할의 기본 판정으로 내려간다. 일반 사용자
     * 판정으로 가리지 않은 표는 어느 컬럼이 Hide from users 인지 남아 있지 않아, 일반 사용자에게는 모든 칸을 가린다.
     */
    private static IssueQuestion forReader(IssueQuestion q) {
        IssueQuestion.Evidence ev = q == null ? null : q.evidence();
        if (ev == null || ev.rows() == null || MaskingView.CUSTOMER.name().equals(ev.verdict())) {
            return q;
        }
        MaskingView view = MaskingViewer.currentView();
        boolean operator = view == MaskingView.ORIGINAL
                ? MaskingViewer.isOperator(AuthContext.getCurrentRoles()) : view.operatorVerdict();
        if (operator) {
            return q;
        }
        List<List<String>> masked = ev.rows().stream()
                .map(r -> r == null ? r : r.stream().map(MaskFormat.FULL::apply).toList())
                .toList();
        return new IssueQuestion(q.source(), q.runId(), q.target(), q.header(), q.question(), q.options(),
                q.multiSelect(), new IssueQuestion.Evidence(ev.sql(), ev.columns(), masked, ev.note(), ev.verdict()),
                q.answer());
    }

    private static IssueLinkDto toLinkDto(IssueLink l) {
        return new IssueLinkDto(l.getIssueLinkId(), l.getType().name(), l.getRefId(), l.getLabel());
    }

    private static IssueEventDto toEventDto(IssueEvent e, String body, Map<String, String> names) {
        String detailName = e.getType() == IssueEventType.ASSIGNED && e.getDetail() != null ? names.get(e.getDetail()) : null;
        return new IssueEventDto(e.getIssueEventId(), e.getType().name(), e.getActorId(),
                e.getActorId() == null ? null : names.get(e.getActorId()),
                Boolean.TRUE.equals(e.getViaAgent()), e.getDetail(), detailName, body, e.getCreatedAt());
    }

    static BusinessException invalid(String message) {
        return new BusinessException(ExceptionMessage.INVALID_INPUT, message);
    }

    static <E extends Enum<E>> E parse(Class<E> type, String name) {
        String s = trim(name);
        if (s == null) {
            return null;
        }
        try {
            return Enum.valueOf(type, s.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static Long parseLong(String s) {
        try {
            return Long.valueOf(s);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    static String trim(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }

    static String cut(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }

    static String cutColumn(String s, int maxBytes) {
        return s == null ? null : Utf8Text.truncateToBytes(s, maxBytes);
    }

}
