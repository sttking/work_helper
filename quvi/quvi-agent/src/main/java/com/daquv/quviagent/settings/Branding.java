package com.daquv.quviagent.settings;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quviagent.contract.DeploymentSettingsApi;
import com.daquv.quviagent.support.Pictures;
import com.daquv.quviagent.workspace.BrandingFiles;

/**
 * 이 배포에서 제품이 내거는 이름과 모습 — 이름·로고·favicon·메인 색. 저장한 값이 없는 칸은 null 이고, 화면이 제품의 첫 값을 쓴다.
 *
 * <p>그림은 작업 공간의 볼륨에, 그 이름은 설정 줄에 있다. 이름이 내용에서 나와 그림이 바뀌면 주소도 바뀐다.
 */
@Service
public class Branding {

    static final String PRODUCT_NAME = "branding.productName";
    static final String PRIMARY_COLOR = "branding.primaryColor";
    static final int MAX_NAME = 40;
    /** 저장한 이름이 없는 배포의 이름 — 화면(quring-web branding.ts)과 앱(quvi-desktop core/product.ts)의 첫 이름과 같다. */
    public static final String FIRST_NAME = "QUVI";

    private static final Pattern COLOR = Pattern.compile("#[0-9a-fA-F]{6}");
    private static final Pattern STORED_IMAGE = Pattern.compile("[a-zA-Z]+-[0-9a-f]{16}\\.(png|jpg|webp|svg|ico)");
    private static final String INK = "#1f2937";
    private static final String WHITE = "#ffffff";

    /** 그림을 거는 자리. */
    public enum Slot {
        LOGO_LIGHT("logoLight"), LOGO_DARK("logoDark"), MARK("mark"), FAVICON("favicon");

        private final String key;

        Slot(String key) {
            this.key = key;
        }

        public String key() {
            return key;
        }

        String settingKey() {
            return "branding." + key;
        }

        /** @throws SettingRejectedException 모르는 자리 */
        public static Slot byKey(String key) {
            return Arrays.stream(values()).filter(s -> s.key.equals(key)).findFirst()
                    .orElseThrow(() -> new SettingRejectedException("the image must be one of "
                            + Arrays.stream(values()).map(Slot::key).collect(Collectors.joining(", "))));
        }
    }

    public record Image(byte[] bytes, String mediaType) {
    }

    private final DeploymentSettingRepository settings;
    private final BrandingFiles files;

    Branding(DeploymentSettingRepository settings, BrandingFiles files) {
        this.settings = settings;
        this.files = files;
    }

    @Transactional(readOnly = true)
    public DeploymentSettingsApi.Branding current() {
        List<String> keys = Stream.concat(Stream.of(PRODUCT_NAME, PRIMARY_COLOR),
                Arrays.stream(Slot.values()).map(Slot::settingKey)).toList();
        Map<String, String> stored = settings.findBySettingKeyIn(keys).stream()
                .collect(Collectors.toMap(DeploymentSetting::getSettingKey, DeploymentSetting::getSettingValue));
        String color = stored.get(PRIMARY_COLOR);
        return new DeploymentSettingsApi.Branding(stored.get(PRODUCT_NAME), color, color == null ? null : textOn(color),
                stored.get(Slot.LOGO_LIGHT.settingKey()), stored.get(Slot.LOGO_DARK.settingKey()),
                stored.get(Slot.MARK.settingKey()), stored.get(Slot.FAVICON.settingKey()));
    }

    /** 사람이 읽는 글에 넣을 제품의 이름. */
    @Transactional(readOnly = true)
    public String name() {
        String name = current().productName();
        return name == null ? FIRST_NAME : name;
    }

    static String image(DeploymentSettingsApi.Branding b, Slot slot) {
        return switch (slot) {
            case LOGO_LIGHT -> b.logoLight();
            case LOGO_DARK -> b.logoDark();
            case MARK -> b.mark();
            case FAVICON -> b.favicon();
        };
    }

    /**
     * null 인 칸은 그대로, 빈 칸은 제품의 첫 값으로 돌린다.
     *
     * @throws SettingRejectedException 받지 않는 값 — 아무것도 바뀌지 않는다
     */
    @Transactional
    public DeploymentSettingsApi.Branding change(String actor, String productName, String primaryColor) {
        String name = checkedName(productName);
        String color = checkedColor(primaryColor);
        save(actor, PRODUCT_NAME, name);
        save(actor, PRIMARY_COLOR, color);
        return current();
    }

