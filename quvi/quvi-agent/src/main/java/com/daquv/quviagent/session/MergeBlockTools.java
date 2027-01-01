package com.daquv.quviagent.session;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

import com.daquv.quviagent.adapter.SessionTools;
import com.daquv.quviagent.adapter.ToolChoice;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.runtime.tool.ToolHandler;
import com.daquv.quviagent.store.SessionMergeBlocks;

/** 사람이 연 모든 대화의 턴에 {@code EditMergeBlock} 을 낸다 — 다른 {@link SessionService.SessionToolset} 의 것에 더한다. */
final class MergeBlockTools implements SessionService.SessionToolset {

    private static final String WHILE_ON = "The merge block is on in this conversation: merging a pull request and "
            + "writing to a default branch through gh or git are refused. Open the pull request and leave the merge to "
            + "the person, or to a tool that merges on the person's answer to its card; look for no other way to merge.";

    private final SessionService.SessionToolset others;
    private final SessionMergeBlocks blocks;
    private final SessionService sessions;

    MergeBlockTools(SessionService.SessionToolset others, SessionMergeBlocks blocks, SessionService sessions) {
        this.others = others;
        this.blocks = blocks;
        this.sessions = sessions;
    }

    @Override
    public SessionTools.Offer offer(String sessionId, String person, ZoneId zone) {
        SessionTools.Offer rest = others.offer(sessionId, person, zone);
        if (person == null) {
            return rest;
        }
        return new SessionTools.Offer() {
            @Override
            public List<ToolDefinition> definitions() {
                List<ToolDefinition> all = new ArrayList<>(rest == null ? List.of() : rest.definitions());
                all.add(EditMergeBlockTool.definition());
                return all;
            }

            @Override
            public List<ToolHandler> handlers(Supplier<Set<String>> offered, ToolGate gate) {
                List<ToolHandler> all = new ArrayList<>(rest == null ? List.of() : rest.handlers(offered, gate));
                all.add(new EditMergeBlockTool(blocks, sessions, gate, sessionId, person));
                return all;
            }

            @Override
            public String instructions() {
                String theirs = rest == null ? "" : rest.instructions();
                if (!blocks.isOn(sessionId)) {
                    return theirs;
                }
                return theirs.isBlank() ? WHILE_ON : theirs + "\n\n" + WHILE_ON;
            }

            @Override
            public String preamble() {
                return rest == null ? "" : rest.preamble();
            }
        };
    }

    @Override
    public ToolChoice toolsOnly(String sessionId) {
        return others.toolsOnly(sessionId);
    }
}
