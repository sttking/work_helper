package com.daquv.quviweb.apps;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;

/** invariant — a bundle answers the same to everyone: no cookie changes the answer, and the answer sets none.
 *
 * Rule: DEP-D19
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AppBundleCookieTest {

    @Autowired
    private TestRestTemplate http;

    @Autowired
    private AppBundleStore store;

    private ResponseEntity<byte[]> get(String url, String cookie) {
        HttpHeaders headers = new HttpHeaders();
        if (cookie != null) {
            headers.add(HttpHeaders.COOKIE, cookie);
        }
        return http.exchange(url, HttpMethod.GET, new HttpEntity<>(headers), byte[].class);
    }

    @Test
    void theAnswerIsTheSameWithAnyoneSCookieAndSetsNone() {
        String url = "/apps-run/" + store.all().get(0).hash() + "/index.html";

        ResponseEntity<byte[]> anonymous = get(url, null);
        ResponseEntity<byte[]> someone = get(url, "JSESSIONID=ABCDEF0123456789; SESSION=person-a");
        ResponseEntity<byte[]> another = get(url, "JSESSIONID=0000; SESSION=person-b; remember-me=x");

        for (ResponseEntity<byte[]> res : new ResponseEntity[] {anonymous, someone, another}) {
            assertThat(res.getStatusCode().value()).isEqualTo(200);
            assertThat(res.getHeaders().get(HttpHeaders.SET_COOKIE)).isNull();
            assertThat(res.getBody()).isEqualTo(anonymous.getBody());
            assertThat(res.getHeaders().getFirst("Content-Security-Policy")).isEqualTo(anonymous.getHeaders().getFirst("Content-Security-Policy"));
        }
    }

    @Test
    void anUnknownHashAnswersTheSameWithOrWithoutACookie() {
        String url = "/apps-run/" + "f".repeat(64) + "/index.html";

        ResponseEntity<byte[]> anonymous = get(url, null);
        ResponseEntity<byte[]> someone = get(url, "SESSION=person-a");

        assertThat(anonymous.getStatusCode()).isEqualTo(someone.getStatusCode());
        assertThat(someone.getHeaders().get(HttpHeaders.SET_COOKIE)).isNull();
    }
}
