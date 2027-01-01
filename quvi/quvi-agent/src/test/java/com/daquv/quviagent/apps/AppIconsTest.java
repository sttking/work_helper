package com.daquv.quviagent.apps;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.core.type.TypeReference;

/**
 * boundary — the icon names the conversation tools take are the ones quring-web has a picture for, and the ones the report skill
 * offers: a name on one side only would be saved and drawn as if the app had none.
 *
 * Rule: QAP-C22
 */
class AppIconsTest {

    @Test
    void theNamesAreTheOnesSharedWithTheScreen() throws Exception {
        List<String> shared = JsonMappers.DEFAULT.readValue(
                Path.of("..", "contracts", "fixtures", "app-icons.json").toFile(), new TypeReference<List<String>>() { });

        assertThat(AppIcons.NAMES).doesNotHaveDuplicates().containsExactlyInAnyOrderElementsOf(shared);
    }

    @Test
    void theReportSkillOffersEveryName() throws Exception {
        String skill = new ClassPathResource("skills/canvas_reports.md").getContentAsString(StandardCharsets.UTF_8);

        assertThat(skill).contains(String.join(", ", AppIcons.NAMES));
    }
}
