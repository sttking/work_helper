package com.daquv.quviweb.apps;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;

/**
 * invariant — the first response already says the deployment's product name, colour and pictures, on the sign-in screen too,
 * and a name written with markup stays text.
 *
 * Rule: QRG-I7, UX-I16
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(FirstPaintBrandingTest.Fixed.class)
class FirstPaintBrandingTest {

    static volatile Branding branding = Branding.NONE;

    @TestConfiguration
    static class Fixed {
        @Bean
        @Primary
        BrandingSource fixedBranding() {
            return () -> branding;
        }
    }

    @Autowired
    TestRestTemplate http;

    @BeforeEach
    void clear() {
        branding = Branding.NONE;
    }

    @Test
    void theDeploymentsNameColourAndPicturesAreInTheFirstResponse() {
        branding = new Branding("A&B \"$1\"", "#ffcc00", "#1f2937", "logoLight-0123456789abcdef.svg", null, null, null);
        for (String path : new String[] {"/", "/login", "/settings"}) {
            String page = http.getForObject(path, String.class);
            assertThat(page).as(path).contains("<title>A&amp;B &quot;$1&quot;</title>")
                    .contains("data-brand=\"pale\"").contains("--brand: #ffcc00; --on-brand: #1f2937")
                    .contains("<meta name=\"branding\" content=\"{&quot;productName&quot;:")
                    .contains("logoLight-0123456789abcdef.svg")
                    .contains("lang=\"ko\"").contains("data-theme=\"light\"");
        }
    }

    @Test
    void aDeploymentThatChoseNothingAndAColourThatIsNoneLeaveThePageAsItIs() {
        assertThat(http.getForObject("/", String.class)).contains("<title>QUVI</title>").doesNotContain("data-brand")
                .doesNotContain("name=\"branding\"");
        branding = new Branding(null, "red;}", "#ffffff", null, null, null, null);
        assertThat(http.getForObject("/", String.class)).doesNotContain("--brand");
    }
}
