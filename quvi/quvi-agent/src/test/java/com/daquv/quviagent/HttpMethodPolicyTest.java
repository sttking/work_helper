package com.daquv.quviagent;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.type.classreading.MetadataReader;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;

/**
 * property — every quring-agent entry point takes only GET and POST, with one exception: the SCIM door, whose IdP client is
 * written to RFC 7644, takes PUT, PATCH and DELETE, and only on its own paths. Counted by classpath reflection, not by
 * a booted context, so a bean behind a switch is counted too. A new PUT, PATCH or DELETE anywhere else fails the build.
 *
 * Rule: SS-I4, SS-I6, PID-A3
 */
class HttpMethodPolicyTest {

    private static final String BASE_PACKAGE = "com.daquv.quviagent";
    private static final Set<RequestMethod> ALLOWED = EnumSet.of(RequestMethod.GET, RequestMethod.POST);
    /** The SCIM door — the one controller allowed more, and only under its own prefix. */
    private static final String SCIM_CONTROLLER = "com.daquv.quviagent.scim.ScimController";
    private static final String SCIM_PREFIX = "/scim/v2/";
    private static final Set<RequestMethod> SCIM_ALLOWED = EnumSet.of(RequestMethod.GET, RequestMethod.POST,
            RequestMethod.PUT, RequestMethod.PATCH, RequestMethod.DELETE);
    @Test
    void everyEntryPointButTheScimDoorTakesOnlyGetOrPost() throws Exception {
        List<String> violations = new ArrayList<>();
        List<String> scanned = new ArrayList<>();
        for (Class<?> controller : controllers()) {
            scanned.add(controller.getName());
            boolean scim = SCIM_CONTROLLER.equals(controller.getName());
            violations.addAll(violationsOf(controller, scim ? SCIM_ALLOWED : ALLOWED));
        }
        assertThat(scanned).as("the scan finds controllers, the SCIM door among them").contains(SCIM_CONTROLLER)
                .hasSizeGreaterThan(20);
        assertThat(violations).as("GET/POST only, but for the SCIM door — update = POST /{id},"
                + " delete = POST /{id}/delete:\n" + String.join("\n", violations)).isEmpty();
    }

    @Test
    void theScimDoorTakesItsWiderMethodsOnlyUnderItsOwnPrefix() throws Exception {
        Class<?> scim = Class.forName(SCIM_CONTROLLER, false, getClass().getClassLoader());
        List<String> outside = new ArrayList<>();
        int wide = 0;
        for (Method m : scim.getDeclaredMethods()) {
            RequestMapping rm = AnnotatedElementUtils.findMergedAnnotation(m, RequestMapping.class);
            if (rm == null) {
                continue;
            }
            for (String path : rm.path()) {
                if (!path.startsWith(SCIM_PREFIX)) {
                    outside.add(m.getName() + " -> " + path);
                }
            }
            if (Arrays.stream(rm.method()).anyMatch(x -> !ALLOWED.contains(x))) {
                wide++;
            }
        }
        assertThat(outside).isEmpty();
        assertThat(wide).as("PUT, PATCH and DELETE on Users and Groups").isEqualTo(6);
    }

    @Test
    void theCheckCatchesUnrestrictedAndWiderMappings() {
        assertThat(violationsOf(MixedMappings.class, ALLOWED)).containsExactlyInAnyOrder(
                "MixedMappings#any -> no method (takes every method)", "MixedMappings#put -> [PUT]",
                "MixedMappings#patch -> [PATCH]", "MixedMappings#delete -> [DELETE]");
        assertThat(violationsOf(MixedMappings.class, SCIM_ALLOWED))
                .containsExactly("MixedMappings#any -> no method (takes every method)");
    }

    private List<Class<?>> controllers() throws ClassNotFoundException {
        AnnotationTypeFilter controller = new AnnotationTypeFilter(Controller.class);
        // 스캐너는 @Conditional 을 지금 환경으로 재서 꺼진 빈을 뺀다 — 스위치 뒤의 문도 세려고 그 판정을 건너뛴다.
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false) {
            @Override
            protected boolean isCandidateComponent(MetadataReader reader) throws IOException {
                return controller.match(reader, getMetadataReaderFactory());
            }
        };
        List<Class<?>> out = new ArrayList<>();
        for (var bd : scanner.findCandidateComponents(BASE_PACKAGE)) {
            out.add(Class.forName(bd.getBeanClassName(), false, getClass().getClassLoader()));
        }
        return out;
    }

    private static List<String> violationsOf(Class<?> controller, Set<RequestMethod> allowed) {
        RequestMapping classMapping = AnnotatedElementUtils.findMergedAnnotation(controller, RequestMapping.class);
        List<String> violations = new ArrayList<>();
        for (Method m : controller.getDeclaredMethods()) {
            RequestMapping rm = AnnotatedElementUtils.findMergedAnnotation(m, RequestMapping.class);
            if (rm == null) {
                continue;
            }
            // Spring 은 클래스와 메서드의 제한을 합치고, 합친 것이 비면 모든 메서드를 받는다 — 빈 제한도 위반이다.
            Set<RequestMethod> accepted = EnumSet.noneOf(RequestMethod.class);
            if (classMapping != null) {
                accepted.addAll(Arrays.asList(classMapping.method()));
            }
            accepted.addAll(Arrays.asList(rm.method()));
            String handler = controller.getSimpleName() + "#" + m.getName();
            if (accepted.isEmpty()) {
                violations.add(handler + " -> no method (takes every method)");
                continue;
            }
            accepted.removeAll(allowed);
            if (!accepted.isEmpty()) {
                violations.add(handler + " -> " + accepted);
            }
        }
        return violations;
    }

    // 검사 자체의 표본 — @Controller 가 없어 scan 에 잡히지 않는다.
    static class MixedMappings {
        @RequestMapping("/any")
        void any() { }

        @PutMapping("/put")
        void put() { }

        @PatchMapping("/patch")
        void patch() { }

        @DeleteMapping("/delete")
        void delete() { }

        @GetMapping("/get")
        void get() { }

        @PostMapping("/post")
        void post() { }
    }
}
