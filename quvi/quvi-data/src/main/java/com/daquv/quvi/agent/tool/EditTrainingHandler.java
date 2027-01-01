package com.daquv.quvi.agent.tool;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import com.daquv.quvi.service.tool.AbstractToolHandler;
import com.daquv.quvi.service.tool.ToolHandler;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.EditTrainingArgs;
import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.util.Strings;
import com.fasterxml.jackson.core.type.TypeReference;

/**
 * EditTraining — Decision Training 화면의 쓰기 하나. op 마다 그 op 의 부품이 쓰거나 카드를 세운다. 다른 종류의 training 은 op 로
 * 더한다. 도구는 Universe 의 행을 바꾸는 운영 일을 하는 사람 모두에게 실리고, Version 에 쓰는 op 는 여기서 Semantic Layer Editor
 * 를 잰다 — 접기 전 도구마다 다르던 역할이다.
 */
public class EditTrainingHandler extends AbstractToolHandler<ToolState, EditTrainingArgs> {

    public static final String SAMPLE_EXAMPLES = "sampleExamples";
    public static final String EDIT_EXAMPLES = "editExamples";
    public static final String PICK_ANSWERS = "pickAnswers";
    private static final List<String> OPS = List.of(SAMPLE_EXAMPLES, EDIT_EXAMPLES, PICK_ANSWERS);
    private static final Map<String, Set<String>> TAKES = Map.of(
            SAMPLE_EXAMPLES, Set.of("node", "perChoice"),
            EDIT_EXAMPLES, Set.of("node", "ids", "filter", "expectedCount", "status", "memo"),
            PICK_ANSWERS, Set.of("node", "turn", "items"));

    /** 사람이 카드를 눌러야 쓰는 op — 나머지는 카드 없이 바로 쓰므로 카드의 [적용] 으로 오면 거절한다. */
    public static final Set<String> CARD_OPS = Set.of(PICK_ANSWERS);

    /**
     * Version 의 값(Training Example)을 쓰는 op — 대화의 Branch 에 쓰고, Editor 만 부른다(DN-I16).
     */
    public static final Set<String> VERSION_OPS = Set.of(SAMPLE_EXAMPLES, EDIT_EXAMPLES, PICK_ANSWERS);

    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {};

    private final Map<String, ToolHandler<ToolState>> parts;

    /** @param parts op → 그 op 를 하는 부품. 없는 op 는 이 서버에서 하지 못한다고 답한다 */
    public EditTrainingHandler(Map<String, ToolHandler<ToolState>> parts) {
        super(EditTrainingArgs.class);
        this.parts = Map.copyOf(parts);
    }

    @Override
    public boolean canHandle(String toolName) {
        return ToolName.EDIT_TRAINING.matches(toolName);
    }

    @Override
    protected String handle(ToolState state, String toolName, EditTrainingArgs args) throws Exception {
        String given = Strings.stripToNull(args.op());
        if (given == null) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "op is required: one of " + OPS);
        }
        String op = OPS.stream().filter(o -> o.equalsIgnoreCase(given)).findFirst().orElse(null);
        if (op == null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "op `" + given + "` is not one of " + OPS);
        }
        Map<String, Object> fields = new LinkedHashMap<>(JsonMappers.DEFAULT.convertValue(args, MAP));
        fields.put("op", op);
        String untaken = untaken(op, fields);
        if (untaken != null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, untaken);
        }
        if (state.isConfirmCardApply() && !CARD_OPS.contains(op)) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "op " + op + " is not applied with a card; it "
                    + "is done in a call without one.");
        }
        if (VERSION_OPS.contains(op)) {
            if (!QuviRole.expand(AuthContext.getCurrentRoles()).contains(QuviRole.SL_EDITOR)) {
                return ToolResponse.error(ToolResponse.NOT_AUTHORIZED, "op " + op + " writes this Version's Decision "
                        + "Training and takes a Semantic Layer role (Editor or above), as Semantic Layer definitions "
                        + "do — nothing was changed.");
            }
            // 이름만으로는 Branch 에 쓰는지 갈리지 않아 dispatcher 대신 여기서 Branch 를 요구하고 연다(BranchWriteTools.HANDLER_GATED).
            // 카드가 싣는 versionId 가 그 Branch 이도록 부품이 versionId 를 읽기 전에 연다.
            String required = EditContextHandler.branchForWrite(state);
            if (required != null) {
                return required;
            }
        }
        ToolHandler<ToolState> part = parts.get(op);
        if (part == null) {
            return ToolResponse.error(ToolResponse.TOOL_NOT_AVAILABLE, "op " + op + " cannot be done on this server: "
                    + "Decision Training is written only through the agent's operator tools, and the Agent screen's Decision Training "
                    + "only reads.");
        }
        return part.execute(state, toolName, fields);
    }

    /** @return op 가 받지 않는 인자를 준 호출의 거절 사유, 없으면 null. 카드만 싣는 confirm 은 대조하지 않는다 */
    private static String untaken(String op, Map<String, Object> fields) {
        Set<String> taken = TAKES.get(op);
        Set<String> extra = new TreeSet<>();
        fields.forEach((field, value) -> {
            if (value != null && !"op".equals(field) && !"confirm".equals(field) && !taken.contains(field)) {
                extra.add(field);
            }
        });
        return extra.isEmpty() ? null : "op " + op + " does not take " + extra + "; it takes " + new TreeSet<>(taken);
    }
}
