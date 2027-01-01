package com.daquv.quvi.service.branchcontext;

import com.daquv.quvi.repository.LayerVersionRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Auto-fork branch 이름 생성기.
 *
 * <p>Format: {@code {prefix}-{userId}-{YYYYMMDD}-v{NNNN}}
 * <ul>
 *   <li>{@code prefix} : {@link #PREFIX_MCP}(MCP 정방향) · {@link #PREFIX_CONSOLE}(운영자 화면의 저장 시점 분기).
 *                        콘솔 대화는 여기를 쓰지 않는다 — agent 가 이름 지은 Branch 를 연다
 *   <li>{@code userId} : 운영자 식별자 — 30자 cap (column max 200 안에서 안전 여유)
 *   <li>{@code YYYYMMDD}: 생성 일자
 *   <li>{@code NNNN}    : 같은 (universeId, prefix, userId, date) 안에서 1 부터 zero-pad 4-digit
 *                        sequence. 다음 날은 v0001 부터 다시.
 * </ul>
 *
 * <p>예: {@code mcp-qv_demo-20260523-v0001}.
 *
 * <p>v counter 가 9999 까지 — 같은 (user, date) 안에서 1만 번 fork 면 한계. 그 전에 운영자 정리
 * 필요 — 한계 도달 시 명시 예외.
 */
@Slf4j
@Service
public class BranchNameGenerator {

    /**
     * MCP 정방향 진입점의 auto-fork prefix. 다른 prefix 의 Branch 와 이름으로 구분돼 운영자의
     * version 줄 Branch 목록에서 출처가 보인다 — MCP 는 운영자 session 포인터를 건드리지 않으므로
     * 인계는 version 줄의 명시 선택으로만 일어난다.
     */
    public static final String PREFIX_MCP = "mcp";
    /**
     * 운영자 화면이 main 위의 첫 저장에서 파는 branch 의 prefix. 화면은 이 이름을 대화상자에 미리
     * 채워 보여 주고 사람이 고칠 수 있다 — 사람이 고친 이름은 이 counter 밖이라 다음 제안과 겹치지 않는다.
     */
    public static final String PREFIX_CONSOLE = "edit";


    private static final int USER_ID_CAP = 30;
    private static final int MAX_V_PER_DAY = 9999;
    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("yyyyMMdd");
    private static final Pattern V_SUFFIX = Pattern.compile("-v(\\d{4})$");

    private final LayerVersionRepository layerVersionRepository;
    // 이름의 날짜이자 counter 의 범위. JVM 기본 zone 을 따른다 — 배포는 TZ 로 정한다.
    private final Clock clock;

    @Autowired
    public BranchNameGenerator(LayerVersionRepository layerVersionRepository) {
        this(layerVersionRepository, Clock.systemDefaultZone());
    }

    BranchNameGenerator(LayerVersionRepository layerVersionRepository, Clock clock) {
        this.layerVersionRepository = layerVersionRepository;
        this.clock = clock;
    }

    /**
     * 다음 자동 branch 이름 생성. DB lookup 으로 같은 prefix/user/date 안의 max v 계산 후 +1.
     *
     * @param prefix         {@link #PREFIX_MCP}·{@link #PREFIX_CONSOLE} — branch 이름의
     *                       소유 채널이자 재사용 scope 키다. 임의 문자열을 넣으면 그 채널만의
     *                       counter 가 새로 생겨 기존 branch 를 못 찾는다.
     * @param userId         운영자 user_id (30자 초과 시 truncate)
     * @param universeId     branch counter scope — Universe 별 independent counter
     * @throws IllegalStateException v 가 {@value #MAX_V_PER_DAY} 초과
     */
    public String nextName(String prefix, String userId, Long universeId) {
        String safeUser = truncate(userId);
        String today = LocalDate.now(clock).format(DATE_FMT);
        String base = prefix + "-" + safeUser + "-" + today + "-v";
        String pattern = base + "%";

        List<String> existing = layerVersionRepository
                .findBranchNamesByUniverseIdAndBranchNameLike(
                        universeId, pattern);

        int maxV = 0;
        for (String name : existing) {
            Matcher m = V_SUFFIX.matcher(name);
            if (m.find()) {
                try {
                    int v = Integer.parseInt(m.group(1));
                    if (v > maxV) maxV = v;
                } catch (NumberFormatException ignored) {}
            }
        }

        int next = maxV + 1;
        if (next > MAX_V_PER_DAY) {
            throw new IllegalStateException(
                    "Auto-fork branch counter exhausted for prefix=" + prefix
                            + " user=" + safeUser + " date=" + today + " (max=" + MAX_V_PER_DAY + ")");
        }
        return base + String.format("%04d", next);
    }

    private static String truncate(String userId) {
        if (userId == null || userId.isBlank()) {
            return "anon";
        }
        return userId.length() > USER_ID_CAP ? userId.substring(0, USER_ID_CAP) : userId;
    }
}
