package com.daquv.quvi;

import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: property — 읽기 prefix {@code /scope} 아래의 핸들러 매핑 중 GET 아닌 것 = 0.
 *
 * <p>잠그는 주장: <b>자기 범위를 읽는 표면에는 쓰기가 없다.</b> 이 prefix 의 등급 바닥은
 * customer 이고, 같은 바닥으로 쓰기가 들어오면 편집 권한이 등급 한 칸만큼 조용히 내려간다.
 *
 * <p>왜 사람 규율로 안 되나: 쓰기가 새로 들어오는 경로는 "새 엔드포인트를 만든다" 가 아니라
 * "옆 컨트롤러에서 메서드를 복사해 온다" 이고, 복사된 {@code @PostMapping} 은 컴파일도 되고
 * 200 도 낸다. 회귀의 증상은 정상 동작이라 화면에서 안 보인다.
 *
 * <p>이 규칙은 GET/POST-only 규약({@link HttpMethodPolicyTest})과 짝을 이룬다 — 그쪽이 메서드
 * 집합을 둘로 좁혀 두기 때문에 여기서 GET 만 남기면 쓰기가 들어올 문법 자체가 없어진다.
 *
 * Rule: AR-C8, DOC-C8, SL-A6, SL-C10
 */
class ScopeSurfaceIsReadOnlyTest {

    private static final String BASE_PACKAGE = "com.daquv.quvi";
    private static final String READ_ONLY_PREFIX = "/scope";

    @Test
    void everyHandlerUnderTheScopePrefixIsGetOnly() throws Exception {
        ClassPathScanningCandidateComponentProvider scanner =
                new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new org.springframework.core.type.filter.AnnotationTypeFilter(Controller.class));

        List<String> violations = new ArrayList<>();
        List<String> covered = new ArrayList<>();

        for (var bd : scanner.findCandidateComponents(BASE_PACKAGE)) {
            Class<?> controller = Class.forName(bd.getBeanClassName(), false, getClass().getClassLoader());
            RequestMapping onClass = AnnotatedElementUtils.findMergedAnnotation(controller, RequestMapping.class);
            String basePath = onClass == null || onClass.value().length == 0 ? "" : onClass.value()[0];

            for (Method m : controller.getDeclaredMethods()) {
                RequestMapping rm = AnnotatedElementUtils.findMergedAnnotation(m, RequestMapping.class);
                if (rm == null) {
                    continue;
                }
                String path = basePath + (rm.value().length == 0 ? "" : rm.value()[0]);
                if (!path.startsWith(READ_ONLY_PREFIX)) {
                    continue;
                }
                String where = controller.getSimpleName() + "#" + m.getName() + " (" + path + ")";
                covered.add(where);
                if (!Arrays.equals(rm.method(), new RequestMethod[]{RequestMethod.GET})) {
                    violations.add(where + " -> " + Arrays.toString(rm.method()));
                }
            }
        }

        assertThat(covered)
                .as("%s 아래 핸들러가 하나도 안 잡혔다 — 스캔이 깨졌거나 읽기 표면이 통째로 사라졌다. "
                        + "이 상태에서는 아래 단언이 항상 통과한다.", READ_ONLY_PREFIX)
                .isNotEmpty();

        assertThat(violations)
                .as("%s 는 자기 범위를 '읽는' 표면이고 등급 바닥이 customer 다. "
                        + "쓰기는 admin floor 인 원래 표면(/semantic-layer, /api/eval, /note)에 남길 것:\n%s",
                        READ_ONLY_PREFIX, String.join("\n", violations))
                .isEmpty();
    }
}
