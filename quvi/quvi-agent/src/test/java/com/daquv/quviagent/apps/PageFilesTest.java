package com.daquv.quviagent.apps;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import com.daquv.quviagent.account.Account;
import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Purpose: a page is offered in the formats the data server leaves open to the person, and as a PDF, which the page draws itself,
 * also where there is no such server; its refusals reach the person as they are; and nothing but the tools that make a file of what
 * they are given can be called this way.
 *
 * Rule: QAP-C9, QAP-C44
 */
class PageFilesTest {

    private static final Map<String, Object> DECK = Map.of("deck", Map.of("slides", List.of()));

    private final AppToolCalls calls = mock(AppToolCalls.class);
    private final AppStore store = mock(AppStore.class);
    private final Accounts accounts = mock(Accounts.class);

    private PageFiles files() {
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        beans.addBean("calls", calls);
        return new PageFiles(beans.getBeanProvider(AppToolCalls.class), store, accounts);
    }

    private void serverSays(AppToolCalls.Outcome said) {
        when(calls.call("ann", null, "quvi-data", PageFiles.FORMATS, Map.of())).thenReturn(said);
    }

    @Test
    void theFormatsAreTheOnesTheDataServerLeavesOpen() {
        ObjectNode body = JsonMappers.DEFAULT.createObjectNode().put("success", true);
        body.putObject("data").putArray("formats").add("pdf").add("html");
        serverSays(new AppToolCalls.Outcome.Done("", body));
        assertThat(files().formats("ann")).containsExactly("pdf", "html");

        serverSays(new AppToolCalls.Outcome.Done(body.toString(), null));
        assertThat(files().formats("ann")).as("the same as words").containsExactly("pdf", "html");
    }

    @Test
    void withoutADataServerThePageStillDrawsAPdfAndAnUnreadableSettingOpensNothing() {
        serverSays(new AppToolCalls.Outcome.NotFound("no such server"));
        assertThat(files().formats("ann")).containsExactly("pdf");

        serverSays(new AppToolCalls.Outcome.Unreachable("no answer"));
        assertThat(files().formats("ann")).isEmpty();
    }

    @Test
    void whoHasNotConnectedTheDataServerIsOfferedTheFormatsAndToldToConnect() {
        AppToolCalls.Outcome consent = new AppToolCalls.Outcome.ActionRequired("connect it");
        when(calls.call(any(), any(), any(), any(), any())).thenReturn(consent);
        assertThat(files().formats("ann")).containsExactly("pptx", "pdf", "html");
        assertThat(files().call("ann", null, PageFiles.PPTX, DECK)).isSameAs(consent);
    }

    @Test
    void theHtmlOfAnAppIsItsOwnPagesInOneWithWhatItRead() {
        Account ann = mock(Account.class);
        AppStore.View view = mock(AppStore.View.class);
        when(view.bundleHash()).thenReturn("h1");
        when(accounts.usable("ann")).thenReturn(Optional.of(ann));
        when(store.liveApp("monthly")).thenReturn(Optional.of(view));
        when(store.readableBy(view, ann)).thenReturn(true);
        when(store.bundleFiles("h1")).thenReturn(Optional.of(Map.of("index.html",
                "<html><head><script src=\"app.js\"></script></head><body></body></html>", "app.js", "drawAll()")));
        when(calls.call(any(), any(), any(), any(), any())).thenReturn(new AppToolCalls.Outcome.Done("", null));
        Map<String, Object> read = Map.of("title", "Monthly", "answers",
                List.of(Map.of("name", "ReadDataEndpoint", "arguments", Map.of("endpointId", "ep-1"), "result", Map.of("a", "</script>"))));

        files().call("ann", "monthly", PageFiles.HTML, read);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> sent = ArgumentCaptor.forClass(Map.class);
        verify(calls).call(eq("ann"), eq("monthly"), eq("quvi-data"), eq(PageFiles.HTML), sent.capture());
        assertThat(sent.getValue()).containsOnlyKeys("title", "html");
        String page = (String) sent.getValue().get("html");
        assertThat(page).contains("drawAll()").doesNotContain("src=\"app.js\"").contains("\\u003c/script>");
        assertThat(page.indexOf("ep-1")).as("the answers stand before the page's own script").isLessThan(page.indexOf("drawAll()"));

        when(store.readableBy(view, ann)).thenReturn(false);
        assertThat(files().call("ann", "monthly", PageFiles.HTML, read)).isInstanceOf(AppToolCalls.Outcome.Refused.class);
    }

    @Test
    void noOtherToolIsReached() {
        assertThat(files().call("ann", null, "ExecuteSql", Map.of())).isInstanceOf(AppToolCalls.Outcome.NotFound.class);
        verify(calls, never()).call(any(), any(), any(), any(), any());
    }
}
