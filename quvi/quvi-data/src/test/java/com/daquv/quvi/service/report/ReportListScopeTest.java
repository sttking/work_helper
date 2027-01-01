package com.daquv.quvi.service.report;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 보고서 권한 판정은 호출자의 Universe 로 좁힌 조회만 쓴다.
 *
 * <p>잠그는 주장: 운영자는 자기가 선 Universe 로 격리되고, 소유 축(자기 것만 / 전 소유자)만 등급에
 * 따라 넓어진다. 운영자에게는 읽기도 쓰기도 그 범위 전체로 열리므로, 범위 축이 사라지면 남의
 * 고객사 보고서가 그대로 열린다.
 *
 * <p>회귀가 이 모양으로 들어온다: 등급별 분기를 넣으면서 범위 있는 리포지토리 조회를
 * {@code findAll()} + 메모리 필터로 바꾸면 Universe 축이 조용히 사라진다. 증상이 "남의 보고서가
 * 보인다" 가 아니라 "목록이 좀 길다" 라서 눈에 안 띈다.
 *
 * <p>컨텍스트를 띄우지 않는다 — 잠그려는 것이 조회 방식 자체라 소스를 직접 읽는다.
 */
class ReportListScopeTest {

    private static final Path POLICY =
            Paths.get("src/main/java/com/daquv/quvi/service/report/ReportAccessPolicy.java");

    @Test
    void reportListNeverReadsEveryReport() throws IOException {
        String source = Files.readString(POLICY, StandardCharsets.UTF_8);

        assertThat(Pattern.compile("reportRepository\\s*\\.\\s*findAll\\s*\\(").matcher(source).find())
                .as("보고서 판정이 전 Universe 를 훑고 있다. 조회는 universeId 를 받는 "
                        + "findByUniverseId / findByUserIdAndUniverseId... 로만 한다 "
                        + "(admin 은 자기 Universe 만 보고, customer 는 그 안에서 자기 것만 본다).")
                .isFalse();
    }

    @Test
    void reportListResolvesTheCallersUniverse() throws IOException {
        String source = Files.readString(POLICY, StandardCharsets.UTF_8);

        assertThat(source)
                .as("범위를 해소하지 않으면 어떤 조회를 쓰든 Universe 축이 없다")
                .contains("universeIdOf");
    }
}
