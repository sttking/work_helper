package com.daquv.quviagent.parity;

import java.lang.reflect.Modifier;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import com.daquv.quviagent.areas.SettingArea;
import com.daquv.quviagent.remotedir.RemoteDirsMcp;
import com.daquv.quviagent.runtime.tool.WriteFileTool;
import com.daquv.quviagent.runtime.tool.canvas.SaveAsAppTool;
import com.daquv.quviagent.runtime.tool.context.AddContextTool;
import com.daquv.quviagent.runtime.tool.context.DeleteContextTool;
import com.daquv.quviagent.runtime.tool.context.EditContextTool;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.type.classreading.MetadataReader;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.core.type.filter.AssignableTypeFilter;
import org.springframework.objenesis.ObjenesisStd;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;

/**
 * invariant — a screen holds no write that the conversation's tools lack, what is done to a conversation or a room
 * included. Every write entry point of quring-agent is the outlet of a setting area's op or of a dedicated tool, or
 * exempt under one of a closed set of categories of what an agent is not handed, or pending under the issue that closes
 * it. An endpoint added with none of these fails the build; so does a listed endpoint that no longer exists, an area op
 * that the area does not declare, a tool that does not exist, an exemption outside the categories and a pending line
 * that cites no issue.
 *
 * Rule: QRG-I8, AGH-I35, AOP-I1
 */
class WriteEndpointParityTest {

    private static final String BASE_PACKAGE = "com.daquv.quviagent";
    private static final Set<RequestMethod> READS = EnumSet.of(RequestMethod.GET, RequestMethod.HEAD,
            RequestMethod.OPTIONS);

    /** The tools outside the setting areas that do what a screen does — read from their classes, so a renamed one fails. */
    private static final Set<String> DEDICATED_TOOLS = Set.of(AddContextTool.NAME, EditContextTool.NAME,
            DeleteContextTool.NAME, SaveAsAppTool.NAME, WriteFileTool.NAME, RemoteDirsMcp.EDIT, sessionTool("EditSessionsTool"),
            sessionTool("SendRoomMessageTool"), sessionTool("EditRoomTool"));

    /** 도구 없이 두는 까닭의 전부 — 여기 없는 까닭은 도구를 만들어야 한다는 뜻이다. */
    private static final Set<String> EXEMPTIONS = Set.of(
            "sign-in",      // a sign-in step: the person is not yet, or no longer, signed in
            "own-account",  // the person's own account, changed only from their browser's login session
            "person",       // an answer, approval or stop that only the person gives
            "own-device",   // what is sent from the browser or PC the person is at
            "trace",        // the record of what was seen or used, or the address a thing is viewed at
            "question",     // a question to the model that writes nothing
            "relay",        // a screen or app calling an attached server's tool, checked where that tool is made
            "no-screen",    // no quring screen calls it
            "protocol",     // SCIM, OAuth
            "service");     // a door of another service, the sandbox or the desktop app

    private record Line(String endpoint, String kind, String detail) {
    }

    @Test
    void everyWriteEntryPointIsAnAreaOpOrExemptWithAReasonOrPendingUnderTheIssue() throws Exception {
        Map<String, Line> listed = listed();
        Set<String> found = writeEndpoints();

        Set<String> unclassified = new TreeSet<>(found);
        unclassified.removeAll(listed.keySet());
        assertThat(unclassified).as("write entry points no area, exemption or pending line names — give the operation an "
                + "area op (a read tool and a confirmation card), or list it in areas/write-endpoints.txt with the reason "
                + "it is not a person's setting").isEmpty();

        Set<String> stale = new TreeSet<>(listed.keySet());
        stale.removeAll(found);
        assertThat(stale).as("listed entry points that no controller declares any more").isEmpty();
    }

    @Test
    void anAreaLineNamesAnAreaThatDeclaresThatOp() throws Exception {
        Map<String, Set<String>> opsByArea = areaOps();
        List<String> wrong = new ArrayList<>();
        for (Line line : listed().values()) {
            if (!"area".equals(line.kind())) {
                continue;
            }
            String[] parts = line.detail().split("\\s+");
            Set<String> ops = opsByArea.get(parts[0]);
            if (parts.length != 2 || ops == null || !ops.contains(parts[1])) {
                wrong.add(line.endpoint() + " -> " + line.detail());
            }
        }
        assertThat(opsByArea).as("the scan finds the setting areas").isNotEmpty();
        assertThat(wrong).as("area lines whose area or op is not declared").isEmpty();
    }

