package com.daquv.quviagent.areas;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

import com.daquv.quviagent.ops.GetAgentLogTool;
import com.daquv.quviagent.ops.GetAgentStatusTool;
import com.daquv.quviagent.ops.GetAgentWorkflowTraceTool;
import com.daquv.quviagent.ops.ListAgentWorkflowsTool;
import com.daquv.quviagent.runtime.tool.audit.ReadAgentAuditLogTool;
import com.daquv.quviagent.support.JsonMappers;

/**
 * invariant — the product is delivered under names customers choose, and a model repeats the words it is given: no prompt,
 * no tool of the agent's own operation and no setting it may change names the product.
 *
 * Rule: QRG-I7
 */
@SpringBootTest(properties = {"quvi.agent.issuer.url=https://quring.example"})
class NoProductNameForTheModelTest {

    private static final Pattern NAMED = Pattern.compile("quring|quvi|큐비|큐링", Pattern.CASE_INSENSITIVE);
    // What a page's script calls.
    private static final Pattern KEPT = Pattern.compile("(window\\.|\\b)quvi\\.(chart|format|endpoints?|query|queries|request|registerTool)\\b"
            + "|quvi-app\\.json");

    @Autowired
    private List<SettingArea> areas;

    @Test
    void whatTheModelReadsNamesNoProduct() throws IOException {
        Map<String, String> texts = new LinkedHashMap<>();
        PathMatchingResourcePatternResolver found = new PathMatchingResourcePatternResolver();
        for (String pattern : List.of("classpath:/prompts/**/*.prompt", "classpath:/skills/*.md")) {
            for (Resource r : found.getResources(pattern)) {
                texts.put(r.getFilename(), r.getContentAsString(StandardCharsets.UTF_8));
            }
        }
        for (Object d : List.of(GetAgentLogTool.definition(), ListAgentWorkflowsTool.definition(),
                GetAgentWorkflowTraceTool.definition(), GetAgentStatusTool.definition(), ReadAgentAuditLogTool.definition())) {
            String json = JsonMappers.DEFAULT.writeValueAsString(d);
            texts.put(json.substring(0, 40), json);
        }
        for (SettingArea area : areas) {
            texts.put("area " + area.name(), area.summary() + area.screen() + area.fields());
        }
        for (SettingBundle bundle : SettingBundle.values()) {
            texts.put("bundle " + bundle, bundle.when() + AreaDefinitions.what(bundle));
        }
        assertThat(texts).hasSizeGreaterThan(30);

        List<String> naming = new ArrayList<>();
        texts.forEach((where, text) -> NAMED.matcher(KEPT.matcher(text).replaceAll("")).results()
                .forEach(m -> naming.add(where + ": " + m.group())));
        assertThat(naming).isEmpty();
    }
}
