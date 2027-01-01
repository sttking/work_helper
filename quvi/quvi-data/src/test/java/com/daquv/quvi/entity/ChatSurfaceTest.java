package com.daquv.quvi.entity;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-09-14, 운영 설정의 Chat UI 탭이 <b>전부 "Nobody"</b> 로 보이는데
 *          admin 화면에는 모든 자리가 그대로 있었다. 저장이 비어 있을 때 서버가 빈 맵을 보냈고,
 *          화면은 값이 없는 select 를 그렸으며, 브라우저가 그것을 첫 옵션으로 표시한 것이다.
 *          보이는 값과 먹는 값이 달랐고, 이미 "Nobody" 가 떠 있으니 그것을 다시 골라도 change
 *          이벤트가 안 나 저장도 되지 않았다.
 *
 *          그래서 <b>내보낼 때는 모든 자리를 채우고, 저장할 때는 기본값과 다른 자리만 남긴다.</b>
 *          두 방향이 짝이라 여기 함께 잠근다 — 한쪽만 고치면 화면이 거짓말하거나(채우기 누락)
 *          저장이 굳는다(떨구기 누락).
 *
 * Rule: CW-A7, CW-C13, CW-I12, CW-I13
 */
class ChatSurfaceTest {

    /** 저장이 비어도 화면이 받는 맵에는 빈 자리가 없다 — 그래야 select 가 실효값을 가리킨다. */
    @Test
    void resolveAllLeavesNoSurfaceBlank() {
        Map<String, String> resolved = ChatSurface.resolveAll(Map.of());

        assertThat(resolved).hasSameSizeAs(ChatSurface.values());
        for (ChatSurface surface : ChatSurface.values()) {
            assertThat(resolved.get(surface.key()))
                    .as("자리 %s 가 비어 나가면 화면이 첫 옵션을 그린다", surface.key())
                    .isEqualTo(surface.defaultFloor().name());
        }
    }

    /** 정한 자리는 그대로, 나머지만 기본값으로 채운다. */
    @Test
    void resolveAllKeepsWhatWasChosen() {
        Map<String, String> resolved = ChatSurface.resolveAll(
                Map.of(ChatSurface.SQL_EDITOR.key(), ChatSurfaceFloor.NONE.name()));

        assertThat(resolved.get(ChatSurface.SQL_EDITOR.key())).isEqualTo("NONE");
        assertThat(resolved.get(ChatSurface.THEME.key()))
                .isEqualTo(ChatSurface.THEME.defaultFloor().name());
    }

    /** 지운 자리의 값이 저장에 남아 있어도 실려 나가지 않는다. */
    @Test
    void resolveAllDropsSurfacesWeNoLongerHave() {
        Map<String, String> resolved = ChatSurface.resolveAll(Map.of("surfaceWeRemoved", "EVERYONE"));

        assertThat(resolved).doesNotContainKey("surfaceWeRemoved");
        assertThat(resolved).hasSameSizeAs(ChatSurface.values());
    }

    /**
     * 전부 기본값이면 적을 것이 없다. 이 표는 아무 값이나 저장해도 행 전체가 쓰이므로, 여기서
     * 떨구지 않으면 LLM 설정 한 번 저장에 고객 화면이 통째로 굳는다.
     */
    @Test
    void withoutDefaultsWritesNothingWhenNothingDiffers() {
        assertThat(ChatSurface.withoutDefaults(ChatSurface.resolveAll(Map.of()))).isEmpty();
    }

    /** 기본값과 다른 자리만 남는다 — 그래야 제품 기본값을 고쳤을 때 나머지가 따라온다. */
    @Test
    void withoutDefaultsKeepsOnlyRealDeviations() {
        Map<String, String> resolved = new LinkedHashMap<>(ChatSurface.resolveAll(Map.of()));
        resolved.put(ChatSurface.SQL_EDITOR.key(), ChatSurfaceFloor.NONE.name());
        resolved.put(ChatSurface.THEME.key(), ChatSurfaceFloor.NONE.name());

        Map<String, String> sparse = ChatSurface.withoutDefaults(resolved);

        assertThat(sparse).containsOnlyKeys(ChatSurface.SQL_EDITOR.key(), ChatSurface.THEME.key());
    }