    /** @throws SettingRejectedException 이름이 길거나 줄바꿈·꺾쇠를 담았다 */
    public static String checkedName(String name) {
        if (name == null) {
            return null;
        }
        String next = name.strip();
        // 꺾쇠와 중괄호는 화면 문장의 표시와 자리 이름에 쓰인다.
        if (next.length() > MAX_NAME || next.chars().anyMatch(c -> Character.isISOControl(c) || "<>{}".indexOf(c) >= 0)) {
            throw new SettingRejectedException("productName must be at most " + MAX_NAME
                    + " characters on one line, without < > { }");
        }
        return next;
    }

    /** @throws SettingRejectedException {@code #rrggbb} 가 아니다 */
    public static String checkedColor(String color) {
        if (color == null) {
            return null;
        }
        String next = color.strip().toLowerCase(Locale.ROOT);
        if (!next.isEmpty() && !COLOR.matcher(next).matches()) {
            throw new SettingRejectedException("primaryColor must be #rrggbb");
        }
        return next;
    }

    /** @throws SettingRejectedException 그림이 아니거나 크다, 또는 이 배포에 파일을 둘 곳이 없다 */
    @Transactional
    public DeploymentSettingsApi.Branding putImage(String actor, Slot slot, byte[] bytes) {
        String type = checkedImage(bytes);
        if (!files.isActive()) {
            throw new SettingRejectedException("this deployment has no file workspace to keep the image in");
        }
        String name = slot.key() + "-" + hash(bytes) + "." + type;
        String before = image(current(), slot);
        try {
            files.put(name, bytes);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        save(actor, slot.settingKey(), name);
        if (before != null && !before.equals(name)) {
            files.delete(before);
        }
        return current();
    }

    @Transactional
    public DeploymentSettingsApi.Branding clearImage(Slot slot) {
        String before = image(current(), slot);
        if (before != null) {
            settings.deleteById(slot.settingKey());
            files.delete(before);
        }
        return current();
    }

    /** 지금 걸린 그림만 — 다른 이름은 없는 것이다. */
    public Optional<Image> image(String name) throws IOException {
        if (name == null || !STORED_IMAGE.matcher(name).matches()) {
            return Optional.empty();
        }
        return files.read(name).map(bytes -> new Image(bytes,
                Pictures.mediaType(name.substring(name.lastIndexOf('.') + 1))));
    }

    /**
     * @return 확장자
     * @throws SettingRejectedException 비었거나 크거나 아는 그림이 아니다
     */
    public static String checkedImage(byte[] b) {
        if (!Pictures.fits(b)) {
            throw new SettingRejectedException("the image must be between 1 byte and " + Pictures.MAX_BYTES / 1024 + " KB");
        }
        return Pictures.type(b).orElseThrow(() -> new SettingRejectedException(
                "the image must be PNG, JPEG, WebP, SVG or ICO"));
    }

    private void save(String actor, String key, String value) {
        if (value == null) {
            return;
        }
        DeploymentSetting row = settings.findBySettingKeyIn(List.of(key)).stream().findFirst().orElse(null);
        if (value.isEmpty()) {
            if (row != null) {
                settings.deleteById(key);
            }
            return;
        }
        LocalDateTime at = LocalDateTime.now(Clock.systemUTC());
        if (row == null) {
            row = DeploymentSetting.builder().settingKey(key).settingValue(value).updatedBy(actor).updatedAt(at).build();
        } else {
            row.change(value, actor, at);
        }
        settings.save(row);
    }

    // WCAG 의 대비비로 흰 글자와 어두운 글자 가운데 고른다. 글자 단추의 하한 3:1 을 흰색이 지키면 흰색이다.
    static String textOn(String color) {
        return 1.05 / (luminance(color) + 0.05) >= 3 ? WHITE : INK;
    }

    private static double luminance(String color) {
        int rgb = Integer.parseInt(color.substring(1), 16);
        return 0.2126 * linear(rgb >> 16 & 0xff) + 0.7152 * linear(rgb >> 8 & 0xff) + 0.0722 * linear(rgb & 0xff);
    }

    private static double linear(int channel) {
        double c = channel / 255.0;
        return c <= 0.03928 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
    }

    private static String hash(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes), 0, 8);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
