package com.daquv.quvi;

import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: property — 전 HTTP seam GET/POST only.
 *
 * 고객사 엣지(리버스 프록시·WAF·L7 스위치)가 PUT/DELETE/PATCH 를 차단하고 GET/POST 만
 * 통과시키는 배포 대비. 정량 invariant: 컨트롤러 핸들러 매핑 중 non-GET/POST 매핑 = 0.
 * bean 게이트(quvi.chat.enabled 등)에 무관하게 잡기 위해 컨텍스트 부팅 대신 classpath 리플렉션으로 스캔한다.
 * 위반 시 수정=POST /{id}, 삭제=POST /{id}/delete 로 전환할 것.
 *
 * <p>삭제는 그 경로 끝의 {@code /delete} 하나로만 적는다 — 여러 건 삭제도 {@code /bulk/delete} 이고,
 * {@code bulk-delete} 처럼 삭제를 다른 낱말에 붙인 끝 조각은 없다. 자원마다 표기가 갈리면 호출자가 자원마다 확인해야 한다.
 *
 * Rule: SS-I5, SS-I6
 */
class HttpMethodPolicyTest {

    private static final String BASE_PACKAGE = "com.daquv.quvi";
    private static final Set<RequestMethod> ALLOWED = EnumSet.of(RequestMethod.GET, RequestMethod.POST);

    @Test
    void allControllerMappingsUseOnlyGetOrPost() throws Exception {
        ClassPathScanningCandidateComponentProvider scanner =
            new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(Controller.class));

        List<String> violations = new ArrayList<>();
        for (var bd : scanner.findCandidateComponents(BASE_PACKAGE)) {
            violations.addAll(violationsOf(Class.forName(bd.getBeanClassName(), false, getClass().getClassLoader())));
        }

        assertThat(violations)
            .as("전 HTTP seam GET/POST only. "
                + "GET/POST 외 메서드를 받는 매핑 발견 — 메서드를 GET/POST 로 명시하고, "
                + "수정=POST /{id}, 삭제=POST /{id}/delete 로 전환:\n"
                + String.join("\n", violations))
            .isEmpty();
    }

    @Test
    void deleteIsOnlyTheTrailingDeleteSegment() throws Exception {
        ClassPathScanningCandidateComponentProvider scanner =
            new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(Controller.class));

        List<String> violations = new ArrayList<>();
        for (var bd : scanner.findCandidateComponents(BASE_PACKAGE)) {
            violations.addAll(fusedDeletesOf(Class.forName(bd.getBeanClassName(), false, getClass().getClassLoader())));
        }

        assertThat(violations)
            .as("삭제는 경로 끝의 /delete 하나로만 적는다(여러 건 삭제는 /bulk/delete):\n"
                + String.join("\n", violations))
            .isEmpty();
    }

    @Test
    void checkCatchesUnrestrictedAndNonGetPostMappings() {
        assertThat(violationsOf(MixedMappings.class))
            .containsExactlyInAnyOrder(
                "MixedMappings#any -> 메서드 미지정(모든 메서드 수용)",
                "MixedMappings#head -> [HEAD]",
                "MixedMappings#getAndOptions -> [OPTIONS]");
        assertThat(violationsOf(ClassRestrictedToGet.class)).isEmpty();
    }

    @Test
    void checkCatchesDeleteFusedIntoAnotherWord() {
        assertThat(fusedDeletesOf(DeletePaths.class))
            .containsExactly("DeletePaths#fused -> /items/bulk-delete");
    }

    private static List<String> violationsOf(Class<?> controller) {
        RequestMapping classMapping = AnnotatedElementUtils.findMergedAnnotation(controller, RequestMapping.class);
        List<String> violations = new ArrayList<>();
        for (Method m : controller.getDeclaredMethods()) {
            RequestMapping rm = AnnotatedElementUtils.findMergedAnnotation(m, RequestMapping.class);
            if (rm == null) {
                continue;
            }
            // Spring 은 클래스와 메서드의 method 제한을 합집합으로 합치고, 합친 결과가 비면 모든 메서드를 받는다
            // (PUT/DELETE 포함). 그래서 금지 목록이 아니라 허용 목록으로, 빈 제한도 위반으로 본다.
            Set<RequestMethod> accepted = EnumSet.noneOf(RequestMethod.class);
            if (classMapping != null) {
                accepted.addAll(Arrays.asList(classMapping.method()));
            }
            accepted.addAll(Arrays.asList(rm.method()));
            String handler = controller.getSimpleName() + "#" + m.getName();
            if (accepted.isEmpty()) {
                violations.add(handler + " -> 메서드 미지정(모든 메서드 수용)");
                continue;
            }
            accepted.removeAll(ALLOWED);
            if (!accepted.isEmpty()) {
                violations.add(handler + " -> " + accepted);
            }
        }
        return violations;
    }

    private static List<String> fusedDeletesOf(Class<?> controller) {
        RequestMapping classMapping = AnnotatedElementUtils.findMergedAnnotation(controller, RequestMapping.class);
        String[] prefixes = classMapping == null || classMapping.path().length == 0
            ? new String[] {""} : classMapping.path();
        List<String> violations = new ArrayList<>();
        for (Method m : controller.getDeclaredMethods()) {
            RequestMapping rm = AnnotatedElementUtils.findMergedAnnotation(m, RequestMapping.class);
            if (rm == null) {
                continue;
            }
            for (String prefix : prefixes) {
                for (String path : rm.path().length == 0 ? new String[] {""} : rm.path()) {
                    String full = prefix + path;
                    List<String> words = Arrays.asList(full.substring(full.lastIndexOf('/') + 1).split("-"));
                    // delete-preview·preview-delete 는 지우지 않는 dry-run 읽기라 삭제 경로가 아니다.
                    if (words.size() > 1 && words.contains("delete") && !words.contains("preview")) {
                        violations.add(controller.getSimpleName() + "#" + m.getName() + " -> " + full);
                    }
                }
            }
        }
        return violations;
    }

    // 검사 자체의 표본 — @Controller 가 없어 component scan 에 잡히지 않는다.
    static class MixedMappings {
        @RequestMapping("/any")
        void any() { }

        @RequestMapping(value = "/head", method = RequestMethod.HEAD)
        void head() { }

        @RequestMapping(value = "/get-and-options", method = {RequestMethod.GET, RequestMethod.OPTIONS})
        void getAndOptions() { }

        @GetMapping("/get")
        void get() { }

        @PostMapping("/post")
        void post() { }
    }

    static class DeletePaths {
        @PostMapping("/items/bulk-delete")
        void fused() { }

        @PostMapping("/items/bulk/delete")
        void suffix() { }

        @PostMapping("/items/{id}/preview-delete")
        void preview() { }

        @GetMapping("/items/{id}/delete-preview")
        void impact() { }

        @PostMapping("/items/{id}/release-deleted-id")
        void deletedWord() { }
    }

    @RequestMapping(value = "/restricted", method = RequestMethod.GET)
    static class ClassRestrictedToGet {
        @RequestMapping("/inherits-get")
        void inheritsGet() { }
    }
}
