package com.daquv.quviagent.apps;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import com.daquv.quviagent.contract.AppsApi.AppFolder;

/** 사람이 둔 폴더 한 벌의 모양 규칙 — 앱 id 가 실제 앱을 가리키는지는 묻지 않는다(읽는 쪽이 못 여는 것은 무시한다). */
final class AppFolderRules {

    static final int MAX_FOLDERS = 100;
    static final int MAX_APPS = 2000;
    static final int MAX_NAME = 100;
    private static final Pattern FOLDER_ID = Pattern.compile("[A-Za-z0-9_-]{1,40}");

    private AppFolderRules() {
    }

    /** @return 규칙에 맞는 모양(이름은 앞뒤 공백을 뗀다, 없는 앱 목록은 빈 목록) 또는 어긴 이유 */
    static Checked check(List<AppFolder> folders) {
        if (folders == null) {
            return Checked.refused("folders is required");
        }
        if (folders.size() > MAX_FOLDERS) {
            return Checked.refused("at most " + MAX_FOLDERS + " folders");
        }
        List<AppFolder> kept = new ArrayList<>();
        Set<String> folderIds = new HashSet<>();
        Set<String> placed = new HashSet<>();
        int apps = 0;
        for (AppFolder folder : folders) {
            if (folder == null || folder.id() == null || !FOLDER_ID.matcher(folder.id()).matches()) {
                return Checked.refused("a folder id is 1 to 40 letters, digits, '_' or '-'");
            }
            if (!folderIds.add(folder.id())) {
                return Checked.refused("folder id '" + folder.id() + "' is used twice");
            }
            String name = folder.name() == null ? "" : folder.name().strip();
            if (name.isEmpty() || name.length() > MAX_NAME) {
                return Checked.refused("a folder name is 1 to " + MAX_NAME + " characters");
            }
            List<String> appIds = folder.appIds() == null ? List.of() : folder.appIds();
            for (String appId : appIds) {
                if (appId == null || !AppManifest.ID.matcher(appId).matches()) {
                    return Checked.refused("an app id in folder '" + folder.id() + "' is not a valid app id");
                }
                if (!placed.add(appId)) {
                    return Checked.refused("app '" + appId + "' is in more than one folder");
                }
            }
            apps += appIds.size();
            if (apps > MAX_APPS) {
                return Checked.refused("at most " + MAX_APPS + " apps in all folders");
            }
            kept.add(new AppFolder(folder.id(), name, List.copyOf(appIds)));
        }
        return new Checked(kept, null);
    }

    record Checked(List<AppFolder> folders, String reason) {
        static Checked refused(String reason) {
            return new Checked(null, reason);
        }
    }
}
