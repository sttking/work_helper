package com.daquv.quvi.agent.tool;

import com.daquv.quvi.service.tool.ChangeEntry;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.CardSpeech;
import com.daquv.quvi.agent.tool.dto.CardValue;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData.Change;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData.Preview;
import com.daquv.quvi.agent.tool.dto.EditColumnArgs;
import com.daquv.quvi.agent.tool.dto.EditColumnData;
import com.daquv.quvi.dto.sl.SlColumnDto;
import com.daquv.quvi.entity.MaskFormat;
import com.daquv.quvi.entity.MaskLevel;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.service.sl.SemanticEncPreviewService;
import com.daquv.quvi.service.sl.SemanticLayerService;
import com.daquv.quvi.service.sl.EvalCaseImpactService;
import com.daquv.quvi.service.sql.mask.MaskFormatPreviewService;
import com.daquv.quvi.service.sql.mask.MaskPolicyName;
import com.daquv.quvi.service.sql.mask.MaskSamples;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * EditColumn 의 Masking·키 이름 쪽 — 첫 호출은 저장이 거절할 것을 같은 판정으로 미리 거절하고 카드만 세우며, 카드를 누른 사람의
 * 호출만 화면의 저장({@link SemanticLayerService#updateColumn})에 닿는다.
 */
final class ColumnMaskingEdit {

    private static final int PREVIEW_ROWS = 5;

    private final SemanticLayerService semanticLayerService;
    private final MaskFormatPreviewService maskFormatPreview;
    private final SemanticEncPreviewService encPreview;
    private final EvalCaseImpactService evalCaseImpactService;

    ColumnMaskingEdit(SemanticLayerService semanticLayerService, MaskFormatPreviewService maskFormatPreview,
                      SemanticEncPreviewService encPreview, EvalCaseImpactService evalCaseImpactService) {
        this.semanticLayerService = semanticLayerService;
        this.maskFormatPreview = maskFormatPreview;
        this.encPreview = encPreview;
        this.evalCaseImpactService = evalCaseImpactService;
    }

    /** 칸마다 지금 값과 누르면 될 값 — 저장의 null·빈 값 규약(null 은 그대로, 빈 값은 지움)으로 푼다. */
    private record Plan(MaskLevel level, String format, String samples, String policy, String encKey, String decKey) {
    }

    String handle(ToolState state, String toolName, EditColumnArgs args, SemanticColumn column,
                  String displayName, String description) {
        if (args.description() != null || args.additivity() != null || args.notation() != null
                || args.displayType() != null || args.newName() != null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "Masking and key-name fields go in a call of "
                    + "their own, without description, additivity, notation, displayType or newName — nothing was "
                    + "saved.");
        }
        SlColumnDto dto = new SlColumnDto();
        Plan before;
        Plan after;
        try {
            dto.setMaskLevel(level(args.maskLevel()));
            dto.setMaskFormat(format(args.maskFormat()));
            dto.setMaskSamples(samples(args.maskSamples()));
            dto.setMaskPolicy(MaskPolicyName.normalize(args.maskPolicy()));
            dto.setEncKey(args.encryptionKeyName());
            dto.setDecKey(args.decryptionKeyName());
            before = current(column);
            after = after(before, dto);
        } catch (IllegalArgumentException e) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, e.getMessage() + " Nothing was saved.");
        }
        List<Change> changes = changes(before, after);
        if (changes.isEmpty()) {
            return ToolResponse.error(ToolResponse.NO_OP_EDIT, "No change applied — " + displayName
                    + " already has these values (nothing was written). Current: " + shown(before));
        }
        dto.setName(column.getName());
        dto.setVisibility(column.getVisibility());
        dto.setType(column.getType());
        dto.setLabel(column.getLabel());
        dto.setColumn(column.getColumn());
        dto.setDescription(description);
        // 저장과 같은 판정을 먼저 — Hide from everyone 은 at-rest 키가 있어야 하고, Document Query 가 읽는 컬럼에는 Masking 도
        // 키 이름도 걸 수 없고, PROXY 가 아닌 DB Source 에는 키 이름을 새로 걸 수 없다. 누를 수 없는 카드를 세우지 않는다.
        try {
            semanticLayerService.rejectMaskingItWouldRefuse(column.getVersionId(), column.getColumnId(), dto);
        } catch (BusinessException e) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, e.getMessage() + " Nothing was saved.");
        }
        if (!state.confirms(args.confirm())) {
            List<Preview> previews = new ArrayList<>();
            Preview masking = maskingPreview(before, after);
            if (masking != null) previews.add(masking);
            Preview keys = keyPreview(column, before, after, args);
            if (keys != null) previews.add(keys);
            return ToolResponse.success(ConfirmRequiredData.forDefinition(displayName, changes, previews,
                    CardSpeech.of(Said.of("lead.masking", "target", displayName), effect(after)), state, toolName,
                    args));
        }
        semanticLayerService.updateColumn(column.getVersionId(), column.getColumnId(), dto, true);
        List<ChangeEntry> applied = changes.stream()
                .map(c -> ChangeEntry.edited(c.target(), c.from(), c.to())).toList();
        return ToolResponse.success(new EditColumnData("Column updated successfully", displayName, applied, List.of(),
                AffectedEvalCases.of(evalCaseImpactService, impact -> impact.ofColumn(column.getVersionId(),
                        column.getColumnId(), state.getUserId()))));
    }

    private static String level(String raw) {
        if (raw == null) return null;
        try {
            return MaskLevel.valueOf(raw.trim().toUpperCase(Locale.ROOT)).name();
        } catch (IllegalArgumentException e) {
            // MaskLevel.of 는 모르는 이름을 가장 센 단계로 읽는다 — 오타가 Hide from everyone 으로 저장되지 않게 여기서 막는다.
            throw new IllegalArgumentException("Unknown maskLevel `" + raw + "`; one of "
                    + Arrays.toString(MaskLevel.values()) + ".");
        }
    }

    private static String format(String raw) {
        if (raw == null) return null;
        if (raw.isBlank()) {
            throw new IllegalArgumentException("maskFormat cannot be empty; omit it to keep the current one, or pass "
                    + "maskLevel NONE to turn Masking off.");
        }
        return MaskFormat.parse(raw).token();
    }

    private static String samples(List<Map<String, String>> rows) {
        if (rows == null) return null;
        try {
            return MaskSamples.normalize(JsonMappers.DEFAULT.writeValueAsString(rows));
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("maskSamples could not be read.");
        }
    }

    private static Plan current(SemanticColumn column) {
        return new Plan(column.getMaskLevel(), column.getMaskFormat() == null ? null : column.getMaskFormat().token(),
                column.getMaskSamples(), column.getMaskPolicy(), column.getEncKey(), column.getDecKey());
    }

    // SemanticColumn 의 update* 가 하는 대로 — NONE 은 형식과 예시를 지우고, 꺼진 컬럼에는 예시가 남지 않는다.
    private static Plan after(Plan now, SlColumnDto dto) {
        MaskLevel level = dto.getMaskLevel() == null ? now.level() : MaskLevel.valueOf(dto.getMaskLevel());
        if (level == MaskLevel.NONE && (dto.getMaskFormat() != null || nonBlank(dto.getMaskSamples()))) {
            throw new IllegalArgumentException("maskFormat and maskSamples apply to a masked column; pass a maskLevel "
                    + "other than NONE with them.");
        }
        String format = level == MaskLevel.NONE ? null : dto.getMaskFormat() != null ? dto.getMaskFormat() : now.format();
        String samples = level == MaskLevel.NONE ? null
                : dto.getMaskSamples() != null ? blankToNull(dto.getMaskSamples()) : now.samples();
        String policy = dto.getMaskPolicy() != null ? blankToNull(dto.getMaskPolicy()) : now.policy();
        return new Plan(level, format, samples, policy, keyName(dto.getEncKey(), now.encKey()),
                keyName(dto.getDecKey(), now.decKey()));
    }

    private static List<Change> changes(Plan before, Plan after) {
        List<Change> out = new ArrayList<>();
        add(out, "maskLevel", CardValue.code("maskLevel", before.level()), CardValue.code("maskLevel", after.level()));
        add(out, "maskFormat", formatValue(before.format()), formatValue(after.format()));
        add(out, "maskSamples", samplesValue(before.samples()), samplesValue(after.samples()));
        add(out, "maskPolicy", CardValue.of(before.policy()), CardValue.of(after.policy()));
        add(out, "encryptionKeyName", CardValue.of(before.encKey()), CardValue.of(after.encKey()));
        add(out, "decryptionKeyName", CardValue.of(before.decKey()), CardValue.of(after.decKey()));
        return out;
    }

    private static void add(List<Change> out, String field, CardValue from, CardValue to) {
        if (!Objects.equals(from.raw(), to.raw())) out.add(Change.of(field, from, to));
    }

    private static CardValue formatValue(String token) {
        if (token == null) return CardValue.NONE;
        // 고치기 전의 값은 읽지 못하는 글일 수 있다 — 그때 화면은 전부 가림으로 읽지만 카드는 저장된 글을 그대로 보인다.
        try {
            return CardValue.coded(token, formatSaid(MaskFormat.parse(token)));
        } catch (IllegalArgumentException e) {
            return CardValue.of(token);
        }
    }

    private static Said formatSaid(MaskFormat format) {
        Map<String, Object> spec = format.spec();
        Object separators = spec.get("separators") == null ? null
                : CardValue.code("maskSeparators", spec.get("separators")).said();
        if (format.presetId() != null) {
            Said preset = CardValue.code("maskFormat", format.presetId()).said();
            return format.presetId().equals(format.token()) ? preset
                    : Said.of("value.maskFormat.preset", "preset", preset, "separators", separators);
        }
        if (spec.get("steps") instanceof List<?> steps) {
            List<Said> each = new ArrayList<>();
            for (Object o : steps) {
                Map<?, ?> step = (Map<?, ?>) o;
                each.add(Said.of("value.maskFormat.step", "n", each.size() + 1, "find", step.get("find"), "replace",
                        step.get("replace")));
            }
            return Said.of("value.maskFormat.regex", "steps", Said.list(each), "separators", separators);
        }
        return Said.of("value.maskFormat.position", "mode", CardValue.code("maskMode", spec.get("mode")).said(),
                "head", spec.get("head"), "tail", spec.get("tail"), "count", spec.get("count"),
                "separators", separators, "minLength", spec.get("minLength"), "whenShort",
                CardValue.code("maskWhenShort", spec.get("whenShort")).said(), "maskChar", spec.get("maskChar"));
    }

    private static CardValue samplesValue(String samples) {
        List<Map<String, String>> rows = sampleRows(samples);
        if (rows.isEmpty()) return CardValue.of(samples);
        List<Said> each = new ArrayList<>();
        for (Map<String, String> row : rows) {
            Object name = sampleName(row, each.size() + 1);
            String value = row.getOrDefault("value", "");
            String expected = row.getOrDefault("expected", "");
            each.add(expected.isBlank() ? Said.of("value.maskSample", "name", name, "value", value)
                    : Said.of("value.maskSampleExpected", "name", name, "value", value, "expected", expected));
        }
        return CardValue.coded(samples, Said.list(each));
    }

    private static Said sampleName(Map<String, String> row, int n) {
        String note = row.getOrDefault("note", "");
        return note.isBlank() ? Said.of("item.sampleAt", "n", n) : Said.data(note);
    }

    private static String shown(Plan p) {
        return "maskLevel " + p.level() + ", maskFormat " + p.format() + ", maskSamples " + p.samples()
                + ", maskPolicy " + p.policy() + ", encryptionKeyName " + p.encKey() + ", decryptionKeyName "
                + p.decKey() + ".";
    }

    private static Said effect(Plan after) {
        return Said.all(Said.of("effect.definitionOnBranch"),
                after.level().masksRecords() ? Said.of("effect.masking.records") : null);
    }

    // Masking Format 을 그 컬럼의 예시 값에 건다 — 화면의 미리보기와 같은 service 다. 단계만 바뀌어도 사람은 무엇이 남는지 본다.
    private Preview maskingPreview(Plan before, Plan after) {
        boolean masking = !Objects.equals(before.level(), after.level()) || !Objects.equals(before.format(), after.format())
                || !Objects.equals(before.samples(), after.samples());
        if (!masking || after.level() == MaskLevel.NONE || maskFormatPreview == null) {
            return null;
        }
        List<Map<String, String>> rows = sampleRows(after.samples());
        if (rows.isEmpty()) {
            return new Preview(Said.of("preview.masking.noSamples", "format",
                    formatSaid(MaskFormat.of(after.format()))).here(), List.of());
        }
        List<String> values = rows.stream().map(r -> r.getOrDefault("value", "")).toList();
        Map<String, Object> result = maskFormatPreview.preview(after.format() == null ? MaskFormat.FULL.token()
                : after.format(), values);
        List<?> results = result.get("results") instanceof List<?> l ? l : List.of();
        List<Change> out = new ArrayList<>();
        for (int i = 0; i < Math.min(rows.size(), results.size()); i++) {
            Map<String, String> row = rows.get(i);
            String masked = results.get(i) instanceof Map<?, ?> m ? String.valueOf(m.get("text")) : null;
            String expected = row.getOrDefault("expected", "");
            Said name = sampleName(row, i + 1);
            out.add(Change.named(expected.isBlank() ? name : expected.equals(masked)
                    ? Said.of("item.sampleAsExpected", "name", name)
                    : Said.of("item.sampleNotExpected", "name", name, "expected", expected), values.get(i), masked));
        }
        return new Preview(Said.of("preview.masking", "format", formatSaid(MaskFormat.of(after.format()))).here(), out);
    }

    private static List<Map<String, String>> sampleRows(String samples) {
        if (samples == null || samples.isBlank()) return List.of();
        try {
            return JsonMappers.DEFAULT.readValue(samples, new TypeReference<List<Map<String, String>>>() {});
        } catch (JsonProcessingException e) {
            return List.of();
        }
    }

    // 키 이름을 바꾸면 그 이름이 Gold SQL 에 어떻게 걸리는지 — 저장하지 않은 이름으로 감싸 본다.
    private Preview keyPreview(SemanticColumn column, Plan before, Plan after, EditColumnArgs args) {
        if (encPreview == null || (Objects.equals(before.encKey(), after.encKey())
                && Objects.equals(before.decKey(), after.decKey()))) {
            return null;
        }
        Map<String, Object> result;
        try {
            result = encPreview.previewWithKeyNames(column.getVersionId(), column.getTableId(),
                    new SemanticEncPreviewService.KeyNames(column.getColumnId(), args.encryptionKeyName(),
                            args.decryptionKeyName()));
        } catch (RuntimeException e) {
            return new Preview(Said.of("preview.encryption.failed", "reason",
                    AccessRulesEdit.reason(e.getMessage())).here(), List.of());
        }
        if (!Boolean.TRUE.equals(result.get("proxy"))) {
            return new Preview(Said.of("preview.encryption.notGateway").here(), List.of());
        }
        List<?> cases = result.get("cases") instanceof List<?> l ? l : List.of();
        List<Change> rows = new ArrayList<>();
        for (Object o : cases) {
            if (!(o instanceof Map<?, ?> c) || rows.size() >= PREVIEW_ROWS) continue;
            boolean decrypts = c.get("decryptColumns") instanceof List<?> d && !d.isEmpty();
            if (!Boolean.TRUE.equals(c.get("applied")) && !Boolean.TRUE.equals(c.get("rejected")) && !decrypts) {
                continue;
            }
            CardValue to = Boolean.TRUE.equals(c.get("rejected"))
                    ? CardValue.word("value.previewRejected", "reason", AccessRulesEdit.reason(c.get("rejection")))
                    : CardValue.of(String.valueOf(c.get("wrappedSql")));
            rows.add(Change.named(caseName(c.get("evalCaseId")), String.valueOf(c.get("originalSql")), to));
        }
        return new Preview(Said.all(Said.of("preview.encryption", "matched", result.get("matchedCount"), "wrapped",
                        result.get("appliedCount"), "rejected", result.get("rejectedCount")),
                rows.isEmpty() ? null : Said.of("preview.upTo", "n", PREVIEW_ROWS)).here(), rows);
    }

    static Said caseName(Object testNo) {
        return testNo == null ? Said.of("item.theSql") : Said.data("Eval Case #" + testNo);
    }

    private static String keyName(String requested, String saved) {
        if (requested == null) return saved;
        return requested.isBlank() ? null : requested.strip();
    }

    private static boolean nonBlank(String s) {
        return s != null && !s.isBlank();
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }
}
