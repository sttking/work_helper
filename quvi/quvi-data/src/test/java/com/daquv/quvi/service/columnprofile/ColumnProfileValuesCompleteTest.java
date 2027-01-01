package com.daquv.quvi.service.columnprofile;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.ColumnProfile;
import com.daquv.quvi.entity.ColumnProfileValue;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.repository.ColumnProfileValueRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.columnprofile.ColumnProfileTargets.Location;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 한 profile 의 값 목록이 complete 일 때만 그 column 의 non-null 값 전부다: 읽는 쪽이 상한에서 끊었으면 가장 잦은
 * 값만 담고 불완전, 한 칸에 담기지 않는 값은 잘라 담지 않고 빼고 불완전, 그 밖에는 전부 담고 complete. NULL 은 값이 아니라 수로만
 * 남는다. 목록을 그 column 의 전 영역으로 쓰는 소비자가 전체와 앞 조각을 가를 수 있어야 한다.
 * 값은 agent 가 결과에서 읽는 글자로 담는다 — Oracle NUMBER 의 {@code 1E+1} 로 담으면 Decoding Rule 이 agent 가 본 {@code 10} 을 밀어낸다.
 *
 * Rule: CP-I4
 */
class ColumnProfileValuesCompleteTest extends BaseIntegrationTest {

    @Autowired private ColumnProfileStore store;
    @Autowired private ColumnProfileValueRepository valueRepository;
    @Autowired private UniverseRepository universeRepository;

    private static final Location LOCATION = new Location(7L, null, "sales", "orders", "status");

    private Long newProfile() {
        Long universeId = universeRepository.save(Universe.builder().name("u").build()).getUniverseId();
        return store.ensure(universeId, LOCATION, "operator1").getId();
    }

    private static List<Object[]> groups(Object... valueThenCount) {
        List<Object[]> out = new ArrayList<>();
        for (int i = 0; i < valueThenCount.length; i += 2) {
            out.add(new Object[]{valueThenCount[i], valueThenCount[i + 1]});
        }
        return out;
    }

    private List<String> stored(Long profileId) {
        return valueRepository.findByProfileId(profileId).stream()
                .sorted((a, b) -> Long.compare(b.getFrequency(), a.getFrequency()))
                .map(ColumnProfileValue::getItemValue).toList();
    }

    @Test
    void valuesAreKeptInTheSpellingTheAgentReads() {
        Long id = newProfile();

        store.recordSuccess(id, new ColumnProfileStore.Measured(10L, 0L,
                groups(new BigDecimal("1E+1"), 5L, new BigDecimal("1.50"), 3L,
                        Timestamp.valueOf("2024-03-01 00:00:00"), 1L, " A", 1L), false));

        assertThat(valueRepository.findByProfileId(id)).extracting(ColumnProfileValue::getItemValue)
                .containsExactlyInAnyOrder("10", "1.50", "2024-03-01", " A");
    }

    @Test
    void cappedRead_keepsTheMostFrequentAndIsIncomplete() {
        Long id = newProfile();

        ColumnProfile saved = store.recordSuccess(id,
                new ColumnProfileStore.Measured(100L, 0L, groups("A", 60L, "B", 30L), true));

        assertThat(saved.getValuesComplete()).isFalse();
        assertThat(stored(id)).containsExactly("A", "B");
        assertThat(saved.getLastCollectionStatus()).isEqualTo(ColumnProfileStore.SUCCESS);
    }

    @Test
    void overlongValue_isLeftOutNotCut_andIsIncomplete() {
        Long id = newProfile();
        // 한글 한 자는 UTF-8 3바이트 — 200자는 500바이트 칸을 넘는다.
        String overlong = "가".repeat(200);

        ColumnProfile saved = store.recordSuccess(id,
                new ColumnProfileStore.Measured(10L, 0L, groups(overlong, 6L, "B", 4L), false));

        assertThat(saved.getValuesComplete()).isFalse();
        assertThat(stored(id)).containsExactly("B");
        assertThat(saved.getDistinctCount()).isEqualTo(2L);
    }

    @Test
    void wholeRead_keepsEveryValueAndIsComplete_nullIsCountedNotKept() {
        Long id = newProfile();

        ColumnProfile saved = store.recordSuccess(id,
                new ColumnProfileStore.Measured(10L, 3L, groups("A", 4L, null, 3L, "B", 3L), false));

        assertThat(saved.getValuesComplete()).isTrue();
        assertThat(stored(id)).containsExactly("A", "B");
        assertThat(saved.getDistinctCount()).isEqualTo(2L);
        assertThat(saved.getRowCount()).isEqualTo(10L);
        assertThat(saved.getNullCount()).isEqualTo(3L);
    }

    @Test
    void recollection_replacesTheValues() {
        Long id = newProfile();
        store.recordSuccess(id, new ColumnProfileStore.Measured(2L, 0L, groups("OLD", 2L), false));

        store.recordSuccess(id, new ColumnProfileStore.Measured(2L, 0L, groups("NEW", 2L), false));

        assertThat(stored(id)).containsExactly("NEW");
    }
}
