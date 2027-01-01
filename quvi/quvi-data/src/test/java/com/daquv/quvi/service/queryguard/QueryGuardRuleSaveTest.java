package com.daquv.quvi.service.queryguard;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.QueryGuardRule;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.fixture.ConnectionFixtures;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.QueryGuardRuleRepository;
import com.daquv.quvi.service.sql.guardrule.GuardRuleTarget;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.fixture.UserFixtures;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — a Guard Rule is kept as the one text its condition reads as, whatever case and spacing it was
 * written in; a line outside the grammar, a name already used on the DB Source, or a name, stored condition or guidance
 * wider in UTF-8 bytes than its column (Oracle counts bytes, not characters) is refused on save and nothing is stored;
 * trying a rule on a SQL stores nothing, and its reason names the rule by the name the screen sends; reading a condition
 * alone answers why it does not read as a kind and the words involved (and the nearest word for a mistyped one), which
 * the screen draws in its own language, and names no stand-in rule. A stored condition the current grammar no longer reads is shown as
 * unreadable with the reason, cannot be left enabled by an update that sends no new condition, and makes trying the
 * enabled rules refuse with the rule's name instead of judging without it.
 *
 * Rule: YJ-Q048, YJ-Q050
 */
class QueryGuardRuleSaveTest {

    private static final long CONN_ID = 4_401L;

    private final QueryGuardRuleRepository rows = mock(QueryGuardRuleRepository.class);
    private final DbSourceRepository sources = mock(DbSourceRepository.class);
    private final DbSource conn = ConnectionFixtures.createConnection(CONN_ID, DbType.ORACLE);
    private QueryGuardRuleService service;