    @Test
    void aToolLineNamesDedicatedToolsThatExist() throws Exception {
        List<String> unknown = new ArrayList<>();
        int tools = 0;
        for (Line line : listed().values()) {
            if (!"tool".equals(line.kind())) {
                continue;
            }
            tools++;
            for (String name : line.detail().split("\\s+")) {
                if (!DEDICATED_TOOLS.contains(name)) {
                    unknown.add(line.endpoint() + " -> " + name);
                }
            }
        }
        assertThat(tools).isPositive();
        assertThat(unknown).as("tool lines naming a tool that is not a dedicated write tool").isEmpty();
    }

    @Test
    void anExemptionGivesItsReasonAndAPendingLineCitesTheIssue() throws Exception {
        List<String> bare = new ArrayList<>();
        for (Line line : listed().values()) {
            boolean ok = switch (line.kind()) {
                case "exempt" -> exemption(line.detail());
                case "pending" -> line.detail().matches("#\\d+ .{5,}");
                case "area", "tool" -> true;
                default -> false;
            };
            if (!ok) {
                bare.add(line.endpoint() + " -> " + line.kind() + " " + line.detail());
            }
        }
        assertThat(bare).isEmpty();
    }

    private static boolean exemption(String detail) {
        String[] parts = detail.split(" — ", 2);
        return parts.length == 2 && EXEMPTIONS.contains(parts[0]) && parts[1].length() >= 10;
    }

    private static String sessionTool(String type) {
        try {
            Field name = Class.forName(BASE_PACKAGE + ".session." + type).getDeclaredField("NAME");
            name.setAccessible(true);
            return (String) name.get(null);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(type, e);
        }
    }

    // ===== 읽기 =====

    private Map<String, Line> listed() throws IOException {
        Map<String, Line> out = new LinkedHashMap<>();
        String text = new String(new ClassPathResource("areas/write-endpoints.txt").getInputStream().readAllBytes(),
                StandardCharsets.UTF_8);
        for (String raw : text.split("\n")) {
            String line = raw.strip();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            String[] cells = line.split("\\|", 2);
            String endpoint = cells[0].strip();
            String rest = cells.length > 1 ? cells[1].strip() : "";
            String kind = rest.contains(" ") ? rest.substring(0, rest.indexOf(' ')) : rest;
            String detail = rest.contains(" ") ? rest.substring(rest.indexOf(' ') + 1).strip() : "";
            assertThat(out.put(endpoint, new Line(endpoint, kind, detail))).as("listed twice: " + endpoint).isNull();
        }
        return out;
    }

    private Set<String> writeEndpoints() throws Exception {
        Set<String> out = new TreeSet<>();
        for (Class<?> controller : controllers()) {
            RequestMapping classMapping = AnnotatedElementUtils.findMergedAnnotation(controller, RequestMapping.class);
            String prefix = classMapping == null || classMapping.path().length == 0 ? "" : classMapping.path()[0];
            for (Method m : controller.getDeclaredMethods()) {
                RequestMapping rm = AnnotatedElementUtils.findMergedAnnotation(m, RequestMapping.class);
                if (rm == null) {
                    continue;
                }
                List<RequestMethod> methods = rm.method().length == 0 ? List.of(RequestMethod.POST)
                        : Arrays.asList(rm.method());
                String[] paths = rm.path().length == 0 ? new String[] {""} : rm.path();
                for (RequestMethod method : methods) {
                    if (READS.contains(method)) {
                        continue;
                    }
                    for (String path : paths) {
                        out.add(method + " " + (prefix + path).replaceAll("\\{[^}/]*}", "{}"));
                    }
                }
            }
        }
        assertThat(out).as("the scan finds the write entry points").hasSizeGreaterThan(100);
        return out;
    }

    private Map<String, Set<String>> areaOps() throws Exception {
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false) {
            private final AssignableTypeFilter areas = new AssignableTypeFilter(SettingArea.class);

            @Override
            protected boolean isCandidateComponent(MetadataReader reader) throws IOException {
                return areas.match(reader, getMetadataReaderFactory());
            }
        };
        Map<String, Set<String>> out = new LinkedHashMap<>();
        ObjenesisStd objenesis = new ObjenesisStd();
        for (var bd : scanner.findCandidateComponents(BASE_PACKAGE)) {
            Class<?> type = Class.forName(bd.getBeanClassName(), false, getClass().getClassLoader());
            if (type.isInterface() || Modifier.isAbstract(type.getModifiers())) {
                continue;
            }
            // name() 과 ops() 는 칸을 읽지 않는다 — 생성자 없이 만든다.
            SettingArea area = (SettingArea) objenesis.newInstance(type);
            assertThat(out.put(area.name(), area.ops())).as("two areas named " + area.name()).isNull();
        }
        return out;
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
}
