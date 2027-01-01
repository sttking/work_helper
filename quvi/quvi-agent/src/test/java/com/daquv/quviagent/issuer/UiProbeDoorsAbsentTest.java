package com.daquv.quviagent.issuer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

/**
 * invariant — a quring started without the screen check key has no door: both paths answer 404 whatever header they
 * carry, so a customer deployment that leaves the key empty offers nothing to try a key against.
 *
 * Rule: PID-I26
 */
@SpringBootTest(properties = {"quvi.agent.issuer.url=https://quring.example", "quvi.ui-probe.token="})
@AutoConfigureMockMvc
class UiProbeDoorsAbsentTest {

    @Autowired
    private MockMvc mvc;

    @Test
    void neitherPathExistsWhereTheKeyIsNotSet() throws Exception {
        for (String path : List.of("/ui-probe-accounts", "/ui-probe-entry?user=root")) {
            assertThat(mvc.perform(get(path)).andReturn().getResponse().getStatus()).as(path).isEqualTo(404);
            assertThat(mvc.perform(get(path).header("X-UI-Probe-Token", "")).andReturn().getResponse().getStatus())
                    .as(path + " with an empty key").isEqualTo(404);
            assertThat(mvc.perform(get(path).header("X-UI-Probe-Token", "anything")).andReturn().getResponse()
                    .getStatus()).as(path + " with a key").isEqualTo(404);
        }
    }
}
