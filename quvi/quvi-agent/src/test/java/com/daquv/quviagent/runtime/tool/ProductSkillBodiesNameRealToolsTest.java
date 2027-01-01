package com.daquv.quviagent.runtime.tool;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.areas.SettingBundle;
import com.daquv.quviagent.runtime.tool.apps.ListAppReportVersionsTool;
import com.daquv.quviagent.runtime.tool.apps.LoadAppReportVersionTool;
import com.daquv.quviagent.runtime.tool.canvas.ControlCanvasTool;
import com.daquv.quviagent.runtime.tool.canvas.LoadFromCanvasTool;
import com.daquv.quviagent.runtime.tool.canvas.LookAtCanvasTool;
import com.daquv.quviagent.runtime.tool.canvas.OpenInCanvasTool;
import com.daquv.quviagent.runtime.tool.canvas.SaveAsAppTool;
import com.daquv.quviagent.session.AskInOrderTool;
import com.daquv.quviagent.trigger.TriggerTools;

/**
 * incident — a Product skill body calls quvi-data's tools by name, so a tool renamed or dropped there leaves the skill
 * pointing at nothing and nothing fails (#11031). Every tool name a body writes in backticks is one this app offers
 * itself or one quvi-data's tool list (seed {@code tools.yaml}, or its data surface's own tools, Data Endpoint tools
 * included) has.
 */
class ProductSkillBodiesNameRealToolsTest {

    // A tool name is PascalCase of two humps or more; a bare word (Prospector), an argument (suggestOnly) or an enum
    // value (PENDING) is not one.
    private static final Pattern TOOL_NAME = Pattern.compile("`([A-Z][a-z0-9]+(?:[A-Z][a-z0-9]+)+)\\b");
    private static final Pattern SEED_TOOL = Pattern.compile("(?m)^  - name: (\\w+)\\s*$");
    private static final Pattern SURFACE_TOOL = Pattern.compile("TOOL_[A-Z_]+ = \"(\\w+)\"");

    @Test
    void everyToolNameASkillBodyWritesExists() throws IOException {
        Set<String> known = new HashSet<>(TriggerTools.NAMES);
        known.addAll(Set.of(BashTool.NAME, WriteFileTool.NAME, AskUserQuestionTool.NAME, OpenInCanvasTool.NAME,
                LoadFromCanvasTool.NAME, LookAtCanvasTool.NAME, ControlCanvasTool.NAME, SaveAsAppTool.NAME,
                ListAppReportVersionsTool.NAME, LoadAppReportVersionTool.NAME, SaveToolResultTool.NAME,
                AskInOrderTool.NAME,
                SettingBundle.SETTINGS.readTool(), SettingBundle.SETTINGS.editTool(),
                SettingBundle.APPS.editTool()));
        known.addAll(matches(SEED_TOOL, dataFile("src/main/resources/seed/tools.yaml")));
        known.addAll(matches(SURFACE_TOOL,
                dataFile("src/main/java/com/daquv/quvi/service/mcp/server/McpDataPlaneService.java")));
        known.addAll(matches(SURFACE_TOOL,
                dataFile("src/main/java/com/daquv/quvi/service/mcp/server/McpDataEndpointCatalog.java")));
        known.addAll(matches(SURFACE_TOOL,
                dataFile("src/main/java/com/daquv/quvi/service/mcp/server/McpVocCatalog.java")));

        ProductSkills.ALL.forEach(skill -> {
            Set<String> written = new TreeSet<>(matches(TOOL_NAME, skill.body()));
            written.removeAll(known);
            assertThat(written).as("tool names skill %s writes that no tool list has", skill.name()).isEmpty();
        });
    }

    private static Set<String> matches(Pattern pattern, String text) {
        Set<String> out = new TreeSet<>();
        Matcher m = pattern.matcher(text);
        while (m.find()) {
            out.add(m.group(1));
        }
        return out;
    }

    // quvi-data is a sibling module of the one under test; walking up finds the repository root from any working directory.
    private static String dataFile(String path) throws IOException {
        for (Path dir = Path.of("").toAbsolutePath(); dir != null; dir = dir.getParent()) {
            Path file = dir.resolve("quvi-data").resolve(path);
            if (Files.isRegularFile(file)) {
                return Files.readString(file, StandardCharsets.UTF_8);
            }
        }
        throw new IllegalStateException("quvi-data/" + path + " is not beside this module");
    }
}
