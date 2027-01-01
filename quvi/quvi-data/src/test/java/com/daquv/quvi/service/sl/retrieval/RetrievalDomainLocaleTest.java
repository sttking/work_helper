package com.daquv.quvi.service.sl.retrieval;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Locale;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;

/**
 * Purpose: invariant — {@code quvi_retrieval_config.domain} 에 저장되는 domain 값과 retrieval 토큰은 JVM 기본 로케일과 무관하다.
 *          터키어 로케일에서 {@code "EXPRESSION".toLowerCase()} 는 점 없는 ı 를 내 다른 host 가 쓴 행을 못 찾는다.
 */
// 이 클래스는 JVM 기본 로케일을 바꾼다 — 클래스가 동시에 도는 중에는 다른 테스트가 터키어 로케일을 만난다. 혼자 돌게 한다.
@Isolated
class RetrievalDomainLocaleTest {

    private Locale saved;

    @BeforeEach
    void turkishLocale() {
        saved = Locale.getDefault();
        Locale.setDefault(Locale.forLanguageTag("tr-TR"));
    }

    @AfterEach
    void restoreLocale() {
        Locale.setDefault(saved);
    }

    @Test
    void storedValueRoundTripsUnderTurkishLocale() {
        assertThat(RetrievalDomain.EXPRESSION.value()).isEqualTo("expression");
        for (RetrievalDomain d : RetrievalDomain.values()) {
            assertThat(RetrievalDomain.fromValue(d.value())).isEqualTo(d);
        }
        assertThat(RetrievalDomain.fromValue("expression")).isEqualTo(RetrievalDomain.EXPRESSION);
    }

    @Test
    void tokensAreLocaleIndependent() {
        assertThat(TextRetriever.tokenize("INCOME Item")).containsExactly("income", "item");
    }
}