    @BeforeEach
    void setUp() {
        UserFixtures.setAuthentication(UserFixtures.createCustomerUser(), Set.of(QuviRole.UNIVERSE_ADMIN));
        service = new QueryGuardRuleService(rows, sources);
        when(sources.findById(CONN_ID)).thenReturn(Optional.of(conn));
        when(rows.findByDbConnectionIdAndName(any(), any())).thenReturn(Optional.empty());
        when(rows.save(any())).thenAnswer(inv -> {
            QueryGuardRule r = inv.getArgument(0);
            if (r.getId() == null) r.setId(1L);
            return r;
        });
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("같은 조건은 대소문자·띄어쓰기와 상관없이 한 글로 저장된다")
    void storedAsTheCanonicalText() {
        Map<String, Object> saved = service.create(CONN_ID, " parallel-cap ", "  COUNT  Hint parallel<=2 ", " ", null);

        assertThat(saved.get("condition")).isEqualTo("count hint PARALLEL <= 2");
        assertThat(saved.get("name")).isEqualTo("parallel-cap");
        assertThat(saved.get("guidance")).isNull();
        assertThat(saved.get("enabled")).isEqualTo(true);
    }

    @Test
    @DisplayName("문법 밖의 줄은 무엇이 틀렸는지와 함께 거절되고 저장되지 않는다")
    void aLineOutsideTheGrammarIsRefused() {
        assertThatThrownBy(() -> service.create(CONN_ID, "x", "forbid hint PARALLEL <= 2", null, true))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("comparison")
                .satisfies(e -> assertThat(((BusinessException) e).getHttpStatus()).isEqualTo(HttpStatus.BAD_REQUEST));
        verify(rows, never()).save(any());
    }

    @Test
    @DisplayName("한 DB Source 안에서 이미 쓰인 이름은 거절된다")
    void aNameAlreadyUsedIsRefused() {
        when(rows.findByDbConnectionIdAndName(CONN_ID, "parallel-cap")).thenReturn(Optional.of(
                QueryGuardRule.builder().id(9L).dbConnectionId(CONN_ID).name("parallel-cap").build()));

        assertThatThrownBy(() -> service.create(CONN_ID, "parallel-cap", "forbid hint FULL", null, true))
                .isInstanceOf(BusinessException.class)
                .satisfies(e -> assertThat(((BusinessException) e).getHttpStatus()).isEqualTo(HttpStatus.CONFLICT));
        verify(rows, never()).save(any());
    }

    @Test
    @DisplayName("이름·저장될 조건·안내가 UTF-8 바이트로 컬럼 폭을 넘으면 한도를 말하며 거절된다")
    void textWiderThanItsColumnInBytesIsRefused() {
        assertRefused(() -> service.create(CONN_ID, "가".repeat(34), "forbid hint FULL", null, true), "100 bytes");
        assertRefused(() -> service.create(CONN_ID, "x", "forbid hint FULL", "가".repeat(334), true), "1000 bytes");
        String tables = String.join(", ", IntStream.range(0, 50).mapToObj(i -> "ORDERS_" + i).toList());
        assertRefused(() -> service.create(CONN_ID, "x", "forbid table " + tables, null, true), "500 bytes");
        verify(rows, never()).save(any());

        Map<String, Object> saved = service.create(CONN_ID, "가".repeat(33), "forbid hint FULL", "가".repeat(333), true);
        assertThat(saved.get("name")).isEqualTo("가".repeat(33));
        assertThat(saved.get("guidance")).isEqualTo("가".repeat(333));
    }

    private static void assertRefused(ThrowingCallable call, String limit) {
        assertThatThrownBy(call)
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining(limit)
                .satisfies(e -> assertThat(((BusinessException) e).getHttpStatus()).isEqualTo(HttpStatus.BAD_REQUEST));
    }

    @Test
    @DisplayName("규칙을 SQL 에 대 보는 것은 아무것도 저장하지 않는다")
    void tryingStoresNothing() {
        Map<String, Object> out = service.tryOn(CONN_ID, "SELECT /*+ FULL(t) */ id FROM t", null, "forbid hint FULL", null);

        assertThat(out.get("blocked")).isEqualTo(true);
        assertThat((List<?>) out.get("violations")).hasSize(1);
        verify(rows, never()).save(any());
    }

    @Test
    @DisplayName("저장 전 시험의 사유에는 이름 칸의 이름이 실린다")
    void tryingNamesTheRuleByTheGivenName() {
        Map<String, Object> out = service.tryOn(CONN_ID, "SELECT /*+ FULL(t) */ id FROM t", " full-scan ", "forbid hint FULL", null);

        Map<?, ?> violation = (Map<?, ?>) ((List<?>) out.get("violations")).get(0);
        assertThat(violation.get("rule")).isEqualTo("full-scan");
        assertThat((String) violation.get("message")).contains("`full-scan`").doesNotContain("(this rule)");
    }

    @Test
    @DisplayName("저장된 조건이 지금 문법으로 읽히지 않는 규칙은 목록에 읽히지 않는다고 그 까닭과 함께 보이고, 켠 채로 남길 수 없다")
    void aStoredConditionThatNoLongerReadsIsShownAndCannotStayEnabled() {
        QueryGuardRule broken = QueryGuardRule.builder().id(7L).dbConnectionId(CONN_ID).name("old-words")
                .conditionText("forbidd hint FULL").enabled(false).build();
        when(rows.findByDbConnectionIdOrderByIdAsc(CONN_ID)).thenReturn(List.of(broken));
        when(rows.findById(7L)).thenReturn(Optional.of(broken));

        Map<String, Object> shown = service.list(CONN_ID).get(0);
        assertThat(shown.get("readable")).isEqualTo(false);
        assertThat((String) shown.get("readError")).contains("`forbidd` is not an assertion");

        assertThatThrownBy(() -> service.update(7L, null, null, null, true))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("no longer reads")
                .satisfies(e -> assertThat(((BusinessException) e).getHttpStatus()).isEqualTo(HttpStatus.BAD_REQUEST));
        verify(rows, never()).save(any());

        broken.setEnabled(true);
        assertThatThrownBy(() -> service.tryOn(CONN_ID, "SELECT id FROM t", null, null, null))
                .isInstanceOf(QueryGuardRuleService.UnreadableRule.class)
                .hasMessageContaining("`old-words`");

        Map<String, Object> rewritten = service.update(7L, null, "forbid hint FULL", null, true);
        assertThat(rewritten.get("readable")).isEqualTo(true);
        assertThat(rewritten.get("readError")).isNull();
    }

    @Test
    @DisplayName("조건만 읽을 때 읽지 못한 까닭은 갈래와 낱말로 오고, 가까운 낱말을 권하며, 자리표시 규칙 이름이 없다")
    void readingAConditionAloneNamesNoRule() {
        Map<String, Object> out = service.parse("forbidd hint FULL");
        assertThat(out.get("readable")).isEqualTo(false);
        assertThat(out.get("problem")).isEqualTo("NOT_AN_ASSERTION");
        assertThat((String) out.get("readError")).startsWith("`forbidd` is not an assertion").doesNotContain("(this rule)");
        assertThat(args(out)).containsEntry("word", "forbidd")
                .containsEntry("choices", List.of("forbid", "require", "count", "arg", "depth"))
                .containsEntry("suggestion", "forbid");

        assertThat(args(service.parse("forbid table T without wehre"))).containsEntry("suggestion", "where");
        assertThat(args(service.parse("forbid index"))).doesNotContainKey("suggestion");
    }

    @Test
    @DisplayName("Target 을 틀린 조건은 틀린 낱말과 쓸 수 있는 Target 전부를, 끝나 버린 조건은 와야 할 자리를 싣는다")
    void anUnreadableConditionCarriesTheWordsTheScreenDraws() {
        Map<String, Object> wrongTarget = service.parse("forbid tabel ORDERS");
        assertThat(wrongTarget.get("problem")).isEqualTo("NOT_A_TARGET");
        assertThat(args(wrongTarget)).containsEntry("word", "tabel").containsEntry("suggestion", "table");
        assertThat(args(wrongTarget).get("choices"))
                .isEqualTo(Stream.of(GuardRuleTarget.values()).map(GuardRuleTarget::word).toList());

        Map<String, Object> cut = service.parse("count hint PARALLEL");
        assertThat(cut.get("problem")).isEqualTo("ENDS_EARLY");
        assertThat(args(cut)).containsEntry("expected", "COMPARISON");

        assertThat(service.parse("count hint PARALLEL <= 2").get("readable")).isEqualTo(true);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> args(Map<String, Object> parsed) {
        return (Map<String, Object>) parsed.get("args");
    }
}
