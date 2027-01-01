package com.daquv.quvi.agent.tool;

import static com.daquv.quvi.agent.tool.CodeMappingReadHandler.dataOf;

import java.util.List;
import java.util.Set;

import com.daquv.quvi.agent.tool.dto.ReadTrainingArgs;
import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.controller.DecisionTrainingController;
import com.daquv.quvi.service.tool.AbstractToolHandler;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;

/**
 * ReadTraining 의 화면 view 하나 — Agent 화면의 Decision Training 판이 읽는 행을 화면과 같은 컨트롤러로, 대화의 Version 에서 그대로
 * 돌려준다. examples 는 agent 가 읽는 모양으로 다시 짠 것이라 화면이 그리는 칸을 다 싣지 않는다. Universe 는 컨트롤러가 부른 사람의 것으로 푼다.
 */
final class DecisionTrainingScreenView extends AbstractToolHandler<ToolState, ReadTrainingArgs> {

    static final String NODES = "nodes";
    static final String TRAINING_SET = "trainingSet";
    static final String EXAMPLE = "example";
    static final List<String> VIEWS = List.of(NODES, TRAINING_SET, EXAMPLE);

    // 화면의 Training Set 한 page 의 기본 — 화면의 요청이 page·size 를 싣지 않으면 컨트롤러가 이 값을 쓴다.
    static final int DEFAULT_SIZE = 50;

    private final String view;
    private final DecisionTrainingController training;

    DecisionTrainingScreenView(String view, DecisionTrainingController training) {
        super(ReadTrainingArgs.class);
        if (!VIEWS.contains(view)) {
            throw new IllegalArgumentException(view);
        }
        this.view = view;
        this.training = training;
    }

    @Override
    public boolean canHandle(String toolName) {
        return ToolName.READ_TRAINING.matches(toolName);
    }

    @Override
    public boolean concurrentSafe(String toolName) {
        return true;
    }

    @Override
    protected String handle(ToolState state, String toolName, ReadTrainingArgs args) {
        Set<QuviRole> held = QuviRole.expand(AuthContext.getCurrentRoles());
        if (held.stream().noneMatch(QuviRole.CURATION_READERS::contains)) {
            return ToolResponse.error(ToolResponse.NOT_AUTHORIZED, "Decision Training is read by the people who open "
                    + "the Agent screen (" + QuviRole.labelsOf(QuviRole.CURATION_READERS) + ").");
        }
        Long versionId = state.getVersionId();
        Integer offset = args.offset();
        try {
            return switch (view) {
                case NODES -> ReadToolResponse.read(view, offset, () -> dataOf(training.nodes()));
                case TRAINING_SET -> {
                    String node = node(args);
                    int page = args.page() == null ? 0 : args.page();
                    int size = args.size() == null ? DEFAULT_SIZE : args.size();
                    yield ReadToolResponse.read(view, offset, () -> dataOf(training.examples(null, node, versionId,
                            blankToNull(args.status()), blankToNull(args.answer()), blankToNull(args.workflowId()),
                            page, size)));
                }
                case EXAMPLE -> {
                    Long id = ReadToolResponse.require(view, "id", args.id());
                    yield ReadToolResponse.read(view, offset, () -> dataOf(training.example(id, null, versionId)));
                }
                default -> throw new IllegalStateException(view);
            };
        } catch (ReadToolResponse.Rejected r) {
            return r.response;
        }
    }

    // 화면은 Decision Node 의 판만 연다 — 다른 node 는 컨트롤러에 닿기 전에 고칠 값과 함께 거절한다.
    private String node(ReadTrainingArgs args) {
        ReadToolResponse.require(view, "node", blankToNull(args.node()));
        return DecisionToolArgs.nodeType(args.node()).name();
    }

    // 화면은 빈 거르기 칸을 주소에 싣지 않는다 — 빈 글을 거르기로 넘기면 아무것도 맞지 않는다.
    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
