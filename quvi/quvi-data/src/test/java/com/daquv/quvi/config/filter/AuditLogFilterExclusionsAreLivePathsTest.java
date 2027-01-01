package com.daquv.quvi.config.filter;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.type.classreading.MetadataReader;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;

import java.io.IOException;
import java.lang.reflect.Method;
import java.net.URL;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 공통 입구가 빼는 POST 경로는 지금 매핑된 경로에 닿는다. 경로 이름이 바뀌었는데 목록이 옛 이름으로 남으면
 * 빼려던 조회가 쓰기로 남고(Document Query 미리보기가 그랬다), 반대로 지나치게 넓은 접두는 그 아래 조작을 통째로 뺀다 —
 * 어느 쪽이든 목록과 매핑이 따로 사는 동안에는 보이지 않는다.
 *
 * Rule: AU-C3
 */
class AuditLogFilterExclusionsAreLivePathsTest {

    private static final Set<String> POST_PATHS = new HashSet<>();
    private static final URL MAIN_CLASSES = AuditLogFilter.class.getProtectionDomain().getCodeSource().getLocation();

    @BeforeAll
    static void collectPostMappings() throws ClassNotFoundException, IOException {
        AnnotationTypeFilter controllers = new AnnotationTypeFilter(Controller.class);
        // 조건(@ConditionalOnProperty)은 보지 않는다 — MCP 표면처럼 기본으로 꺼진 controller 의 경로도 목록이 가리킨다.
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false) {
            @Override
            protected boolean isCandidateComponent(MetadataReader reader) throws IOException {
                return controllers.match(reader, getMetadataReaderFactory());
            }
        };
        for (BeanDefinition definition : scanner.findCandidateComponents("com.daquv.quvi")) {
            Class<?> type = Class.forName(definition.getBeanClassName(), false, AuditLogFilter.class.getClassLoader());
            // test classpath 의 probe controller(AdminCurationScopeAuthzTest 같은)는 운영에 없는 경로를 매핑한다 —
            // 그 경로에 기대 죽은 제외 항목이 통과하지 않도록 AuditLogFilter 와 같은 자리(main classes)에서 온 것만 센다.
            if (!MAIN_CLASSES.equals(type.getProtectionDomain().getCodeSource().getLocation())) {
                continue;
            }
            RequestMapping base = AnnotatedElementUtils.findMergedAnnotation(type, RequestMapping.class);
            String[] prefixes = base == null || base.path().length == 0 ? new String[]{""} : base.path();
            for (Method method : type.getDeclaredMethods()) {
                RequestMapping mapping = AnnotatedElementUtils.findMergedAnnotation(method, RequestMapping.class);
                if (mapping == null || (mapping.method().length > 0
                        && !Arrays.asList(mapping.method()).contains(RequestMethod.POST))) {
                    continue;
                }
                String[] paths = mapping.path().length == 0 ? new String[]{""} : mapping.path();
                for (String prefix : prefixes) {
                    for (String path : paths) {
                        POST_PATHS.add(prefix + path);
                    }
                }
            }
        }
        assertThat(POST_PATHS).as("controller 를 하나도 못 읽으면 아래 단언이 모두 헛돈다").isNotEmpty();
    }

    @Test
    void everyQueryPathPrefixesAMappedPost() {
        for (String queryPath : AuditLogFilter.QUERY_PATHS) {
            assertThat(POST_PATHS).as("매핑에 닿지 않는 조회 경로: " + queryPath)
                    .anyMatch(path -> path.startsWith(queryPath));
        }
    }

    @Test
    void everySelfRecordingPathIsAMappedPost() {
        for (String selfRecording : AuditLogFilter.SELF_RECORDING_PATHS) {
            assertThat(POST_PATHS).as("매핑에 없는 자기 기록 경로: " + selfRecording).contains(selfRecording);
        }
    }

    @Test
    void everyNotOperationPathIsAMappedPost() {
        for (String notOperation : AuditLogFilter.NOT_OPERATION_PATHS) {
            assertThat(POST_PATHS).as("매핑에 없는 조작 아닌 경로: " + notOperation).contains(notOperation);
        }
    }

    @Test
    void everyExactQueryPathIsAMappedPost() {
        for (String queryPath : AuditLogFilter.QUERY_EXACT_PATHS) {
            assertThat(POST_PATHS).as("매핑에 없는 조회 경로: " + queryPath).contains(queryPath);
        }
    }

    @Test
    void everyPolledPostPathIsAMappedPost() {
        for (String polled : AuditLogFilter.POLLED_POST_PATHS) {
            assertThat(POST_PATHS).as("매핑에 없는 주기 조회 경로: " + polled).contains(polled);
        }
    }

    @Test
    void everyBodyKeptOutPathIsAMappedPost() {
        for (Pattern kept : AuditLogFilter.BODY_KEPT_OUT_PATHS) {
            assertThat(POST_PATHS).as("매핑에 닿지 않는 본문 뺄 경로: " + kept)
                    .anyMatch(path -> kept.matcher(path).matches());
        }
    }

    @Test
    void everyHandedOverPathIsAMappedPost() {
        for (Pattern handedOver : AuditLogFilter.RECORDED_ONCE_HANDED_OVER_PATHS) {
            assertThat(POST_PATHS).as("매핑에 닿지 않는 넘겨받는 경로: " + handedOver)
                    .anyMatch(path -> handedOver.matcher(path).matches());
        }
    }

    @Test
    void everyOwnConversationWriteIsAMappedPost() {
        for (Pattern write : AuditLogFilter.OWN_CONVERSATION_WRITES) {
            assertThat(POST_PATHS).as("매핑에 닿지 않는 대화 쓰기 경로: " + write)
                    .anyMatch(path -> write.matcher(path).matches());
        }
    }
}