    /**
     * 얹힌 자리는 제 부모들 <b>뒤</b>에 선다. 운영 설정 화면이 이 차례 그대로 줄을 그리고 얹힌
     * 줄을 들여쓰므로, 부모가 뒤에 있으면 들여쓴 줄이 무엇에 얹혔는지 화면에서 안 읽힌다.
     */
    @Test
    void everySurfaceComesAfterWhatItRequires() {
        List<String> seen = new java.util.ArrayList<>();
        for (ChatSurface surface : ChatSurface.values()) {
            assertThat(seen)
                    .as("%s 의 부모가 이 줄보다 뒤에 선다", surface.key())
                    .containsAll(surface.requires());
            seen.add(surface.key());
        }
    }

    /**
     * 하한선은 <b>좁은 것부터</b> 선언되어 있다. 운영 설정 화면은 이 차례를 그대로 하한선의 너비로
     * 읽어(먼저 온 것이 좁다) 얹힌 줄의 실효값을 고른다 — 뒤집으면 화면이 정반대 부모를 지목한다.
     */
    @Test
    void floorsAreDeclaredNarrowestFirst() {
        assertThat(Arrays.stream(ChatSurfaceFloor.values()).map(Enum::name).toList())
                .containsExactly("NONE", "SYSTEM_ADMIN", "UNIVERSE_ADMIN", "ANY_ROLE", "EVERYONE");
    }

    /**
     * 갈린 자리는 옛 키에 저장된 값을 이어받는다 — 안 그러면 운영자가 닫아 둔 버튼이 업그레이드만으로
     * 다시 열린다. 이어받은 값은 다음 저장에 제 키로 적히고 옛 키는 떨어진다.
     */
    @Test
    void splitSurfacesInheritTheValueStoredUnderTheirOldKey() {
        Map<String, String> resolved = ChatSurface.resolveAll(Map.of("reportEdit", "NONE"));

        assertThat(resolved.get(ChatSurface.REPORT_SAVE.key())).isEqualTo("NONE");

        Map<String, String> written = ChatSurface.withoutDefaults(resolved);
        assertThat(written).doesNotContainKey("reportEdit");
        assertThat(written.get(ChatSurface.REPORT_COPY.key())).isEqualTo("NONE");
    }

    /** 제 키에 적힌 값이 옛 키보다 앞선다 — 저장 뒤에 옛 키가 남아 있어도 새로 고른 값이 먹는다. */
    @Test
    void anOwnValueWinsOverTheInheritedOne() {
        Map<String, String> resolved = ChatSurface.resolveAll(Map.of(
                "reportEdit", "NONE",
                ChatSurface.REPORT_COPY.key(), "SYSTEM_ADMIN"));

        assertThat(resolved.get(ChatSurface.REPORT_COPY.key())).isEqualTo("SYSTEM_ADMIN");
        assertThat(resolved.get(ChatSurface.REPORT_SAVE.key())).isEqualTo("NONE");
    }

    /**
     * 보고서 생성 시각·수동 갱신·자동 갱신은 한 하한선이다. 셋으로 갈려 있던 동안 적힌 값은 그중 가장 좁은 것으로
     * 모인다 — 안 적힌 키는 기본값으로 세므로, 하나만 넓혀 둔 배포가 나머지까지 넓어지지 않고, 하나라도 닫아 둔
     * 배포에서 그 버튼이 업그레이드만으로 열리지 않는다. 모인 값은 다음 저장에 제 키로 적히고 갈린 키는 떨어진다.
     */
    @Test
    void reportRefreshSpotsRejoinAtTheNarrowestFloorStoredWhileSplit() {
        Map<String, String> oneClosed = ChatSurface.resolveAll(Map.of(
                "reportManualRefresh", "NONE", "reportTimestamp", "EVERYONE"));
        assertThat(oneClosed.get(ChatSurface.REPORT_REFRESH.key())).isEqualTo("NONE");

        Map<String, String> oneWidened = ChatSurface.resolveAll(Map.of("reportTimestamp", "EVERYONE"));
        assertThat(oneWidened.get(ChatSurface.REPORT_REFRESH.key()))
                .isEqualTo(ChatSurface.REPORT_REFRESH.defaultFloor().name());

        Map<String, String> written = ChatSurface.withoutDefaults(oneClosed);
        assertThat(written).containsEntry(ChatSurface.REPORT_REFRESH.key(), "NONE")
                .doesNotContainKeys("reportManualRefresh", "reportTimestamp", "reportAutoRefresh");
    }

