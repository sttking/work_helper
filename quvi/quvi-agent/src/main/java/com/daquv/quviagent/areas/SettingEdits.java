package com.daquv.quviagent.areas;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;

import com.daquv.quviagent.relay.CardEdits;
import com.daquv.quviagent.relay.CardValue;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.support.Pictures;

/**
 * 설정 카드에서 사람이 바꾸는 값 — 그림 칸과, 카드의 변경 목록에 제 이름으로 선 글·수·참거짓 칸. 바꾼 값은 영역의 {@link SettingArea#plan}
 * 으로 다시 검사한다.
 *
 * <p>불변식: 비밀 칸은 여기 없고, 비밀처럼 생긴 값도 받지 않는다 — 받은 값은 에이전트에게 돌아간다.
 */
final class SettingEdits implements CardEdits {

    private static final int MAX_NAME = 120;
    // 결정 요청의 content 가 받는 만큼이다 — 넘는 글은 사람이 고쳐도 보낼 수 없다.
    private static final int MAX_FIELDS = 16;
    private static final int MAX_STRING = 2000;

    private final SettingArea area;
    private final String person;
    private final SettingEdit asked;
    private final Map<String, SettingField> fields = new LinkedHashMap<>();
    /** 카드의 글자로 고칠 수 있는 칸. */
    private final Map<String, SettingField> typed = new LinkedHashMap<>();
    private SettingPlan shown;
    /** 바꾼 값이 카드에 없던 결과를 낳아 사람에게 되물은 것 — 같은 값으로 다시 누르면 받는다. */
    private Map<String, Object> told;
    /** 칸 → 지금 올려 둔 그림의 이름. */
    private final Map<String, String> chosen = new HashMap<>();
    private final Map<String, byte[]> uploaded = new HashMap<>();
    private int count;

    SettingEdits(SettingArea area, String person, SettingEdit asked) {
        this.area = area;
        this.person = person;
        this.asked = asked;
        area.fields().stream().filter(f -> f.picture() && asked.values().containsKey(f.name()))
                .forEach(f -> fields.put(f.name(), f));
    }

    /**
     * @param plan 카드가 보이는 것
     * @return 고칠 수 있는 항목에 입력칸의 틀을 단 변경 목록
     */
    synchronized List<ConfirmCard.Change> editable(SettingPlan plan) {
        shown = plan;
        // 함께 선 화면은 처음 값으로 그린 것이라, 값만 바꾸면 본 것과 다른 것이 쓰인다.
        if (plan.preview() != null) {
            return plan.changes();
        }
        Map<String, SettingField> declared = new HashMap<>();
        area.fields().forEach(f -> declared.put(f.name(), f));
        return plan.changes().stream().map(change -> {
            SettingField field = declared.get(change.target());
            if (field == null || change.picture() != null || typed.containsKey(field.name())
                    || fields.size() + typed.size() >= MAX_FIELDS) {
                return change;
            }
            Object value = asked.value(field.name());
            if (field.secret() || !fits(field, value)) {
                return change;
            }
            typed.put(field.name(), field);
            return change.withEdit(input(field, value, change.shown().name()));
        }).toList();
    }

    boolean isEmpty() {
        return fields.isEmpty() && typed.isEmpty();
    }

    private static Map<String, Object> input(SettingField field, Object value, String name) {
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("title", name);
        input.put("type", field.type());
        if (!field.values().isEmpty()) {
            input.put("enum", field.values());
            input.put("enumNames", field.values().stream().map(v -> CardValue.code(field.name(), v).said()).toList());
        }
        if ("string".equals(field.type())) {
            input.put("maxLength", MAX_STRING);
        }
        input.put("default", value);
        return input;
    }

    private static boolean fits(SettingField field, Object value) {
        return switch (field.type()) {
            case "string" -> value instanceof String s && s.length() <= MAX_STRING
                    && (field.values().isEmpty() || field.values().contains(s));
            case "boolean" -> value instanceof Boolean;
            case "integer" -> value instanceof Integer || value instanceof Long;
            case "number" -> value instanceof Number;
            default -> false;
        };
    }

    @Override
    public boolean mustFill() {
        return fields.keySet().stream().anyMatch(name -> SettingEdit.isUploadMarker(asked.value(name)));
    }

    @Override
    public synchronized String put(String field, String fileName, byte[] bytes) {
        if (!fields.containsKey(field)) {
            throw new Refused(Refused.VALUE, "'" + field + "' takes no picture on this card");
        }
        if (!Pictures.fits(bytes)) {
            throw new Refused(Refused.PICTURE_SIZE, "the image must be between 1 byte and "
                    + Pictures.MAX_BYTES / 1024 + " KB");
        }
        if (Pictures.type(bytes).isEmpty()) {
            throw new Refused(Refused.PICTURE_TYPE, "the image must be PNG, JPEG, WebP, SVG or ICO");
        }
        // 대화의 파일 이름과 겹치지 않아야 한다 — 겹치면 사람이 본 그림과 다른 파일이 쓰인다. 번호는 앞서 올린 것과도 가른다.
        String name = shown(fileName) + " (uploaded on the card, " + ++count + ")";
        String before = chosen.put(field, name);
        uploaded.put(name, bytes);
        try {
            area.plan(person, merged(Map.of(field, name)));
        } catch (SettingRefusal e) {
            uploaded.remove(name);
            if (before == null) {
                chosen.remove(field);
            } else {
                chosen.put(field, before);
            }
            throw new Refused(Refused.VALUE, e.getMessage());
        }
        uploaded.remove(before);
        return name;
    }

