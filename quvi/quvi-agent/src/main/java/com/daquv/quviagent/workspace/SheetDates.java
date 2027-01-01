package com.daquv.quviagent.workspace;

import java.time.LocalDateTime;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.poi.ss.usermodel.DateUtil;

/**
 * 엑셀의 날짜·시각 서식을 한국의 엑셀이 보이는 글자로 푼다. POI 의 DataFormatter 는 {@code yyyy"년" m"월" d"일"} 처럼 한글이 든 서식을
 * 날짜로 알아보지 못해 날짜 자리에 일련번호를 낸다.
 */
final class SheetDates {

    // 파일에 서식 글자가 없는 번호들 — 엑셀이 쓰는 PC 의 언어로 정한다.
    private static final Map<Integer, String> BY_NUMBER = Map.of(14, "yyyy-mm-dd", 22, "yyyy-mm-dd h:mm",
            31, "yyyy\"년\" mm\"월\" dd\"일\"", 32, "h\"시\" mm\"분\"", 33, "h\"시\" mm\"분\" ss\"초\"");
    private static final Pattern TOKEN = Pattern.compile("\"(?<quoted>[^\"]*)\"|\\\\(?<escaped>.)|_.|\\*.|\\[(?<bracket>[^\\]]*)\\]"
            + "|(?<ampm>AM/PM|A/P|오전/오후)|(?<field>y+|m+|d+|h+|s+|a{3,})|(?<other>.)", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    // 9999-12-31 — 엑셀의 마지막 날.
    private static final double LAST = 2958466;

    private SheetDates() {
    }

    private record Piece(char field, int length, String literal) {
    }

    /** @return 날짜 서식이 아니거나 여기서 풀지 않는 서식이면 null */
    static String text(double value, int number, String format, boolean date1904) {
        String known = BY_NUMBER.getOrDefault(number, format);
        if (known == null || value < 0 || value >= LAST) {
            return null;
        }
        boolean korean = false;
        boolean half = false;
        boolean dated = false;
        List<Piece> pieces = new ArrayList<>();
        Matcher m = TOKEN.matcher(known);
        while (m.find()) {
            if (m.group("quoted") != null) {
                pieces.add(new Piece(' ', 0, m.group("quoted")));
            } else if (m.group("escaped") != null) {
                pieces.add(new Piece(' ', 0, m.group("escaped")));
            } else if (m.group("bracket") != null) {
                String inside = m.group("bracket").toLowerCase(Locale.ROOT);
                korean |= inside.startsWith("$-") && (inside.endsWith("412") || inside.startsWith("$-ko"));
                if (inside.matches("h+|m+|s+")) {
                    pieces.add(new Piece(Character.toUpperCase(inside.charAt(0)), inside.length(), null));
                    dated = true;
                }
            } else if (m.group("ampm") != null) {
                pieces.add(new Piece('p', m.group("ampm").length(), null));
                korean |= m.group("ampm").startsWith("오전");
                half = true;
            } else if (m.group("field") != null) {
                pieces.add(new Piece(Character.toLowerCase(m.group("field").charAt(0)), m.group("field").length(), null));
                dated = true;
            } else if (m.group("other") != null) {
                String other = m.group("other");
                if (";".equals(other)) {
                    // 뒤 구역은 음수·0·글자의 것이다.
                    break;
                }
                // 숫자 자리나 다른 낱말(General)이 있으면 날짜 서식이 아니다.
                if ("0#?@%".contains(other) || other.matches("[A-Za-z]")) {
                    return null;
                }
                pieces.add(new Piece(' ', 0, other));
            }
        }
        return dated ? write(pieces, value, date1904, korean, half) : null;
    }

    private static String write(List<Piece> pieces, double value, boolean date1904, boolean korean, boolean half) {
        LocalDateTime at = DateUtil.getLocalDateTime(value, date1904, true);
        long seconds = Math.round(value * 86400);
        Locale locale = korean ? Locale.KOREAN : Locale.ENGLISH;
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < pieces.size(); i++) {
            Piece p = pieces.get(i);
            int hour = half ? (at.getHour() + 11) % 12 + 1 : at.getHour();
            out.append(switch (p.field()) {
                case 'y' -> p.length() <= 2 ? pad(at.getYear() % 100, 2) : String.valueOf(at.getYear());
                case 'm' -> isMinute(pieces, i) ? pad(at.getMinute(), p.length()) : switch (p.length()) {
                    case 1, 2 -> pad(at.getMonthValue(), p.length());
                    case 3 -> at.getMonth().getDisplayName(TextStyle.SHORT, locale);
                    default -> at.getMonth().getDisplayName(TextStyle.FULL, locale);
                };
                case 'd' -> switch (p.length()) {
                    case 1, 2 -> pad(at.getDayOfMonth(), p.length());
                    case 3 -> at.getDayOfWeek().getDisplayName(TextStyle.SHORT, locale);
                    default -> at.getDayOfWeek().getDisplayName(TextStyle.FULL, locale);
                };
                case 'a' -> at.getDayOfWeek().getDisplayName(p.length() == 3 ? TextStyle.SHORT : TextStyle.FULL, Locale.KOREAN);
                case 'h' -> pad(hour, p.length());
                case 's' -> pad(at.getSecond(), p.length());
                case 'p' -> korean ? (at.getHour() < 12 ? "오전" : "오후")
                        : (at.getHour() < 12 ? "AM" : "PM").substring(0, p.length() == 3 ? 1 : 2);
                case 'H' -> pad(seconds / 3600, p.length());
                case 'M' -> pad(seconds / 60, p.length());
                case 'S' -> pad(seconds, p.length());
                default -> p.literal();
            });
        }
        return out.toString();
    }

    /** m 은 시 뒤나 초 앞에서 분이고, 나머지는 달이다. */
    private static boolean isMinute(List<Piece> pieces, int at) {
        for (int i = at - 1; i >= 0; i--) {
            char field = pieces.get(i).field();
            if (field != ' ') {
                if (field == 'h' || field == 'H') {
                    return true;
                }
                break;
            }
        }
        for (int i = at + 1; i < pieces.size(); i++) {
            char field = pieces.get(i).field();
            if (field != ' ') {
                return field == 's';
            }
        }
        return false;
    }

    private static String pad(long value, int length) {
        return length >= 2 && value < 10 ? "0" + value : String.valueOf(value);
    }
}
