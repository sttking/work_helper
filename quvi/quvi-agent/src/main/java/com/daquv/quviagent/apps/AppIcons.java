package com.daquv.quviagent.apps;

import java.util.List;

/**
 * 앱에 달 수 있는 아이콘 — 이름은 Lucide 의 이름 그대로이고, 그림과 색은 quring-web 이 같은 이름으로 갖는다({@code contracts/fixtures/app-icons.json} 이
 * 두 쪽을 맞춘다).
 *
 * <p>대화의 도구만 이 이름으로 가린다. 올라온 manifest 의 모르는 이름은 받아 두고 화면이 기본 모양으로 그린다.
 */
public final class AppIcons {

    public static final List<String> NAMES = List.of(
            "chart-column", "chart-line", "chart-pie", "gauge", "table", "target", "kanban", "code", "database",
            "server", "bug", "wrench", "settings", "shield-check", "lock", "search", "globe", "bot", "sparkles",
            "rocket", "wallet", "receipt", "credit-card", "banknote", "calculator", "landmark", "calendar",
            "calendar-check", "alarm-clock", "clock", "bell", "heart-pulse", "users", "user", "contact", "handshake",
            "message-square", "mail", "megaphone", "headset", "presentation", "graduation-cap", "book-open",
            "file-text", "clipboard-list", "list-checks", "folder", "newspaper", "signature", "scale", "briefcase",
            "languages", "lightbulb", "utensils", "coffee", "gift", "party-popper", "trophy", "star", "plane", "car",
            "map-pin", "building-2", "house", "factory", "warehouse", "package", "truck", "shopping-cart", "image",
            "music", "palette", "sun", "leaf");

    private AppIcons() {
    }

    public static boolean has(String name) {
        return name != null && NAMES.contains(name);
    }

    /** @throws AppRejectedException 그 이름의 아이콘이 없을 때 — 메시지가 고를 수 있는 이름을 모두 싣는다 */
    static String require(String name) {
        if (!has(name)) {
            throw new AppRejectedException("there is no app icon '" + name + "' — pick one of: " + String.join(", ", NAMES));
        }
        return name;
    }
}
