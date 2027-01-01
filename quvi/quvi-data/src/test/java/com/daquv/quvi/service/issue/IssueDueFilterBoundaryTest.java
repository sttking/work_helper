package com.daquv.quvi.service.issue;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.issue.IssueCreateRequest;
import com.daquv.quvi.dto.issue.IssueDto;
import com.daquv.quvi.repository.IssueEventRepository;
import com.daquv.quvi.repository.IssueLinkRepository;
import com.daquv.quvi.repository.IssueRepository;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.user.UserNameService;
import com.daquv.quvi.service.user.UserRoleService;
import com.daquv.quvi.service.workflow.TurnAccess;
import com.daquv.quvi.util.ProductZone;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 기한으로 거르면 overdue 는 오늘보다 앞선 기한만, week 는 오늘부터 7일 뒤까지의 기한을 고르고,
 * 둘 다 기한 없는 Issue 는 고르지 않는다. 오늘은 제품 존(Asia/Seoul)의 달력 날짜이지 JVM 존의 날짜가 아니다.
 *
 * Rule: ISS-C3
 */
class IssueDueFilterBoundaryTest extends BaseIntegrationTest {

    private static final Long UNIVERSE = 910_301L;
    private static final LocalDate TODAY = LocalDate.of(2026, 3, 10);

    @Autowired private IssueRepository issueRepository;
    @Autowired private IssueEventRepository eventRepository;
    @Autowired private IssueLinkRepository linkRepository;
    @Autowired private TextStoreService textStore;
    @Autowired private UserRepository userRepository;
    @Autowired private UserNameService userNames;
    @Autowired private UserRoleService userRoleService;
    @Autowired private SettingService settingService;
    @Autowired private LayerVersionRepository versionRepository;
    @Autowired private ApplicationEventPublisher events;
    @Autowired private UniverseRepository universeRepository;
    @Autowired private WorkflowRepository workflowRepository;
    @Autowired private TurnAccess turnAccess;

    private final IssueService.Actor actor = new IssueService.Actor("issue-due", UNIVERSE, false);
    private IssueService issueService;

    @BeforeEach
    void setUp() {
        Clock clock = Clock.fixed(TODAY.atStartOfDay(ProductZone.ZONE).toInstant(), ProductZone.ZONE);
        issueService = new IssueService(issueRepository, eventRepository, linkRepository, textStore, userRepository,
                userNames, userRoleService, settingService, versionRepository, events, universeRepository,
                workflowRepository, turnAccess, clock);
        for (int offset : new int[] {-1, 0, 7, 8}) {
            create("due" + offset, TODAY.plusDays(offset).toString());
        }
        create("no-due", null);
    }

    @Test
    void overdue_는_어제_기한까지_고르고_오늘_기한은_고르지_않는다() {
        assertThat(titles("overdue")).containsExactly("due-1");
    }

    @Test
    void week_는_7일_뒤_기한까지_고르고_8일_뒤_기한은_고르지_않는다() {
        assertThat(titles("week")).contains("due0", "due7").doesNotContain("due8", "no-due");
    }

    @Test
    void 운영_생성자의_시계는_JVM_존이_아니라_제품_존을_쓴다() {
        IssueService production = new IssueService(issueRepository, eventRepository, linkRepository, textStore,
                userRepository, userNames, userRoleService, settingService, versionRepository, events,
                universeRepository, workflowRepository, turnAccess);

        assertThat(((Clock) ReflectionTestUtils.getField(production, "clock")).getZone()).isEqualTo(ProductZone.ZONE);
    }

    private List<String> titles(String due) {
        return issueService.search(actor, new IssueService.Search(null, null, null, null, due, null, null), 0, 50)
                .content().stream().map(IssueDto::title).toList();
    }

    private void create(String title, String dueDate) {
        issueService.create(actor, new IssueCreateRequest(title, null, "SEMANTIC_LAYER", null, dueDate, null, false,
                "draft-" + UUID.randomUUID()));
    }
}
