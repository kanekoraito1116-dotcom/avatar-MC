package local.repi;

import com.google.gson.Gson;
import com.mojang.logging.LogUtils;
import net.neoforged.fml.loading.FMLPaths;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

final class RepiMenuData {
    record Control(String name, int type, String parameter, float value, String submenu,
                   String icon, int width, int height) {}
    record Param(int type, boolean saved, float value) {}
    record Config(String root, Map<String, List<Control>> menus, Map<String, Param> params) {}

    private static final Set<String> IMPLEMENTED = Set.of(
            "JACKET", "HEAD_DRESS", "CAT", "SOCKS", "SHOES", "SYNC_EM_EMOTE",
            "CN_EMOTE_LOCK_ENABLE", "SYNC_CN_FORCE_BLINK_DISABLE");
    static final RepiMenuData INSTANCE = new RepiMenuData();
    final Config config;
    private final Map<String, Float> values = new HashMap<>();
    private final java.nio.file.Path file = FMLPaths.CONFIGDIR.get().resolve("repiplayer-menu.properties");
    private boolean faceMirror = true;

    private RepiMenuData() {
        try (var stream = RepiMenuData.class.getResourceAsStream("/assets/repiplayer/menu.json")) {
            if (stream == null) throw new IOException("Missing Repi menu");
            config = new Gson().fromJson(new InputStreamReader(stream, StandardCharsets.UTF_8), Config.class);
        } catch (IOException error) {
            throw new java.io.UncheckedIOException(error);
        }
        config.params().forEach((key, param) -> values.put(key, param.value()));
        if (Files.isRegularFile(file)) {
            try (var input = Files.newBufferedReader(file)) {
                var saved = new Properties();
                saved.load(input);
                for (var entry : config.params().entrySet()) {
                    if (entry.getValue().saved() && saved.containsKey(entry.getKey())) {
                        try {
                            float value = Float.parseFloat(saved.getProperty(entry.getKey()));
                            if (Float.isFinite(value)) values.put(entry.getKey(), value);
                        } catch (NumberFormatException ignored) {
                            // Keep the source parameter default when a local override is invalid.
                        }
                    }
                }
                faceMirror = Boolean.parseBoolean(saved.getProperty("minecraft.faceMirror", "true"));
            } catch (IOException error) {
                LogUtils.getLogger().warn("Could not load Repi menu settings", error);
            }
        }
        updateRenderState();
    }

    boolean available(Control item) {
        return !requiresFaceLock(item) && supports(item);
    }

    boolean supports(Control item) {
        return item.submenu() != null || IMPLEMENTED.contains(item.parameter());
    }

    boolean requiresFaceLock(Control item) {
        return "SYNC_EM_EMOTE".equals(item.parameter()) && values.getOrDefault("CN_EMOTE_LOCK_ENABLE", 0f) == 0;
    }

    boolean active(Control item) {
        return item.type() == 102 && values.getOrDefault(item.parameter(), 0f) == item.value();
    }

    void select(Control item) {
        if (!available(item) || item.submenu() != null) return;
        float value = active(item) ? 0 : item.value();
        values.put(item.parameter(), value);
        updateRenderState();
        save();
    }

    boolean blinking() {
        return values.getOrDefault("SYNC_CN_FORCE_BLINK_DISABLE", 0f) == 0;
    }

    boolean faceMirror() {
        return faceMirror;
    }

    void toggleFaceMirror() {
        faceMirror = !faceMirror;
        save();
    }

    private void updateRenderState() {
        String[] clothes = {"JACKET", "HEAD_DRESS", "CAT", "SOCKS", "SHOES"};
        int mask = 0;
        for (int i = 0; i < clothes.length; i++) {
            if (values.getOrDefault(clothes[i], 1f) != 0) mask |= 1 << i;
        }
        RepiPlayer.wardrobe = mask;
        RepiPlayer.expression = values.getOrDefault("CN_EMOTE_LOCK_ENABLE", 0f) == 0
                ? 0 : Math.max(0, Math.min(14, values.getOrDefault("SYNC_EM_EMOTE", 0f).intValue()));
    }

    private void save() {
        var saved = new Properties();
        config.params().forEach((name, param) -> {
            if (param.saved()) saved.setProperty(name, Float.toString(values.get(name)));
        });
        saved.setProperty("minecraft.faceMirror", Boolean.toString(faceMirror));
        try (var output = Files.newBufferedWriter(file)) {
            saved.store(output, "Repi settings");
        } catch (IOException error) {
            LogUtils.getLogger().warn("Could not save Repi settings", error);
        }
    }
}


