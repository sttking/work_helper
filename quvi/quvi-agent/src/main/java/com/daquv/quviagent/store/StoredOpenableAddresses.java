package com.daquv.quviagent.store;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.relay.OpenableAddresses;
import com.daquv.quviagent.relay.WebAddress;
import com.daquv.quviagent.runtime.tool.FetchWebTool;
import com.daquv.quviagent.runtime.tool.SearchWebTool;

/**
 * 대화의 기록에서 안다 — 따로 적어 두지 않아 대화를 지우면 함께 사라진다. 무엇이 사람의 말인지는 {@link PersonsWords} 가 가린다.
 */
@Component
class StoredOpenableAddresses implements OpenableAddresses {

    private static final String TOOL_CALL = "toolCall";
    private static final String CONFIRMATION = "confirmation";
    private static final String QUESTION = "question";
    // Claude Code 자신의 검색은 자기 이름으로 기록에 남는다.
    private static final Set<String> SEARCHES = Set.of(SearchWebTool.NAME, "WebSearch");
    private static final Set<String> APPROVED = Set.of("approved", "done");

    private final PersonsWords words;
    private final QuringNodeRepository nodes;
    private final QuringTexts texts;

    StoredOpenableAddresses(PersonsWords words, QuringNodeRepository nodes, QuringTextStoreRepository texts) {
        this.words = words;
        this.nodes = nodes;
        this.texts = new QuringTexts(texts);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean opens(String sessionId, String url) {
        if (sessionId == null) {
            return false;
        }
        String key = WebAddress.key(url);
        String site = WebAddress.site(url);
        return written(sessionId, key) && !asked(sessionId, key) || site != null && (approved(sessionId, site) || searched(sessionId, key, site));
    }

    private boolean written(String sessionId, String key) {
        return words.in(sessionId).stream().anyMatch(said -> WebAddress.writtenIn(said).contains(key));
    }

    // 카드에서 고른 답은 모델이 쓴 선택지의 글인데 사람의 말로 남는다.
    private boolean asked(String sessionId, String key) {
        return bodies(sessionId, QUESTION).stream().map(body -> MessageJson.read(body, Entry.Question.class))
                .map(q -> MessageJson.write(Arrays.asList(q.prompt(), q.options(), q.questions())))
                .anyMatch(words -> WebAddress.writtenIn(words).contains(key));
    }

    private boolean approved(String sessionId, String site) {
        List<String> lines = WebAddress.siteLines(site);
        return bodies(sessionId, CONFIRMATION).stream().map(body -> MessageJson.read(body, Entry.Confirmation.class))
                .anyMatch(card -> FetchWebTool.NAME.equals(card.tool()) && APPROVED.contains(card.state())
                        && card.summary().stream().anyMatch(lines::contains));
    }

    // 결과는 모델이 쓴 검색어를 되돌려 적기도 한다 — 검색어에 그 사이트가 있으면 결과에 있다는 것이 검색이 찾았다는 뜻이 아니다.
    private boolean searched(String sessionId, String key, String site) {
        return bodies(sessionId, TOOL_CALL).stream().map(body -> MessageJson.read(body, Entry.ToolCall.class))
                .anyMatch(call -> SEARCHES.contains(call.name())
                        && !String.valueOf(call.arguments()).toLowerCase(Locale.ROOT).contains(site)
                        && WebAddress.writtenIn(call.result()).contains(key));
    }

    private List<String> bodies(String sessionId, String kind) {
        List<String> ids = nodes.findOfSession(sessionId, List.of(kind)).stream().map(QuringNode::getNodeId).toList();
        return List.copyOf(texts.readMany(QuringTexts.NODE, ids, QuringTexts.BODY).values());
    }
}
