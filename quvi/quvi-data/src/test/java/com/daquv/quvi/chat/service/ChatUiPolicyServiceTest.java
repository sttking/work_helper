package com.daquv.quvi.chat.service;

import java.util.Set;
import java.util.List;
import java.util.EnumSet;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.entity.ChatSurface;
import com.daquv.quvi.entity.ChatSurfaceFloor;
import com.daquv.quvi.dto.setting.Setting;
import com.daquv.quvi.service.SettingService;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 고객 화면의 자리들은 <b>취향으로는 서로 독립</b>이고, 저장이 비어 있으면
 *          그 자리의 제품 기본값으로 떨어진다. 기본값이 저장에 굳지 않아야 나중에 제품이 기본값을
 *          고쳤을 때 손대지 않은 배포가 그것을 따라온다.
 *
 *          <b>부모 없이는 뜻이 없는 자리만 예외다</b>(과정 탭·요소 선택). 과정 탭은
 *          스트림과 편집기를 함께 넘어야 선다. 실리는 것이
 *          중간 SQL 인데 그것이 스트림 프레임으로만 도착하고, 그 문장이 서는 자리가 편집기 pane
 *          이라 둘 중 하나만 없어도 빈 탭이 선다. 그래서 의존은 <b>실재하는 자리</b>를 가리켜야
 *          하고, 제품 기본값끼리는 서로 눌리지 않아야 한다(눌리면 배포가 아무것도 안 고쳐도
 *          기본 화면이 이미 거짓말이다).
 *
 * Rule: CR-C30, CW-A7, CW-C12, CW-C13, CW-I12, CW-I13, CW-I14
 */
class ChatUiPolicyServiceTest {

    private final SettingService settingService = mock(SettingService.class);
    private final ChatUiPolicyService service = new ChatUiPolicyService(settingService);

    private static final Set<QuviRole> NO_ROLE = Set.of();
    private static final Set<QuviRole> EDITOR = EnumSet.of(QuviRole.SL_EDITOR);
    private static final Set<QuviRole> UNIVERSE_ADMIN = EnumSet.of(QuviRole.UNIVERSE_ADMIN);
    private static final Set<QuviRole> SYSTEM_ADMIN = EnumSet.of(QuviRole.SYSTEM_ADMIN);

    private Map<String, Boolean> policyOf(Map<String, String> floors, Set<QuviRole> roles) {
        when(settingService.loadSetting(anyString()))
                .thenReturn(Setting.builder().chatSurfaceFloors(floors).build());
        return service.policyFor("u", roles);
    }

    /**
     * 단계는 포함 관계다 — System Admin 은 Universe Admin 의 일을 하고, 역할이 하나라도 있는 사람은 그 위의 둘을 포함한다.
     * Universe Admin 단계가 System Admin 을 빠뜨리면 운영 화면에서 다 하던 사람이 Chat 화면에서 코드를 못 본다.
     */
    @Test
    void theLevelsNestFromNobodyToEveryone() {
        Set<QuviRole> all = EnumSet.allOf(QuviRole.class);
        assertThat(ChatSurfaceFloor.NONE.admits(all)).isFalse();

        assertThat(ChatSurfaceFloor.SYSTEM_ADMIN.admits(SYSTEM_ADMIN)).isTrue();
        assertThat(ChatSurfaceFloor.SYSTEM_ADMIN.admits(UNIVERSE_ADMIN)).isFalse();

        assertThat(ChatSurfaceFloor.UNIVERSE_ADMIN.admits(SYSTEM_ADMIN)).isTrue();
        assertThat(ChatSurfaceFloor.UNIVERSE_ADMIN.admits(UNIVERSE_ADMIN)).isTrue();
        assertThat(ChatSurfaceFloor.UNIVERSE_ADMIN.admits(EDITOR)).isFalse();

        assertThat(ChatSurfaceFloor.ANY_ROLE.admits(EDITOR)).isTrue();
        assertThat(ChatSurfaceFloor.ANY_ROLE.admits(NO_ROLE)).isFalse();

        assertThat(ChatSurfaceFloor.EVERYONE.admits(NO_ROLE)).isTrue();
    }

