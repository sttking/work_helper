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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;

import java.time.Clock;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 제목 검색어의 {@code _}·{@code %} 가 와일드카드로 읽혀 글자 그대로 찾을 수 없던 결함(#7272)을 막는다.
 */
class IssueTitleSearchLiteralTest extends BaseIntegrationTest {

    private static final Long UNIVERSE = 910_302L;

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

    private final IssueService.Actor actor = new IssueService.Actor("issue-title", UNIVERSE, false);
    private IssueService issueService;

    @BeforeEach
    void setUp() {
        issueService = new IssueService(issueRepository, eventRepository, linkRepository, textStore, userRepository,
                userNames, userRoleService, settingService, versionRepository, events, universeRepository,
                workflowRepository, turnAccess, Clock.systemDefaultZone());
        for (String title : new String[] {"a_b", "axb", "100% done", "1000 done", "back\\slash", "Mixed Case"}) {
            issueService.create(actor, new IssueCreateRequest(title, null, "SEMANTIC_LAYER", null, null, null, false,
                    "draft-" + UUID.randomUUID()));
        }
    }

    @Test
    void 밑줄은_한_글자_와일드카드가_아니라_밑줄_글자로_찾는다() {
        assertThat(titles("a_b")).containsExactly("a_b");
    }

    @Test
    void 퍼센트는_임의_문자열이_아니라_퍼센트_글자로_찾는다() {
        assertThat(titles("100%")).containsExactly("100% done");
    }

    @Test
    void 역슬래시도_글자로_찾고_대소문자는_가리지_않는다() {
        assertThat(titles("k\\s")).containsExactly("back\\slash");
        assertThat(titles("MIXED")).containsExactly("Mixed Case");
    }

    private List<String> titles(String q) {
        return issueService.search(actor, new IssueService.Search(null, null, null, null, null, q, null), 0, 50)
                .content().stream().map(IssueDto::title).toList();
    }
}
