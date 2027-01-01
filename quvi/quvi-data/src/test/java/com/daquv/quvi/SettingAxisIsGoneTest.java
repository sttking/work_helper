package com.daquv.quvi;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: property — 설정이 사람 축에 매달렸던 흔적이 프로덕션 코드에 0개다.
 *
 * <p>그 축은 두 얼굴이었다: 사람마다 한 행을 두는 설정 표와, 그 표를 배포 전체가 한 행으로 쓰게
 * 누르던 노브. 둘 다 사라졌고, 설정은 범위와 배포가 나눠 갖는다.
 *
 * <p>되살아나는 방식이 "그 노브를 한 자리에만 다시 읽는 것"이라 파일 전수로 잠근다 — 한 자리만
 * 되살아나도 그 배포의 설정 해석이 다시 사람 축으로 갈린다.
 *
 * <p>컨텍스트를 띄우지 않는다 — 설정 조합과 무관하게 전수를 봐야 한다. 마이그레이션 패키지는
 * 제외한다: 이미 배포된 changeset 이 <b>그 시점의</b> 스키마를 읽는 코드라, 지금 스키마에 없는
 * 표를 부르는 것이 정상이다(fresh DB 는 그 표가 아직 있을 때 그 changeset 을 돈다).
 */
class SettingAxisIsGoneTest {

    private static final Path JAVA_ROOT = Paths.get("src/main/java");
    private static final Path MIGRATION = Paths.get("src/main/java/com/daquv/quvi/migration");

    /**
     * 낱말 경계로 찾는다 — {@code QueryGuardConnectionSettingRepository} 처럼 접미가 겹치는 무관한 이름이
     * 걸리면 그 오탐을 피하려고 이 목록을 느슨하게 만들게 된다.
     */
    private static final List<Pattern> BANNED = Stream.of(
            "\\bquvi\\.common-setting-id\\b",   // 배포 전체를 한 설정 행으로 누르던 노브
            "\\bcommonSettingId\\b",
            "\\bSettingRepository\\b",          // 사람마다 한 행을 두던 설정 표
            "\\bquvi_setting\\b")
            .map(Pattern::compile).toList();

    @Test
    void noProductionCodeReachesForThePerPersonSettingAxis() throws IOException {
        try (Stream<Path> files = Files.walk(JAVA_ROOT)) {
            List<String> offenders = files
                    .filter(p -> p.toString().endsWith(".java"))
                    .filter(p -> !p.startsWith(MIGRATION))
                    .filter(SettingAxisIsGoneTest::mentionsBannedName)
                    .map(Path::toString)
                    .toList();

            assertThat(offenders)
                    .as("설정은 범위와 배포가 나눠 갖는다 — 사람 축을 다시 열면 계정마다 채우는 부담이 돌아온다")
                    .isEmpty();
        }
    }

    /** 노브는 yml 에서도 사라져야 한다 — 코드가 relaxed binding 으로 raw env 를 주워 읽는다. */
    @Test
    void noYamlDeclaresTheDeprecatedKnob() throws IOException {
        assertThat(Files.readString(Paths.get("src/main/resources/application.yml"), StandardCharsets.UTF_8))
                .doesNotContain("common-setting-id");
    }

    private static boolean mentionsBannedName(Path path) {
        try {
            String body = Files.readString(path, StandardCharsets.UTF_8);
            return BANNED.stream().anyMatch(p -> p.matcher(body).find());
        } catch (IOException e) {
            return false;
        }
    }
}