    /** 갈리기 전부터 한 줄로 적혀 있던 값은 그대로 읽힌다. */
    @Test
    void aReportRefreshFloorStoredUnderItsOwnKeyIsReadAsIs() {
        Map<String, String> resolved = ChatSurface.resolveAll(Map.of("reportRefresh", "EVERYONE"));

        assertThat(resolved.get(ChatSurface.REPORT_REFRESH.key())).isEqualTo("EVERYONE");
    }

    /** 옛 키가 지금 자리 이름으로 되살아나면 그 자리를 고칠 때마다 아직 안 적힌 자식이 따라 움직인다. */
    @Test
    void noOldKeyIsAlsoALiveSurface() {
        for (ChatSurface surface : ChatSurface.values()) {
            if (surface.inheritsFrom() == null) continue;
            assertThat(ChatSurface.byKey(surface.inheritsFrom()))
                    .as("자리 %s 가 이어받는 옛 키 %s 가 살아 있는 자리다", surface.key(), surface.inheritsFrom())
                    .isNull();
        }
    }

    /**
     * 처음 서는 두 자리는 이어받을 옛 키가 없고 모두에게 열려 있다 — 승인 신청을 보는 줄이 배포의 손을 안 탄 채 업그레이드만으로
     * 닫혀 있거나 다른 자리의 값을 물려받으면, 신청한 사람이 제 신청을 볼 길이 없다.
     */
    @Test
    void theReleaseSurfacesStartOpenWithNothingInherited() {
        Map<String, String> resolved = ChatSurface.resolveAll(Map.of("myVoc", "NONE"));

        for (ChatSurface surface : List.of(ChatSurface.MY_RELEASE_REQUEST, ChatSurface.RELEASE_DECISION)) {
            assertThat(surface.inheritsFrom()).isNull();
            assertThat(surface.requires()).isEmpty();
            assertThat(resolved.get(surface.key())).isEqualTo(ChatSurfaceFloor.EVERYONE.name());
        }
        assertThat(ChatSurface.MY_RELEASE_REQUEST.key()).isEqualTo("myReleaseRequestList");
        assertThat(ChatSurface.RELEASE_DECISION.key()).isEqualTo("releaseDecisionList");
    }

    /** 채우고 떨구면 처음 저장으로 돌아온다 — 읽기·쓰기가 같은 값을 뜻한다는 잠금. */
    @Test
    void resolveThenStripIsARoundTrip() {
        Map<String, String> stored = Map.of(
                ChatSurface.REPORT_EXPORT.key(), ChatSurfaceFloor.SYSTEM_ADMIN.name(),
                ChatSurface.MY_VOC_LIST.key(), ChatSurfaceFloor.NONE.name(),
                ChatSurface.RELEASE_DECISION.key(), ChatSurfaceFloor.UNIVERSE_ADMIN.name());

        assertThat(ChatSurface.withoutDefaults(ChatSurface.resolveAll(stored)))
                .isEqualTo(stored);
    }

    /**
     * 한 섹션의 자리들은 목록에서 <b>붙어 선다</b>. 운영 설정 화면은 받은 차례대로 줄을 그으며
     * 섹션이 갈릴 때마다 머리를 세우므로, 흩어지면 같은 섹션 머리가 두 번 서고 운영자는 같은
     * 이름의 묶음 둘 중 어디를 펴야 할지 알 수 없다.
     */
    @Test
    void eachGroupIsOneUnbrokenRun() {
        List<ChatSurfaceGroup> runs = new java.util.ArrayList<>();
        ChatSurfaceGroup previous = null;
        for (ChatSurface surface : ChatSurface.values()) {
            if (surface.group() != previous) {
                runs.add(surface.group());
                previous = surface.group();
            }
        }
        assertThat(runs).doesNotHaveDuplicates();
    }

    /**
     * 얹힌 자리는 제 부모들과 <b>같은 섹션</b>에 있다. 섹션이 갈리면 부모가 접힌 섹션에 남은 채
     * 자식만 펼쳐진 섹션에 서고, 그 줄이 무엇에 얹혔는지 화면 어디에서도 읽히지 않는다.
     */
    @Test
    void aSurfaceSitsInTheSameGroupAsWhatItRequires() {
        for (ChatSurface surface : ChatSurface.values()) {
            for (String parent : surface.requires()) {
                assertThat(ChatSurface.byKey(parent).group())
                        .as("자리 %s 가 부모 %s 와 다른 섹션에 선다", surface.key(), parent)
                        .isEqualTo(surface.group());
            }
        }
    }

}