    /** 아무것도 안 정한 배포는 자리마다 제 기본값을 따른다 — 그게 이 축이 생기기 전의 화면이다. */
    @Test
    void anUnsetDeploymentFollowsEachSurfacesOwnDefault() {
        Map<String, Boolean> customer = policyOf(Map.of(), NO_ROLE);
        Map<String, Boolean> admin = policyOf(Map.of(), UNIVERSE_ADMIN);
        Map<String, Boolean> system = policyOf(Map.of(), SYSTEM_ADMIN);

        // 코드로 가는 길은 운영자에게만 보였다.
        assertThat(customer.get(ChatSurface.SQL_EDITOR.key())).isFalse();
        assertThat(admin.get(ChatSurface.SQL_EDITOR.key())).isTrue();
        assertThat(system.get(ChatSurface.SQL_EDITOR.key())).isTrue();
        // 나머지는 누구에게나 있었다.
        assertThat(customer.get(ChatSurface.MY_VOC_LIST.key())).isTrue();
        assertThat(customer.get(ChatSurface.MY_RELEASE_REQUEST.key())).isTrue();
        assertThat(customer.get(ChatSurface.RELEASE_DECISION.key())).isTrue();
        assertThat(customer.get(ChatSurface.THEME.key())).isTrue();
    }

    /** 모든 자리가 빠짐없이 실린다 — 화면이 목록을 따로 세지 않아도 되는 근거다. */
    @Test
    void everySurfaceIsAnswered() {
        Map<String, Boolean> policy = policyOf(Map.of(), UNIVERSE_ADMIN);

        assertThat(policy).hasSameSizeAs(ChatSurface.values());
        for (ChatSurface surface : ChatSurface.values()) {
            assertThat(policy).containsKey(surface.key());
        }
    }

    /** 한 자리를 닫아도 옆자리는 그대로다 — 덮는 스위치가 없다. */
    @Test
    void closingOneSurfaceLeavesTheOthersAlone() {
        Map<String, Boolean> policy = policyOf(
                Map.of(ChatSurface.SQL_EDITOR.key(), ChatSurfaceFloor.NONE.name()), SYSTEM_ADMIN);

        assertThat(policy.get(ChatSurface.SQL_EDITOR.key())).isFalse();
        assertThat(policy.get(ChatSurface.REPORT_SOURCE.key())).isTrue();
        assertThat(policy.get(ChatSurface.REPORT_EXPORT.key())).isTrue();
        assertThat(policy.get(ChatSurface.DATASET_CHIP.key())).isTrue();
    }

    /** 자리마다 하한선이 따로라 같은 사람에게도 갈린다. */
    @Test
    void eachSurfaceIsJudgedOnItsOwnFloor() {
        Map<String, String> floors = new LinkedHashMap<>();
        floors.put(ChatSurface.SQL_EDITOR.key(), ChatSurfaceFloor.SYSTEM_ADMIN.name());
        floors.put(ChatSurface.REPORT_EXPORT.key(), ChatSurfaceFloor.UNIVERSE_ADMIN.name());
        floors.put(ChatSurface.DATASET_CHIP.key(), ChatSurfaceFloor.NONE.name());

        Map<String, Boolean> admin = policyOf(floors, UNIVERSE_ADMIN);

        assertThat(admin.get(ChatSurface.SQL_EDITOR.key())).isFalse();
        assertThat(admin.get(ChatSurface.REPORT_EXPORT.key())).isTrue();
        assertThat(admin.get(ChatSurface.DATASET_CHIP.key())).isFalse();
    }

    /** 한 답의 SQL 전부는 응답에 실려 오므로 스트림 없이도 선다 — 스트림을 꺼도 끌려 내려가지 않는다. */
    @Test
    void everySqlTabDoesNotNeedStream() {
        Map<String, String> floors = new LinkedHashMap<>();
        floors.put(ChatSurface.STREAM_MODE.key(), ChatSurfaceFloor.NONE.name());
        floors.put(ChatSurface.SQL_STEPS.key(), ChatSurfaceFloor.EVERYONE.name());

        Map<String, Boolean> policy = policyOf(floors, SYSTEM_ADMIN);

        assertThat(policy.get(ChatSurface.STREAM_MODE.key())).isFalse();
        assertThat(policy.get(ChatSurface.SQL_STEPS.key())).isTrue();
        // 옆의 코드 표면들은 스트림과 무관하다.
        assertThat(policy.get(ChatSurface.SQL_EDITOR.key())).isTrue();
        assertThat(policy.get(ChatSurface.REPORT_SOURCE.key())).isTrue();
    }

    /** 편집기에는 얹혀 있다 — 문장이 설 자리가 없으면 탭만 서고 본문이 비어 있다. */
    @Test
    void processTabAlsoNeedsTheEditor() {
        Map<String, String> floors = new LinkedHashMap<>();
        floors.put(ChatSurface.SQL_EDITOR.key(), ChatSurfaceFloor.NONE.name());
        floors.put(ChatSurface.SQL_STEPS.key(), ChatSurfaceFloor.EVERYONE.name());
        floors.put(ChatSurface.STREAM_MODE.key(), ChatSurfaceFloor.EVERYONE.name());

        Map<String, Boolean> policy = policyOf(floors, NO_ROLE);

        assertThat(policy.get(ChatSurface.STREAM_MODE.key())).isTrue();
        assertThat(policy.get(ChatSurface.SQL_STEPS.key())).isFalse();
    }

