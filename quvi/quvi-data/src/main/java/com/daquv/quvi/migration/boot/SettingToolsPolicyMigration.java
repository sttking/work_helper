package com.daquv.quvi.migration.boot;

import com.daquv.quvi.agent.tool.settings.SettingBundle;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Arrays;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Stream;

/**
 * 설정 도구 두 개(GetSettings·EditSettings)가 사이드바 묶음마다의 쌍으로 갈린 것을 저장된 Tool Policy 에 따라 옮긴다 — 옛 이름의
 * 정책은 새 쌍 모두에 싣는다. 다 옮기면 끝났다는 표시를 남기고, 그 뒤 기동은 아무것도 읽지 않는다.
 *
 * <p>함정: 안 옮기면 운영자가 설정 도구에 건 제한이 말없이 풀린다 — 옛 이름의 정책은 새 이름의 도구에 걸리지 않는다. 한 쌍에만
 * 옮겨도 같다: 나머지 쌍의 영역이 정책 없이 불린다.
 *
 * <p>함정: 옛 버전 instance 가 아직 도는 배포에서는 표시가 남은 뒤 그 instance 가 옛 이름으로 저장한 정책이 옮겨지지 못한다.
 * 모든 instance 를 멈추고 새 버전을 올리면 생기지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SettingToolsPolicyMigration implements ApplicationRunner {

    static final String MARKER_ID = "setting-tools-by-bundle";
    // Prospector·Starter Questions 의 쌍은 앞 옮기기 뒤에 생겼다 — 이미 옮긴 배포는 Resources 쌍의 정책을 그 쌍에도 싣는다.
    static final String SCREEN_PAIRS_MARKER_ID = "setting-tools-screen-pairs";

    private final ToolPolicyService toolPolicyService;
    private final StartupCorrections startupCorrections;
    private final PlatformTransactionManager transactionManager;

    @Override
    public void run(ApplicationArguments args) {
        once(MARKER_ID, SettingToolsPolicyMigration::split);
        once(SCREEN_PAIRS_MARKER_ID, SettingToolsPolicyMigration::splitResources);
    }

    private void once(String marker, Function<String, List<String>> split) {
        if (startupCorrections.done(marker)) {
            return;
        }
        try {
            Integer moved = new TransactionTemplate(transactionManager).execute(s -> {
                int rows = toolPolicyService.splitKeys(split);
                startupCorrections.markDone(marker);
                return rows;
            });
            if (moved != null && moved > 0) {
                log.info("[SettingToolsByBundle] Tool Policy {}건을 묶음마다의 설정 도구로 옮김", moved);
            }
        } catch (RuntimeException e) {
            // 기동을 멈춘다 — 이대로 뜨면 이 process 가 도는 내내 운영자의 제한이 풀린 채 도구가 불린다.
            // 표시가 없으니 다음 기동이 다시 시도한다.
            throw new IllegalStateException("[SettingToolsByBundle] Tool Policy 를 새 이름으로 옮기지 못해 기동을 멈춘다", e);
        }
    }

    /** @return 옛 키가 갈려 들어갈 새 키들 — 표면 앞머리({@code surface:})는 그대로 둔다. 옮길 키가 아니면 빈 목록 */
    static List<String> split(String key) {
        int cut = key.lastIndexOf(ToolPolicyService.SURFACE_SEPARATOR);
        String surface = cut < 0 ? "" : key.substring(0, cut + 1);
        String tool = key.substring(cut + 1);
        Function<SettingBundle, String> side;
        if (SettingBundle.FORMER_READ.equalsIgnoreCase(tool)) {
            side = b -> b.read().wire();
        } else if (SettingBundle.FORMER_EDIT.equalsIgnoreCase(tool)) {
            side = b -> b.edit().wire();
        } else {
            return List.of();
        }
        // 화면 도구가 받은 영역은 그 도구의 정책을 따른다 — 그 도구에 이미 있는 정책을 옛 설정 도구의 것으로 덮지 않는다.
        return Arrays.stream(SettingBundle.values()).filter(b -> !b.hosted()).map(b -> surface + side.apply(b)).toList();
    }

    /** @return Resources 쌍의 키가 실릴 Prospector·Starter Questions 쌍의 키(원래 키도 남긴다). 옮길 키가 아니면 빈 목록 */
    static List<String> splitResources(String key) {
        int cut = key.lastIndexOf(ToolPolicyService.SURFACE_SEPARATOR);
        String surface = cut < 0 ? "" : key.substring(0, cut + 1);
        String tool = key.substring(cut + 1);
        Function<SettingBundle, String> side;
        if (SettingBundle.RESOURCES.read().matches(tool)) {
            side = b -> b.read().wire();
        } else if (SettingBundle.RESOURCES.edit().matches(tool)) {
            side = b -> b.edit().wire();
        } else {
            return List.of();
        }
        return Stream.of(SettingBundle.RESOURCES, SettingBundle.PROSPECTOR, SettingBundle.STARTER_QUESTIONS)
                .map(b -> surface + side.apply(b)).toList();
    }
}
