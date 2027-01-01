package com.daquv.quviagent.runtime.tool;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.daquv.quviagent.llm.dto.ToolCall;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.workspace.SessionWorkspaceService;

/**
 * regression — a call that names an argument the tool does not have does nothing and says so. WriteFile was asked to put rows in
 * under a name the running version did not know, wrote the values over the rows that stood there and answered success
 * (2026-12-27).
 *
 * Rule: AGH-I42
 */
class DeclaredArgumentsTest {

    @TempDir
    Path root;

    private SessionWorkspaceService files;

    private String write(Map<String, Object> arguments) {
        files = SessionWorkspaceService.at(root, 1 << 20, 7);
        Toolbox toolbox = Toolbox.of(List.of(WriteFileTool.definition()), new WriteFileTool(files, "u1", "c1"));
        return toolbox.dispatch(new WorkflowControl("w1", e -> { }), ToolCall.builder().id("t1").name(WriteFileTool.NAME).arguments(arguments).build());
    }

    private static Map<String, Object> sheet(Object... more) {
        Map<String, Object> sheet = new HashMap<>(Map.of("name", "S", "rows", List.of(List.of("a", 1))));
        for (int i = 0; i < more.length; i += 2) {
            sheet.put((String) more[i], more[i + 1]);
        }
        return sheet;
    }

    @Test
    void anArgumentTheToolDoesNotHaveIsRefusedByNameAndNothingIsWritten() throws Exception {
        String refused = write(Map.of("name", "a.xlsx", "sheets", List.of(sheet()), "insertRows", List.of()));

        assertThat(refused).contains("INVALID_ARGUMENT").contains("'insertRows'").contains("insert, ").contains("nothing was done");
        assertThat(files.list("u1", "c1")).isEmpty();
    }

    @Test
    void theRefusalCarriesTheDefinitionOfNow_soACallerHoldingAnOldOneCanCallAgain() throws Exception {
        String refused = write(Map.of("name", "a.xlsx", "sheets", List.of(sheet()), "insertRows", List.of()));

        assertThat(ToolResponse.errorMessage(refused))
                .contains(JsonMappers.DEFAULT.valueToTree(WriteFileTool.definition().getParameters()).toString());
    }

    @Test
    void aFieldInsideAnArgumentIsHeldTooWhereTheToolClosedIt() throws Exception {
        String refused = write(Map.of("name", "a.xlsx", "sheets", List.of(sheet(), sheet("colums", List.of("x")))));

        assertThat(refused).contains("INVALID_ARGUMENT").contains("'sheets[1].colums'");
        assertThat(files.list("u1", "c1")).isEmpty();
    }

    @Test
    void aDeclaredCallGoesThrough_andSoDoesAFieldLeftNull() throws Exception {
        Map<String, Object> arguments = new HashMap<>(Map.of("name", "a.xlsx", "sheets", List.of(sheet())));
        arguments.put("insertRows", null);

        assertThat(write(arguments)).contains("\"success\":true");
        assertThat(files.list("u1", "c1")).hasSize(1);
    }

    @Test
    void aSchemaThatNamesNoFieldsOrLeavesAnInnerObjectOpenIsNotJudged() {
        Map<String, Object> open = Map.of("properties", Map.of("values", Map.of("type", "object",
                "properties", Map.of("a", Map.of("type", "string")))));

        assertThat(DeclaredArguments.refusal("T", Map.of("type", "object"), Map.of("x", 1))).isNull();
        assertThat(DeclaredArguments.refusal("T", open, Map.of("values", Map.of("b", 1)))).isNull();
        assertThat(DeclaredArguments.refusal("T", open, Map.of("value", 1))).contains("'value'");
    }

    @Test
    void aToolThatJudgesForItselfGetsTheCallAsItCame() {
        ToolDefinition served = ToolDefinition.builder().name("lookup").description("")
                .parameters(Map.of("type", "object", "properties", Map.of("id", Map.of("type", "string")))).build();
        ToolHandler server = new ToolHandler() {
            @Override
            public boolean canHandle(String toolName) {
                return true;
            }

            @Override
            public boolean judgesUndeclaredArguments(String toolName) {
                return true;
            }

            @Override
            public String execute(WorkflowControl control, String toolCallId, String toolName, Map<String, Object> arguments) {
                return arguments.keySet().toString();
            }
        };

        assertThat(Toolbox.of(List.of(served), server).dispatch(new WorkflowControl("w1", e -> { }),
                ToolCall.builder().id("t1").name("lookup").arguments(Map.of("other", 1)).build())).isEqualTo("[other]");
    }

    @Test
    void skillCalledByItsFormerArgumentLoadsNothingAndIsToldTheRightName() {
        SkillTool skill = new SkillTool(null, List.of(), List.of(new SkillTool.Held("monthly-close", "steps")), List.of());

        String refused = Toolbox.of(List.of(SkillTool.definition()), skill).dispatch(new WorkflowControl("w1", e -> { }),
                ToolCall.builder().id("t1").name(SkillTool.NAME).arguments(Map.of("name", "monthly-close")).build());

        assertThat(refused).contains("INVALID_ARGUMENT").contains("'name'").contains("Its arguments are skill.");
        assertThat(skill.loaded()).isEmpty();
    }
}
