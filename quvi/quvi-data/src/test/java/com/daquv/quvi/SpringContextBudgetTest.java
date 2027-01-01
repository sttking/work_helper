package com.daquv.quvi;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

import java.io.IOException;
import java.lang.reflect.Field;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: property — Spring 컨텍스트 설정 변종 개수의 상한. 정량 invariant: 서로 다른 컨텍스트
 * 설정 ≤ {@link #BUDGET}.
 *
 * <p>이 수가 빌드 시간을 지배한다. 컨텍스트 하나가 부팅 수십 초이고, 컨텍스트가 갈리면 그
 * 부팅이 통째로 한 번 더 일어난다. 반면 Spring 을 안 쓰는 유닛 테스트는 클래스당 0.05초라
 * 몇백 개가 늘어도 빌드는 그대로다 — <b>테스트 개수가 아니라 컨텍스트 개수를 센다.</b>
 *
 * <p>컨텍스트를 가르는 것: 자기 {@code @SpringBootTest}(다른 {@code classes}/{@code properties}) ·
 * {@code @MockBean} · {@code @TestPropertySource} · {@code @ActiveProfiles} ·
 * {@code @AutoConfigureMockMvc}. 하나만 달라도 캐시 키가 갈려 컨텍스트가 새로 뜬다.
 *
 * <p>이 테스트가 빨개지면 선택은 둘이다 — (1) 빈 하나 스텁하자고 컨텍스트를 새로 만드는 대신
 * Mockito 로 그 클래스만 단위 테스트하거나, (2) 정말 필요하면
 * {@link com.daquv.quvi.fixture.TestDatabases} 로 자기 DB 를 함께 선언하고 {@link #BUDGET} 을
 * 올리며 그 대가(부팅 1회)를 여기 기록한다. ⛔ 그냥 숫자만 올리지 말 것.
 */
class SpringContextBudgetTest {

    /**
     * 현재 살아 있는 컨텍스트 수. 내역 (항목마다 그 컨텍스트를 가르는 것 — 클래스 이름이 아니라 DB 이름·스텁으로 찾는다):
     * <ol>
     *   <li>기본 컨텍스트 — {@code BaseIntegrationTest} 계열 중 자기 DB 를 선언하지 않은 클래스 전부</li>
     *   <li>{@code AnswerPersistenceIsolationTest} — TextStoreService 스텁 (DB {@code save-result-isolation})</li>
     *   <li>{@code SlImportCoverageTest} — SlExprSourceResolver 스텁 (DB {@code sl-import-coverage})</li>
     *   <li>{@code McpServer*BoundaryTest} · {@code McpOneDoorBoundaryTest} 등 MCP 문 클래스 —
     *       MockMvc + WebSocket 끔 + 수신 스트림·MCP 이벤트 켬 + 로그인 일시 중지 끔 (공유 — 같은 부트 property 와
     *       DB 이름을 선언해 캐시 키를 맞췄다. 데이터 표면 클래스도 스트림·이벤트를 켠 채로 통과하므로 따로 띄우지
     *       않는다)</li>
     *   <li>{@code AdminCurationScopeAuthzTest} — MockMvc + 프로브 컨트롤러</li>
     *   <li>{@code SeedLoaderTest} · {@code SetupRepairLeavesOpenPrTest} — 자기 DB {@code seed-loader} (기동이 남긴
     *       커밋된 seed 행을 공유 DB 에서 떼려고)</li>
     *   <li>{@code QueryGuardSqlLifecycleHistoryLoadIntegrationTest} 등 Query Guard 4 클래스 — Query Guard 켬 + 실행
     *       timeout 고정 (DB {@code yaja-sql-lifecycle})</li>
     *   <li>{@code QueryGuardSafePoolCrossInstanceRefreshIntegrationTest} — Query Guard 켬 (DB
     *       {@code yaja-pool-generation})</li>
     *   <li>{@code TestDatabases.ROLLBACK_OFF} 를 선언한 클래스 전부 — 롤백 끔 (같은 DB 이름으로
     *       캐시 키를 맞췄다). 대가는 부팅 1회이고, 그것으로 사는 것은 동시 요청·여러 인스턴스 사이의 정량 보증(예:
     *       Signup Code 의 사용 상한)과 옛 값 이관의 Universe 단위 되돌림처럼 실제 커밋이 없으면 보이지 않는 것들이다.</li>
     * </ol>
     *
     * <p>Query Guard 두 항목은 스텁이 아니라 <b>기능 플래그</b>를 {@code @TestPropertySource} 로 켜서
     * 갈린다 — 컨텍스트를 가르는 건 {@code @MockBean} 만이 아니다.
     */
    private static final int BUDGET = 10;

    private static final Pattern OWN_DB = Pattern.compile("jdbc:h2:mem:([^;]+)");

    @Test
    void springTestContextVariantsStayWithinBudget() throws Exception {
        Map<String, List<String>> byContext = new TreeMap<>();

        for (Class<?> test : testClasses()) {
            SpringBootTest boot =
                    AnnotatedElementUtils.findMergedAnnotation(test, SpringBootTest.class);
            if (boot == null) {
                continue;
            }
            byContext.computeIfAbsent(contextKey(test, boot), k -> new ArrayList<>())
                    .add(test.getSimpleName());
        }

        StringBuilder breakdown = new StringBuilder();
        byContext.forEach((key, users) ->
                breakdown.append("  · ").append(users.size()).append("개 클래스  ")
                        .append(String.join(", ", users.size() > 4 ? users.subList(0, 4) : users))
                        .append(users.size() > 4 ? ", …" : "").append('\n')
                        .append("      ").append(key).append('\n'));

        assertThat(byContext.keySet())
                .as("Spring 컨텍스트 설정 변종이 예산(%d)을 넘었다. 변종 하나 = 컨텍스트 부팅 1회 "
                        + "= 빌드에 수십 초. 빈 하나 스텁하려고 컨텍스트를 새로 만들고 있지 않은지 "
                        + "먼저 볼 것:%n%s", BUDGET, breakdown)
                .hasSizeLessThanOrEqualTo(BUDGET);
    }

    @Test
    void distinctContextsNeverShareOneInMemoryDatabase() throws Exception {
        // 같은 H2 이름을 쓰는 두 컨텍스트는 뒤에 뜬 쪽의 create-drop 이 앞 컨텍스트의 커밋된 행을 지운다.
        Map<String, TreeSet<String>> contextsByDb = new TreeMap<>();

        for (Class<?> test : testClasses()) {
            SpringBootTest boot =
                    AnnotatedElementUtils.findMergedAnnotation(test, SpringBootTest.class);
            TestPropertySource props =
                    AnnotatedElementUtils.findMergedAnnotation(test, TestPropertySource.class);
            if (boot == null || props == null) {
                continue;
            }
            for (String property : props.properties()) {
                Matcher db = OWN_DB.matcher(property);
                if (db.find()) {
                    contextsByDb.computeIfAbsent(db.group(1), k -> new TreeSet<>())
                            .add(contextKey(test, boot));
                }
            }
        }

        Map<String, TreeSet<String>> shared = new TreeMap<>();
        contextsByDb.forEach((db, keys) -> {
            if (keys.size() > 1) {
                shared.put(db, keys);
            }
        });
        assertThat(shared)
                .as("서로 다른 컨텍스트가 같은 in-memory H2 DB 이름을 선언했다 — 컨텍스트마다 DB 이름이 "
                        + "유일해야 한다(부트 property·스텁이 다르면 DB 이름도 다르게)")
                .isEmpty();
    }

    /** Spring 이 컨텍스트 캐시 키로 쓰는 축들 — 하나만 달라도 컨텍스트가 새로 뜬다. */
    private static String contextKey(Class<?> test, SpringBootTest boot) {
        TestPropertySource props =
                AnnotatedElementUtils.findMergedAnnotation(test, TestPropertySource.class);
        ActiveProfiles profiles =
                AnnotatedElementUtils.findMergedAnnotation(test, ActiveProfiles.class);

        // @MockBean 은 필드에 붙는다 — 상속 사슬을 거슬러 올라가며 전부 모은다.
        TreeSet<String> mocks = new TreeSet<>();
        for (Class<?> c = test; c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (f.isAnnotationPresent(MockBean.class)) {
                    mocks.add(f.getType().getSimpleName());
                }
            }
        }

        return "classes=" + Arrays.toString(boot.classes())
                + " bootProps=" + Arrays.toString(boot.properties())
                + " webEnv=" + boot.webEnvironment()
                + " profiles=" + (profiles == null ? "[]" : Arrays.toString(profiles.value()))
                + " propertySource=" + (props == null ? "[]" : Arrays.toString(props.properties()))
                + " mockMvc=" + AnnotatedElementUtils.hasAnnotation(test, AutoConfigureMockMvc.class)
                + " mocks=" + mocks;
    }

    /** {@code target/test-classes} 아래 컴파일된 테스트 클래스 전량. 초기화는 하지 않는다. */
    private static List<Class<?>> testClasses() throws IOException, URISyntaxException {
        Path root = Paths.get(Objects.requireNonNull(
                SpringContextBudgetTest.class.getProtectionDomain()
                        .getCodeSource().getLocation().toURI()));
        List<Class<?>> found = new ArrayList<>();
        try (Stream<Path> files = Files.walk(root)) {
            for (Path p : (Iterable<Path>) files.filter(f -> f.toString().endsWith(".class"))::iterator) {
                String name = root.relativize(p).toString()
                        .replace(java.io.File.separatorChar, '.')
                        .replaceAll("\\.class$", "");
                if (!name.startsWith("com.daquv.quvi")) {
                    continue;
                }
                try {
                    found.add(Class.forName(name, false,
                            SpringContextBudgetTest.class.getClassLoader()));
                } catch (Throwable notLoadable) {
                    // 로드 못 하는 클래스는 컨텍스트도 못 띄운다 — 셀 대상이 아니다.
                }
            }
        }
        return found;
    }
}
