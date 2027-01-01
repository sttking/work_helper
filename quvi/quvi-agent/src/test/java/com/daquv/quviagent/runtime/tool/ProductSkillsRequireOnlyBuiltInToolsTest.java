package com.daquv.quviagent.runtime.tool;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.runtime.tool.canvas.LookAtCanvasTool;
import com.daquv.quviagent.runtime.tool.canvas.OpenInCanvasTool;
import com.daquv.quviagent.session.AskInOrderTool;
import com.daquv.quviagent.trigger.TriggerTools;

/**
 * Rule: a Product skill is offered by this app's own tools, never by the name of a tool an MCP server happens to
 * publish — a server may rename or drop it, and another server may publish the same job under another name.
 */
class ProductSkillsRequireOnlyBuiltInToolsTest {

    @Test
    void everyRequiredToolIsOneThisAppOffersItself() {
        Set<String> builtIn = new HashSet<>(TriggerTools.NAMES);
        builtIn.addAll(Set.of(BashTool.NAME, WriteFileTool.NAME, OpenInCanvasTool.NAME, LookAtCanvasTool.NAME,
                SaveToolResultTool.NAME, AskInOrderTool.NAME));

        ProductSkills.ALL.forEach(skill -> assertThat(builtIn)
                .as("tools required by skill %s", skill.name()).containsAll(skill.requires()));
    }
}
