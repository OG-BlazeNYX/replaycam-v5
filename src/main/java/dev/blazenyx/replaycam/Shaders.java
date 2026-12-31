package dev.blazenyx.replaycam;

import java.util.Optional;

/** Switches Iris shader packs for the export only. Reflection keeps Iris optional. */
public final class Shaders {
    private static String oldPack;
    private static boolean oldEnabled, changed;

    private Shaders() {}

    public static void apply(String pack) {
        if (pack == null) return;
        try {
            Object cfg = config();
            Optional<?> current = (Optional<?>) cfg.getClass().getMethod("getShaderPackName").invoke(cfg);
            oldPack = (String) current.orElse(null);
            oldEnabled = (boolean) cfg.getClass().getMethod("areShadersEnabled").invoke(cfg);
            changed = true;
            set(pack, true);
        } catch (Exception e) {
            e.printStackTrace();
            Cinema.say("Shaders need the Iris mod. Exporting without the selected shader.");
        }
    }

    public static void restore() {
        if (!changed) return;
        changed = false;
        try {
            set(oldPack, oldEnabled);
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private static Object config() throws Exception {
        return Class.forName("net.irisshaders.iris.Iris").getMethod("getIrisConfig").invoke(null);
    }

    private static void set(String pack, boolean enabled) throws Exception {
        Object cfg = config();
        cfg.getClass().getMethod("setShaderPackName", String.class).invoke(cfg, pack);
        cfg.getClass().getMethod("setShadersEnabled", boolean.class).invoke(cfg, enabled);
        cfg.getClass().getMethod("save").invoke(cfg);
        Class.forName("net.irisshaders.iris.Iris").getMethod("reload").invoke(null);
    }
}
