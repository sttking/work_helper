package com.daquv.quviagent;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

/** boundary — monitoring and the deployment server probe these exact paths; the same shape as quvi and web_quvi. */
@SpringBootTest
@AutoConfigureMockMvc
class HealthPathsTest {

    @Autowired
    private MockMvc mvc;

    @Test
    void infoCarriesTheLicenseStatus() throws Exception {
        // 테스트 빌드에는 커밋이 박히지 않아 License 없이 서비스하는 개발 빌드다.
        mvc.perform(get("/info")).andExpect(status().isOk())
                .andExpect(jsonPath("$.license.status").value("development"));
    }

    @Test
    void liveAndReadyAnswerUp() throws Exception {
        mvc.perform(get("/health/live")).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("UP"));
        mvc.perform(get("/health/ready")).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("UP"));
    }
}
