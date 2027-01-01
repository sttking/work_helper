package com.daquv.quviagent.toolscreen;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * boundary — what is taken as a Tool Screen is one self-contained HTML text of up to 1 MB: a page that loads a script, style,
 * image or font from outside, one that calls a tool, and a file that is not HTML are refused with what to fix.
 *
 * Rule: TSC-I6
 */
class ToolScreenHtmlTest {

    private static String taken(String html) {
        return ToolScreens.html(html.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void aSelfContainedPageIsTakenAsItIs() {
        String page = "<!-- orders -->\n<!DOCTYPE html><html><head><style>b{color:var(--text-primary)}</style></head>"
                + "<body><a href=\"https://erp.example/orders\">주문</a><img src=\"data:image/png;base64,AA==\">"
                + "<script>addEventListener('message', draw)</script></body></html>";

        assertThat(taken(page)).isEqualTo(page);
        assertThat(taken("\uFEFF<div>a fragment</div>")).isEqualTo("<div>a fragment</div>");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "<html><script src=\"https://cdn.example/x.js\"></script></html>",
            "<html><link rel=\"stylesheet\" href=\"//cdn.example/x.css\"></html>",
            "<html><img src=\"http://img.example/x.png\"></html>",
            "<html><style>@font-face{src:url(https://font.example/x.woff2)}</style></html>",
            "<html><script>fetch('https://api.example/x')</script></html>"})
    void aPageThatLoadsFromOutsideIsRefusedWithTheReference(String page) {
        assertThatThrownBy(() -> taken(page)).isInstanceOf(ToolScreens.Refused.class)
                .hasMessageContaining("loads nothing from outside").hasMessageContaining(".example");
    }

    @Test
    void aPageThatCallsAToolIsRefused() {
        assertThatThrownBy(() -> taken("<html><script>parent.postMessage({method:'tools/call',params:{name}},'*')</script></html>"))
                .isInstanceOf(ToolScreens.Refused.class).hasMessageContaining("calls no tool");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "orders: 3", "{\"orders\":[]}", "<?xml version=\"1.0\"?><a/>", "<svg xmlns=\"x\"></svg>", "<html>\0</html>"})
    void whatIsNotHtmlIsRefused(String file) {
        assertThatThrownBy(() -> taken(file)).isInstanceOf(ToolScreens.Refused.class).hasMessageContaining("not HTML");
    }

    @Test
    void aPageOverOneMegabyteOrNotInUtf8IsRefused() {
        assertThat(taken("<p>" + "a".repeat(ToolScreens.HTML_MAX_BYTES - 3))).hasSize(ToolScreens.HTML_MAX_BYTES);
        assertThatThrownBy(() -> taken("<p>" + "a".repeat(ToolScreens.HTML_MAX_BYTES - 2)))
                .isInstanceOf(ToolScreens.Refused.class).hasMessageContaining("1 MB");
        assertThatThrownBy(() -> ToolScreens.html(new byte[] {'<', 'p', '>', (byte) 0xB0, (byte) 0xA1}))
                .isInstanceOf(ToolScreens.Refused.class).hasMessageContaining("UTF-8");
    }
}
