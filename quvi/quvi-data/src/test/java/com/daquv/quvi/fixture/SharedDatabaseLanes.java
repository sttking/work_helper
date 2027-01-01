package com.daquv.quvi.fixture;

import java.lang.reflect.AnnotatedElement;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.parallel.ResourceLocksProvider;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.annotation.MergedAnnotations;
import org.springframework.core.annotation.MergedAnnotations.SearchStrategy;
import org.springframework.test.context.ContextConfigurationAttributes;
import org.springframework.test.context.ContextCustomizer;
import org.springframework.test.context.ContextCustomizerFactory;
import org.springframework.test.context.MergedContextConfiguration;
import org.springframework.test.context.TestPropertySource;

import com.daquv.quvi.BaseIntegrationTest;

/**
 * {@link BaseIntegrationTest} 계열을 H2 {@value #LANES}벌에 나눠 세운다. 같은 DB 를 쓰는 클래스는 한 줄로 서고, 다른 DB 의 줄과는
 * 나란히 돈다 — DB 하나에 모두 세우면 그 한 줄이 유닛 테스트 단계의 길이가 된다.
 *
 * <p>줄은 클래스 이름으로 정해 실행마다 같다. 스스로 DB 를 선언한 클래스({@link TestDatabases#OWN})는 그 DB 의 줄에 선다.
 * 줄마다 Spring 컨텍스트를 한 번 더 띄우므로 늘리면 부팅이 는다.
 */
public final class SharedDatabaseLanes implements ContextCustomizerFactory, ResourceLocksProvider {

    private static final int LANES = 3;

    /** 줄 0 의 이름은 {@code application-test.yml} 의 DB 그대로다. */
    private static final String FIRST = "testdb";

    @Override
    public ContextCustomizer createContextCustomizer(Class<?> testClass, List<ContextConfigurationAttributes> attributes) {
        if (!BaseIntegrationTest.class.isAssignableFrom(testClass) || ownDatabase(testClass) != null) {
            return null;
        }
        String lane = lane(testClass);
        return lane.equals(FIRST) ? null : new LaneDatabase(lane);
    }

    @Override
    public Set<Lock> provideForClass(Class<?> testClass) {
        String own = ownDatabase(testClass);
        return Set.of(new Lock("h2-" + (own != null ? own : lane(testClass))));
    }

    private static String lane(Class<?> testClass) {
        int lane = Math.floorMod(testClass.getName().hashCode(), LANES);
        return lane == 0 ? FIRST : FIRST + "-" + lane;
    }

    private static String ownDatabase(AnnotatedElement testClass) {
        return MergedAnnotations.from(testClass, SearchStrategy.TYPE_HIERARCHY).stream(TestPropertySource.class)
                .flatMap(a -> Arrays.stream(a.getStringArray("properties")))
                .filter(p -> p.startsWith(TestDatabases.OWN))
                .map(p -> p.substring(TestDatabases.OWN.length()).split(";", 2)[0])
                .findFirst().orElse(null);
    }

    /** 이름이 같으면 같은 컨텍스트다 — record 의 equals 가 컨텍스트 캐시 키가 된다. */
    private record LaneDatabase(String name) implements ContextCustomizer {
        @Override
        public void customizeContext(ConfigurableApplicationContext context, MergedContextConfiguration config) {
            TestPropertyValues.of(TestDatabases.OWN + name + TestDatabases.OPTIONS).applyTo(context);
        }
    }
}
