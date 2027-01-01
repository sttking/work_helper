package com.daquv.quvi.chat.service;

import com.daquv.quvi.chat.dto.ChatVocCreateRequest;
import com.daquv.quvi.chat.dto.ChatVocDto;
import com.daquv.quvi.chat.dto.NotificationReportRequest;
import com.daquv.quvi.chat.dto.NotificationResponseView;
import com.daquv.quvi.config.PublicBaseUrl;
import com.daquv.quvi.dto.nl2sql.Nl2sqlResultPageDto;
import com.daquv.quvi.dto.nl2sql.Nl2sqlSqlItem;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.issue.QuFeedThreadService;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultRowsService;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultStorageService;
import com.daquv.quvi.service.nl2sql.Nl2sqlRowsFileService;
import com.daquv.quvi.service.notification.NotificationGate;
import com.daquv.quvi.service.notification.NotificationResponseLink;
import com.daquv.quvi.service.sql.access.AccessNotices;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — [응답하기] 화면이 근거 표 뒤로 이어 보인 행도 기록·신고에 고를 수 있고, 고른 그 행은 남길 때 같은 길로
 * 다시 읽어 화면에서 본 값과 같을 때만 남는다. 저장본이면 근거 표 바로 뒤부터, 다시 조회했으면 여는 사람의 결과를 처음부터 잇는다.
 * 화면의 근거 표는 알림에 실린 행 수로 자른다 — 보낸 뒤 근거 표 최대 행이 바뀌어도 받은 메일과 같다. 다시 조회한 행은 여는 사람에게
 * 건 Access Rule 의 고지와 이름표를 함께 보인다.
 */
class NotificationResponseMoreRowsTest {

    private static final Long UNIVERSE = 7L;
    private static final String READER = "kim";
    private static final Instant SENT = Instant.parse("2026-11-03T00:00:00Z");
    private static final List<String> NOTICES = AccessNotices.build(true, Set.of("aggregate"));
    private static final List<Map<String, Object>> RULES = List.of(Map.of("table", "Lots", "type", "where"));

    private final NotificationResponseLink link =
            new NotificationResponseLink(new byte[32], Clock.fixed(SENT, ZoneOffset.UTC), new PublicBaseUrl("https://quvi.example"));
    private final Nl2sqlResultRowsService rowsService = mock(Nl2sqlResultRowsService.class);
    private final List<ChatVocCreateRequest> created = new ArrayList<>();
    // 그 turn 의 저장본 — 앞 둘은 근거 표에 실린 행이다.
    private List<String> stored = List.of("A1", "A2", "B3", "B4", "B5");
    // 여는 사람의 신원으로 다시 읽은 결과 — 근거 표와 다른 행 집합이다.
    private List<String> viewer = List.of("C1", "A2", "C3");
    private boolean reread;
    private final NotificationGate gate = mock(NotificationGate.class);
    private NotificationResponseService service;
    private String token;