    @Override
    public Optional<Picture> proposed(String field) {
        Object file = asked.value(field);
        if (!fields.containsKey(field) || asked.files() == null || !(file instanceof String name) || name.isBlank()) {
            return Optional.empty();
        }
        byte[] bytes = asked.files().read(name.strip(), Pictures.MAX_BYTES);
        return Pictures.type(bytes).map(type -> new Picture(bytes, Pictures.mediaType(type)));
    }

    @Override
    public synchronized List<ConfirmCard.Change> check(Map<String, Object> given) {
        if (given.isEmpty() && !mustFill()) {
            return List.of();
        }
        for (Map.Entry<String, Object> e : given.entrySet()) {
            SettingField field = typed.get(e.getKey());
            if (field != null) {
                if (!fits(field, e.getValue())) {
                    throw new Refused(Refused.VALUE, "'" + field.name() + "' does not take this value");
                }
                if (SecretValues.firstSecretLooking(field.name(), e.getValue()) != null) {
                    throw new Refused(Refused.VALUE, "the value of '" + field.name() + "' looks like a secret, and what is "
                            + "typed here is given to the assistant");
                }
            } else if (!e.getValue().equals(chosen.get(e.getKey()))) {
                throw new Refused(Refused.VALUE, "'" + e.getKey() + "' is not what was last put on this card");
            }
        }
        SettingEdit edit = merged(given);
        if (fields.keySet().stream().anyMatch(name -> SettingEdit.isUploadMarker(edit.value(name)))) {
            throw new Refused(Refused.PICTURE_MISSING, "a picture is still to be chosen on this card");
        }
        try {
            SettingPlan next = area.plan(person, edit);
            if (next.changes().isEmpty()) {
                throw new Refused(Refused.VALUE, "nothing would change");
            }
            askAgain(given, next);
            return next.changes();
        } catch (SettingRefusal e) {
            throw new Refused(Refused.VALUE, e.getMessage());
        }
    }

    // 승인은 읽은 것에 대한 것이다 — 고친 값이 카드에 없던 대상·결과·주의나 다른 변경 줄을 낳으면 그것을 읽히고 한 번 더 누르게 한다.
    private void askAgain(Map<String, Object> given, SettingPlan next) {
        if (!next.issues().equals(shown.issues())) {
            throw new Refused(Refused.VALUE, "this value makes another kind of change than this card asked about");
        }
        List<String> unread = new ArrayList<>();
        unread(unread, shown.target(), next.target());
        unread(unread, shown.effect(), next.effect());
        unread(unread, shown.warning(), next.warning());
        String rows = unreadRows(given, next);
        if (!rows.isEmpty()) {
            unread.add(rows);
        }
        if (!unread.isEmpty() && !given.equals(told)) {
            told = Map.copyOf(given);
            throw new Refused(Refused.READ_AGAIN, String.join(" ", unread));
        }
    }

    private static void unread(List<String> out, String before, String now) {
        if (now != null && !now.equals(before)) {
            out.add(now);
        }
    }

    // 사람이 고친 칸의 줄은 제가 친 값이다 — 그 밖에 새로 서거나 새 값이 달라진 줄만 모은다.
    private String unreadRows(Map<String, Object> given, SettingPlan next) {
        return next.changes().stream()
                .filter(row -> !given.containsKey(row.target()) && shown.changes().stream()
                        .noneMatch(was -> was.target().equals(row.target()) && Objects.equals(was.to(), row.to())))
                .map(row -> row.shown().name() + ": " + row.shown().to()).collect(Collectors.joining("; "));
    }

    /** 사람이 바꾼 값을 얹은 편집. */
    synchronized SettingEdit merged(Map<String, Object> given) {
        Map<String, Object> values = new LinkedHashMap<>(asked.values());
        values.putAll(given);
        Map<String, byte[]> own = Map.copyOf(uploaded);
        AreaFiles files = asked.files();
        return new SettingEdit(asked.op(), asked.id(), values, (name, maxBytes) -> {
            byte[] mine = own.get(name);
            if (mine != null) {
                return mine;
            }
            if (files == null) {
                throw SettingRefusal.precondition("This turn has no conversation files");
            }
            return files.read(name, maxBytes);
        }, asked.sessionId(), asked.gate(), asked.readOn());
    }

    private static String shown(String fileName) {
        String name = fileName == null ? "" : fileName.replaceAll("[\\p{Cntrl}\\p{Cf}/\\\\]", " ").strip();
        return name.isEmpty() ? "picture" : name.length() > MAX_NAME ? name.substring(0, MAX_NAME) + "…" : name;
    }
}