    /** 부모가 열려 있으면 자식은 제 하한선대로 선다 — 곱셈이 늘 끄기만 하는 것이 아니다. */
    @Test
    void processTabStandsWhenItsParentIsOpen() {
        Map<String, String> floors = new LinkedHashMap<>();
        floors.put(ChatSurface.SQL_EDITOR.key(), ChatSurfaceFloor.EVERYONE.name());
        floors.put(ChatSurface.SQL_STEPS.key(), ChatSurfaceFloor.EVERYONE.name());

        assertThat(policyOf(floors, NO_ROLE).get(ChatSurface.SQL_STEPS.key())).isTrue();
    }

    /**
     * 내려받기는 두 축이다 — 버튼을 닫으면 형식이 아무리 열려 있어도 내려받을 길이 없고, 형식
     * 하나만 닫으면 나머지 형식과 버튼은 그대로 선다.
     */
    @Test
    void downloadFormatsNeedTheDownloadButton() {
        Map<String, Boolean> buttonClosed = policyOf(
                Map.of(ChatSurface.REPORT_DOWNLOAD.key(), ChatSurfaceFloor.NONE.name()), SYSTEM_ADMIN);
        assertThat(buttonClosed.get(ChatSurface.REPORT_PPTX.key())).isFalse();
        assertThat(buttonClosed.get(ChatSurface.REPORT_PDF.key())).isFalse();
        assertThat(buttonClosed.get(ChatSurface.REPORT_HTML.key())).isFalse();

        Map<String, Boolean> pptxClosed = policyOf(
                Map.of(ChatSurface.REPORT_PPTX.key(), ChatSurfaceFloor.NONE.name()), SYSTEM_ADMIN);
        assertThat(pptxClosed.get(ChatSurface.REPORT_HTML.key())).isTrue();
        assertThat(pptxClosed.get(ChatSurface.REPORT_DOWNLOAD.key())).isTrue();
        assertThat(pptxClosed.get(ChatSurface.REPORT_PDF.key())).as("each format closes alone").isTrue();

        Map<String, Boolean> pdfClosed = policyOf(
                Map.of(ChatSurface.REPORT_PDF.key(), ChatSurfaceFloor.NONE.name()), SYSTEM_ADMIN);
        assertThat(pdfClosed.get(ChatSurface.REPORT_PDF.key())).isFalse();
        assertThat(pdfClosed.get(ChatSurface.REPORT_PPTX.key())).isTrue();
        assertThat(policyOf(Map.of(), NO_ROLE).get(ChatSurface.REPORT_PDF.key())).as("open unless closed").isTrue();
    }

    /** 의존은 실재하는 자리를 가리킨다 — 오타 하나가 그 자리를 영영 안 서게 만든다. */
    @Test
    void everyDependencyNamesARealSurface() {
        for (ChatSurface surface : ChatSurface.values()) {
            for (String parent : surface.requires()) {
                assertThat(ChatSurface.byKey(parent))
                        .as("자리 %s 가 없는 자리 %s 에 얹혀 있다", surface.key(), parent)
                        .isNotNull();
            }
        }
    }

    /**
     * 제품 기본값끼리는 서로 눌리지 않는다 — 자식 기본값이 부모보다 넓으면, 아무 배포도 아무것도
     * 안 고쳤는데 그 자리는 기본값대로 서지 않는다. 그런 기본값은 재현이 아니라 거짓말이다.
     */
    @Test
    void noSurfaceDefaultIsWiderThanItsParents() {
        for (ChatSurface surface : ChatSurface.values()) {
            for (Set<QuviRole> role : List.of(SYSTEM_ADMIN, UNIVERSE_ADMIN, EDITOR, NO_ROLE)) {
                if (!surface.defaultFloor().admits(role)) continue;
                for (String parent : surface.requires()) {
                    assertThat(ChatSurface.byKey(parent).defaultFloor().admits(role))
                            .as("자리 %s 의 기본값은 %s 를 들이는데 부모 %s 의 기본값은 안 들인다",
                                    surface.key(), role, parent)
                            .isTrue();
                }
            }
        }
    }

    /** 지운 자리의 값이 저장에 남아 있어도 조용히 무시된다 — 자리를 빼는 것이 싸야 한다. */
    @Test
    void anUnknownSurfaceNameInStorageIsIgnored() {
        Map<String, Boolean> policy = policyOf(Map.of("surfaceWeRemoved", "EVERYONE"), NO_ROLE);

        assertThat(policy).doesNotContainKey("surfaceWeRemoved");
        assertThat(policy).hasSameSizeAs(ChatSurface.values());
    }
}