    @BeforeEach
    void setUp() {
        SettingService settingService = mock(SettingService.class);
        when(settingService.universeIdOf(READER)).thenReturn(UNIVERSE);
        when(gate.maxEvidenceRows(anyLong())).thenReturn(2);
        Nl2sqlResultStorageService storage = mock(Nl2sqlResultStorageService.class);
        when(storage.noticedPage(anyString(), anyInt(), anyInt())).thenAnswer(inv -> page(stored.size(),
                stored.subList(0, Math.min(stored.size(), (int) inv.getArgument(2))).stream()
                        .map(NotificationResponseMoreRowsTest::row).toList(), false));
        Nl2sqlRowsFileService rowsFileService = mock(Nl2sqlRowsFileService.class);
        when(rowsFileService.openableAsViewer(anyString(), anyInt())).thenReturn(true);
        ChatVocService chatVocService = mock(ChatVocService.class);
        when(chatVocService.createForNotification(any())).thenAnswer(inv -> {
            created.add(inv.getArgument(0));
            return new ChatVocDto((long) created.size(), READER, UNIVERSE, null, null, null, null, null, null, null,
                    null, null, false, false, List.of(), null, false);
        });
        service = new NotificationResponseService(link, settingService, gate, storage, chatVocService,
                mock(QuFeedThreadService.class),
                rowsFileService, rowsService, new TransactionTemplate(mock(PlatformTransactionManager.class)));
        UserFixtures.setAuthentication(UserFixtures.createUser(READER), Set.of());
        String url = link.url(UNIVERSE, "wf-1", 0, 2, "생산팀", "operator", null);
        token = url.substring(url.indexOf("?t=") + 3);
        when(rowsService.continueAsViewer(eq("wf-1"), eq(0), anyInt(), anyInt())).thenAnswer(inv -> {
            int from = inv.getArgument(2);
            int limit = inv.getArgument(3);
            int start = reread ? 0 : from;
            List<String> rows = reread ? viewer : stored;
            List<Object[]> out = rows.subList(Math.min(start, rows.size()), Math.min(rows.size(), start + limit)).stream()
                    .map(NotificationResponseMoreRowsTest::row).toList();
            return new Nl2sqlResultRowsService.Continued(out, start, reread, false,
                    reread ? NOTICES : List.of(), reread ? RULES : null);
        });
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void 저장본이면_근거_표_바로_뒤부터_잇고_고른_행이_남는다() {
        NotificationResponseView view = service.view(token);
        assertThat(view.moreRows()).extracting(r -> r[0]).containsExactly("B3", "B4", "B5");
        assertThat(view.moreReread()).isFalse();
        assertThat(view.moreAccessNotices()).isEmpty();
        assertThat(view.moreAccessRules()).isEmpty();

        service.report(new NotificationReportRequest(token, "값이 틀림", List.of(0),
                List.of(view.moreKeys().get(2)), ""));

        assertThat(created.get(0).content()).contains("A1").contains("B5").doesNotContain("B3");
    }

    @Test
    void 보낸_뒤_근거_표_최대_행이_바뀌어도_화면의_근거_표는_알림에_실린_행_그대로다() {
        when(gate.maxEvidenceRows(anyLong())).thenReturn(4);

        NotificationResponseView view = service.view(token);

        assertThat(view.rows()).extracting(r -> r[0]).containsExactly("A1", "A2");
        assertThat(view.moreRows()).extracting(r -> r[0]).containsExactly("B3", "B4", "B5");
    }

    @Test
    void 다시_조회했으면_여는_사람의_결과를_처음부터_잇는다() {
        reread = true;
        NotificationResponseView view = service.view(token);
        assertThat(view.moreRows()).extracting(r -> r[0]).containsExactly("C1", "A2", "C3");
        assertThat(view.moreReread()).isTrue();
        // 다시 조회한 행에는 여는 사람에게 건 셰이핑의 고지 문장이 정본 그대로, 걸린 규칙의 이름표와 함께 실린다.
        assertThat(view.moreAccessNotices()).isEqualTo(NOTICES);
        assertThat(view.moreAccessRules()).isEqualTo(RULES);

        service.report(new NotificationReportRequest(token, "값이 틀림", List.of(),
                List.of(view.moreKeys().get(0)), ""));

        assertThat(created.get(0).content()).contains("C1");
    }

    @Test
    void 그_사이_원천이_바뀌어_같은_번호가_다른_행이면_남기지_않는다() {
        reread = true;
        String key = service.view(token).moreKeys().get(0);
        viewer = List.of("NEW", "C1", "A2", "C3");

        assertRejected(key, HttpStatus.PRECONDITION_FAILED);
    }

    @Test
    void 화면을_연_뒤_읽는_길이_바뀌면_남기지_않는다() {
        String key = service.view(token).moreKeys().get(0);
        reread = true;

        assertRejected(key, HttpStatus.PRECONDITION_FAILED);
    }

    @Test
    void 저장본_길에서_근거_표_안의_번호를_뒤의_행인_척_보내면_거절한다() {
        assertRejected("s:1:0000000000000000", HttpStatus.BAD_REQUEST);
    }

    private void assertRejected(String key, HttpStatus status) {
        assertThatThrownBy(() -> service.report(new NotificationReportRequest(token, "값이 틀림", List.of(),
                List.of(key), "")))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getHttpStatus()).isEqualTo(status));
        assertThat(created).isEmpty();
    }

    private static Object[] row(String lot) {
        return new Object[]{lot, 1};
    }

    private static Nl2sqlResultPageDto page(int rowCount, List<Object[]> rows, boolean reread) {
        return Nl2sqlResultPageDto.builder()
                .rowCount(rowCount)
                .columns(List.of(new Nl2sqlSqlItem.Column("lot", "로트", null, null)))
                .rows(rows)
                .requeriedAt(reread ? LocalDateTime.now() : null)
                .build();
    }
}
