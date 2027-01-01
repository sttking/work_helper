package com.daquv.quviagent.runtime.tool;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;

import com.daquv.quviagent.runtime.tool.canvas.LookAtCanvasTool;
import com.daquv.quviagent.runtime.tool.canvas.OpenInCanvasTool;
import com.daquv.quviagent.session.AskInOrderTool;
import com.daquv.quviagent.trigger.AppRefreshTriggers;
import com.daquv.quviagent.trigger.TriggerTools;

/**
 * 이 agent 가 주는 skill — 이 agent 자신의 도구(작업 공간·Canvas)를 쓰는 절차와, 끝난 턴·일정에 걸린 Conversation Trigger 가 그 주인의
 * 대화에서 돌리는 일이다. 붙은 서버의 도구를 쓰는 절차는 그 서버가 MCP 로 낸다({@code skills/list}). 이름·적용 조건만 목록에 서고
 * 본문은 모델이 {@code Skill} 로 부를 때 실린다.
 *
 * <p>함정: 이름은 저장된 Conversation Trigger 가 skill 을 가리키는 열쇠라 바꾸면 그 트리거가 skill 을 잃는다.
 */
public final class ProductSkills {

    /**
     * @param when     이 문장만으로 로드 여부가 정해진다
     * @param requires 본문이 부르는 이 앱의 내장 도구 — MCP 서버의 도구는 적지 않는다(서버는 마음대로 바뀐다). 하나라도 이 턴에 붙지 않았으면 목록에 올리지 않는다(없는 도구로 이끄는 절차가 된다)
     */
    public record Skill(String name, String when, List<String> requires, String body) {

        public boolean usableWith(Set<String> attached) {
            return attached.containsAll(requires);
        }
    }

    public static final List<Skill> ALL = List.of(
            new Skill("Canvas Reports",
                    "When the user asks to make or fix a report, chart, dashboard, graph or screen to look at — draw it "
                            + "in HTML/CSS/JS over Data Endpoint rows, open it in the Canvas or give it as a file",
                    List.of(BashTool.NAME, WriteFileTool.NAME, OpenInCanvasTool.NAME, LookAtCanvasTool.NAME),
                    resource("/skills/canvas_reports.md")),
            new Skill("Tool Screens",
                    "When the user asks how the result of an MCP tool should look from now on — show it as cards, a list, "
                            + "a board or a calendar, change what such a screen shows, remove it or go back to an earlier "
                            + "one — make the page, preview it and attach it to the tool for everyone",
                    List.of(BashTool.NAME, SaveToolResultTool.NAME),
                    resource("/skills/tool_screens.md")),
            new Skill("Disputed Answer",
                    "When the person says an answer they received is wrong or doubts it, and saying it again differently "
                            + "would not settle it — find out why in this conversation, correct what is only this "
                            + "question's, and put a shared definition that would have to change to its owners",
                    List.of(AskInOrderTool.NAME),
                    resource("/skills/disputed_answer.md")),
            new Skill("Prospector",
                    "When a finished conversation turn is to be read for Suggestions to the operators — an Eval Case, a "
                            + "Semantic Layer definition or a context instruction the turn shows is missing or wrong — "
                            + "typically when a Conversation Trigger on finished turns opened this conversation. It leaves "
                            + "Suggestions only and changes nothing",
                    List.of(TriggerTools.READ_TURNS),
                    resource("/skills/prospector.md")),
            new Skill("Analysis Intent",
                    "When a finished question is to be judged for whether it asks for an analysis (interpreting the "
                            + "result) or only for values, and that judgement recorded on its turn — typically when a "
                            + "Conversation Trigger on finished turns opened this conversation",
                    List.of(TriggerTools.READ_TURNS, TriggerTools.RECORD_TURN_JUDGEMENT),
                    resource("/skills/analysis_intent.md")),
            new Skill("Starter Harvest",
                    "When Starter Question candidates are to be harvested from this Universe's recent chat turns — "
                            + "rating sentences, rewriting follow-ups, checking repeats, verifying each by asking it and "
                            + "putting what answers to a person — or one turn's sentence rated for it; typically when the "
                            + "harvest Operator's scheduled Conversation Trigger opened this conversation",
                    List.of(TriggerTools.READ_TURNS, TriggerTools.RECORD_TURN_JUDGEMENT),
                    resource("/skills/starter_harvest.md")),
            new Skill("Document Indexer",
                    "When the name and description that Documents are found by are to be written for the Document "
                            + "Queries this person is the Operator of — Documents not written yet, failed or drifted; "
                            + "typically when an hourly Conversation Trigger opened this conversation",
                    List.of(TriggerTools.LIST_TRIGGERS),
                    resource("/skills/document_indexer.md")),
            new Skill("Utterance Rewrite",
                    "When one utterance of a conversation, typically a follow-up, is to be rewritten as a question that "
                            + "stands alone without that conversation, from the turns before it only, and checked for "
                            + "conditions the conversation does not support — as a proposal a person approves",
                    List.of(TriggerTools.READ_TURNS),
                    resource("/skills/utterance_rewrite.md")),
            new Skill(AppRefreshTriggers.SKILL,
                    "When an app's Data Endpoints are to be refreshed for its owner, as a report's auto refresh did — "
                            + "each run again and its result kept, nothing else changed; typically when a scheduled "
                            + "Conversation Trigger made by moving a report opened this conversation",
                    // 본문이 부르는 것은 데이터 표면의 도구다 — 이 앱의 것으로는 트리거가 선 턴이라는 표시만 건다(Document Indexer 처럼).
                    List.of(TriggerTools.LIST_TRIGGERS),
                    resource("/skills/app_refresh.md")));

    private ProductSkills() {
    }

    private static String resource(String path) {
        try (InputStream in = ProductSkills.class.getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException("resource not found: " + path);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).strip();
        } catch (IOException e) {
            throw new IllegalStateException("cannot read " + path, e);
        }
    }
}
