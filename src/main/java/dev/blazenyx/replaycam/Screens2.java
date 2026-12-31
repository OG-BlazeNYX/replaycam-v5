package dev.blazenyx.replaycam;

import dev.blazenyx.replaycam.core.CameraPath;
import dev.blazenyx.replaycam.core.Clip;
import dev.blazenyx.replaycam.core.Pose;
import dev.blazenyx.replaycam.core.Shots;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.function.Supplier;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** The Enter Cinematics, Shaders and Export Settings menus. */
public final class Screens2 {
    private Screens2() {}

    private abstract static class Base extends Screen {
        protected final Screen parent;

        Base(String title, Screen parent) {
            super(Component.literal(title));
            this.parent = parent;
        }

        protected Button add(String label, int x, int y, int w, Button.OnPress action) {
            return addRenderableWidget(Button.builder(Component.literal(label), action).bounds(x, y, w, 20).build());
        }

        protected void cycle(int row, Supplier<String> label, Runnable next) {
            add(label.get(), width / 2 - 100, 32 + row * 22, 200, b -> {
                next.run();
                b.setMessage(Component.literal(label.get()));
            });
        }

        @Override
        public void render(GuiGraphics g, int mouseX, int mouseY, float delta) {
            super.render(g, mouseX, mouseY, delta);
            g.drawCenteredString(font, title, width / 2, 12, 0xFFFFFFFF);
        }

        @Override
        public void onClose() {
            minecraft.setScreen(parent);
        }
    }

    /** A paged list of names; subclasses decide what a click does. */
    private abstract static class Paged extends Base {
        private int page;

        Paged(String title, Screen parent) { super(title, parent); }

        abstract List<String> items();
        abstract void pick(String item);

        @Override
        protected void init() {
            List<String> all = items();
            int per = Math.max(1, (height - 90) / 22);
            int pages = Math.max(1, (all.size() + per - 1) / per);
            page = Math.min(page, pages - 1);
            for (int i = 0; i < per && page * per + i < all.size(); i++) {
                String item = all.get(page * per + i);
                add(item, width / 2 - 130, 32 + i * 22, 260, b -> pick(item));
            }
            int y = height - 28;
            add("<", width / 2 - 130, y, 30, b -> { if (page > 0) { page--; rebuildWidgets(); } });
            add(">", width / 2 - 96, y, 30, b -> { if (page < pages - 1) { page++; rebuildWidgets(); } });
            add("Back", width / 2 + 70, y, 60, b -> onClose());
            footer(y);
        }

        void footer(int y) {}
    }

    private static List<String> names(Path dir, String suffix) {
        List<String> out = new ArrayList<>();
        try {
            Files.createDirectories(dir);
            try (var files = Files.list(dir)) {
                files.map(f -> f.getFileName().toString()).filter(n -> n.endsWith(suffix)).forEach(out::add);
            }
        } catch (IOException e) {
            e.printStackTrace();
        }
        return out;
    }

    public static final class ExportChooser extends Base {
        public ExportChooser(Screen parent) { super("Export", parent); }

        @Override
        protected void init() {
            add("Cinematic Clips", width / 2 - 100, 40, 200, b -> minecraft.setScreen(new ExportList(this, true)));
            add("Recorded Clips", width / 2 - 100, 66, 200, b -> minecraft.setScreen(new ExportList(this, false)));
            add("Video Settings", width / 2 - 100, 92, 200, b -> minecraft.setScreen(new Export(this)));
            add("Back", width / 2 - 100, 126, 200, b -> onClose());
        }
    }

    /** Cinematics export with the chosen shader; recorded clips export as they were seen. */
    private static final class ExportList extends Paged {
        private final boolean cinematic;

        ExportList(Screen parent, boolean cinematic) {
            super(cinematic ? "Export a Cinematic Clip" : "Export a Recorded Clip", parent);
            this.cinematic = cinematic;
        }

        @Override
        List<String> items() {
            return clipFiles(cinematic ? "cinematic-" : "clip-");
        }

        @Override
        void pick(String item) {
            try {
                Clip clip = Clip.load(Recorder.folder().resolve(item));
                minecraft.setScreen(null);
                Cinema.exit();
                Exporter.export(clip, clip.camera, CameraPath.Style.SMOOTH_GLIDE, cinematic);
            } catch (IOException | RuntimeException e) {
                e.printStackTrace();
                Cinema.say("Could not export " + item);
            }
        }
    }

    private static List<String> clipFiles(String prefix) {
        List<String> out = names(Recorder.folder(), ".replay");
        out.removeIf(n -> !n.startsWith(prefix));
        out.sort(Comparator.comparing((String n) -> n.substring(n.indexOf('-') + 1)).reversed());
        return out;
    }

    public static final class Cinematics extends Paged {
        public Cinematics(Screen parent) { super("Enter Cinematics", parent); }

        @Override
        List<String> items() {
            return clipFiles("");
        }

        @Override
        void pick(String item) {
            try {
                Clip clip = Clip.load(Recorder.folder().resolve(item));
                if (clip.camera.size() < 2) Cinema.say("That clip is too short");
                else minecraft.setScreen(new Studio(this, clip, item.startsWith("cinematic-")));
            } catch (IOException | RuntimeException e) {
                e.printStackTrace();
                Cinema.say("Could not read " + item);
            }
        }

        @Override
        void footer(int y) {
            add("Shaders", width / 2 - 60, y, 60, b -> minecraft.setScreen(new ShaderList(this)));
            add("Settings", width / 2 + 4, y, 62, b -> minecraft.setScreen(new Export(this)));
        }
    }

    /** Pick an automatic shot and a target, then preview, save or export it. */
    public static final class Studio extends Base {
        private static final int[] LENGTHS = {10, 20, 30, 0, 5};
        private final Clip clip;
        private final boolean saved;
        private final List<String> targets = new ArrayList<>();
        private int category, shot, target, start, length;
        private boolean plain;

        Studio(Screen parent, Clip clip, boolean saved) {
            super("Cinematic Studio", parent);
            this.clip = clip;
            this.saved = saved;
            clip.actors.forEach((key, s) -> {
                String type = s.get(0).type();
                if (!type.endsWith(":item") && !type.endsWith(":experience_orb") && !type.endsWith("arrow")) targets.add(key);
            });
            Pose first = clip.camera.get(0);
            // Players first; the one who made the recording is nearest to the first camera position.
            targets.sort(Comparator.comparing((String k) -> !clip.actors.get(k).get(0).type().equals("minecraft:player"))
                    .thenComparingDouble(k -> {
                        var s = clip.actors.get(k).get(0);
                        return Math.hypot(s.x() - first.x(), s.z() - first.z());
                    }));
        }

        /** Category 0 is the recorded camera. */
        private Shots.Preset preset() {
            return Shots.Preset.in(Shots.Preset.CATEGORIES[category - 1]).get(shot);
        }

        private String shotName() {
            return category == 0 ? (saved ? "Saved camera" : "My own view") : preset().label;
        }

        private List<Pose> plan(net.minecraft.client.multiplayer.ClientLevel level, Scene scene, List<Shots.Target> chosen) {
            Shots.Preset p = preset();
            if (p == Shots.Preset.SIDE_FOCUS) return Director.sideFocus(level, scene, chosen, ReplayCamClient.focus);
            var path = Director.plan(level, scene, p, chosen, plain);
            return p == Shots.Preset.POV_MIX ? Shots.mix(path, recorded(), 60) : path;
        }

        private boolean focusMissing() {
            if (category == 0 || preset() != Shots.Preset.SIDE_FOCUS) return false;
            if (ReplayCamClient.focus != null && clip.world.equals(ReplayCamClient.focusWorld)) return false;
            Cinema.say("Set a focus point first: look at it, open Esc and press Set Focus");
            return true;
        }

        private String targetName() {
            if (targets.isEmpty()) return "none";
            var s = clip.actors.get(targets.get(target)).get(0);
            return s.name().isEmpty() ? s.type().replace("minecraft:", "") + " #" + (target + 1) : s.name();
        }

        private void option(int column, int row, Supplier<String> label, Runnable next) {
            add(label.get(), width / 2 - 154 + column * 158, 36 + row * 24, 150, b -> {
                next.run();
                b.setMessage(Component.literal(label.get()));
            });
        }

        @Override
        protected void init() {
            option(0, 0, () -> "Shot: " + shotName(), () -> {
                if (category > 0) shot = (shot + 1) % Shots.Preset.in(Shots.Preset.CATEGORIES[category - 1]).size();
            });
            option(1, 5, () -> "Category: " + (category == 0 ? "My camera" : Shots.Preset.CATEGORIES[category - 1]), () -> {
                category = (category + 1) % (Shots.Preset.CATEGORIES.length + 1);
                shot = 0;
                rebuildWidgets();
            });
            option(1, 0, () -> "Target: " + targetName(), () -> target = (target + 1) % Math.max(1, targets.size()));
            option(0, 1, () -> "Motion: " + (plain ? "Plain (smooth)" : "Follow player"), () -> plain = !plain);
            option(1, 1, () -> "Start at: " + start + "s", () -> start = (start + 5) * 20 < clip.length ? start + 5 : 0);
            option(0, 2, () -> "Length: " + (LENGTHS[length] == 0 ? "Full" : LENGTHS[length] + "s"),
                    () -> length = (length + 1) % LENGTHS.length);
            option(1, 2, () -> "Video Settings", () -> minecraft.setScreen(new Export(this)));
            option(0, 3, () -> "Preview", () -> play(true));
            option(1, 3, () -> "Export Video", () -> play(false));
            option(0, 4, () -> "Save as Cinematic", this::save);
            option(1, 4, () -> "Manual Camera", () -> {
                minecraft.setScreen(null);
                Cinema.enter(clip);
            });
            option(0, 5, () -> "Back", this::onClose);
        }

        private double from() {
            return clip.camera.get(0).tick() + start * 20;
        }

        private double to() {
            return LENGTHS[length] == 0 ? clip.length : Math.min(clip.length, from() + LENGTHS[length] * 20);
        }

        private List<Pose> recorded() {
            return clip.camera.stream().filter(p -> p.tick() >= from() && p.tick() <= to()).toList();
        }

        private void play(boolean preview) {
            if (focusMissing()) return;
            minecraft.setScreen(null);
            Runnable back = preview ? () -> minecraft.setScreen(this) : null;
            if (category == 0) {
                Exporter.start(clip, recorded(), null, CameraPath.Style.SMOOTH_GLIDE, !preview, preview, back);
                return;
            }
            var chosen = targets.isEmpty() ? List.<Shots.Target>of() : Director.target(clip, targets.get(target), from(), to());
            if (chosen.size() < 2) {
                Cinema.say("The target is not in that part of the clip. Change Target or Start.");
                return;
            }
            var first = chosen.get(0);
            List<Pose> waiting = List.of(new Pose(first.tick(), first.x(), first.y() + 3, first.z(), first.yaw(), 30));
            var level = minecraft.level;
            Exporter.start(clip, waiting, scene -> plan(level, scene, chosen),
                    CameraPath.Style.SMOOTH_GLIDE, !preview, preview, back);
        }

        private void save() {
            if (focusMissing()) return;
            if (category == 0) {
                List<Pose> path = recorded();
                if (path.size() > 1) Recorder.save(clip.withCamera(path), "cinematic");
                Cinema.say("Cinematic saved");
                return;
            }
            if (!clip.world.equals(Recorder.worldKey(minecraft))) {
                Cinema.say("This clip belongs to another world or dimension");
                return;
            }
            var chosen = targets.isEmpty() ? List.<Shots.Target>of() : Director.target(clip, targets.get(target), from(), to());
            if (chosen.size() < 2) {
                Cinema.say("The target is not in that part of the clip");
                return;
            }
            Scene scene = new Scene(clip, minecraft.level);
            try {
                Recorder.save(clip.withCamera(plan(minecraft.level, scene, chosen)),
                        "cinematic");
                Cinema.say("Cinematic saved");
            } finally {
                scene.close();
            }
        }

        @Override
        public void render(GuiGraphics g, int mouseX, int mouseY, float delta) {
            super.render(g, mouseX, mouseY, delta);
            g.drawCenteredString(font, "Manual: WASD / Space / Shift to fly, Esc to record", width / 2, 184, 0xFFAAAAAA);
        }
    }

    /** Shown during export. It is not part of the video. */
    public static final class Progress extends Base {
        private long first;

        Progress() { super("Exporting video", null); }

        @Override
        protected void init() {
            add("Cancel (keeps what is done)", width / 2 - 100, height - 40, 200, b -> onClose());
        }

        @Override
        public void render(GuiGraphics g, int mouseX, int mouseY, float delta) {
            super.render(g, mouseX, mouseY, delta);
            int done = Exporter.frame(), total = Exporter.total();
            String text = "Loading chunks...";
            if (total > 0) {
                if (first == 0) first = System.currentTimeMillis();
                long left = done == 0 ? 0 : (System.currentTimeMillis() - first) * (total - done) / done / 1000;
                text = "Frame " + done + " of " + total + (done == 0 ? "" : ", about " + left + "s left");
            }
            g.drawCenteredString(font, text, width / 2, 28, 0xFFFFFFFF);
        }

        @Override
        public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float delta) {}

        @Override
        public boolean isPauseScreen() { return false; }

        @Override
        public void onClose() {
            Exporter.stop();
        }
    }

    public static final class Notice extends Base {
        private final String message;

        Notice(String message) {
            super("ReplayCam", null);
            this.message = message;
        }

        @Override
        protected void init() {
            add("OK", width / 2 - 100, height - 40, 200, b -> onClose());
        }

        @Override
        public void render(GuiGraphics g, int mouseX, int mouseY, float delta) {
            super.render(g, mouseX, mouseY, delta);
            // The full path is long, so it is split over several lines.
            for (int i = 0, row = 0; i < message.length(); i += 48, row++)
                g.drawCenteredString(font, message.substring(i, Math.min(message.length(), i + 48)),
                        width / 2, 40 + row * 12, 0xFFFFFFFF);
        }
    }

    public static final class ShaderList extends Paged {
        private static final String KEEP = "Keep current (no change)";

        public ShaderList(Screen parent) { super("Export Shader", parent); }

        private static Path folder() {
            return FabricLoader.getInstance().getGameDir().resolve("shaderpacks");
        }

        @Override
        List<String> items() {
            List<String> out = names(folder(), "");
            out.removeIf(n -> n.endsWith(".txt"));
            Collections.sort(out);
            out.add(0, KEEP);
            return out;
        }

        @Override
        void pick(String item) {
            Settings.shader = item.equals(KEEP) ? null : item;
            onClose();
        }

        @Override
        public void render(GuiGraphics g, int mouseX, int mouseY, float delta) {
            super.render(g, mouseX, mouseY, delta);
            g.drawCenteredString(font, "Put shader packs in: " + folder(), width / 2, height - 44, 0xFFAAAAAA);
            g.drawCenteredString(font, "Selected: " + (Settings.shader == null ? KEEP : Settings.shader), width / 2, 22, 0xFFAAAAAA);
        }
    }

    public static final class Export extends Base {
        public Export(Screen parent) { super("Export Settings", parent); }

        @Override
        protected void init() {
            cycle(0, () -> "Resolution: " + Settings.SIZE_NAMES[Settings.size], () -> Settings.size = (Settings.size + 1) % Settings.HEIGHTS.length);
            cycle(1, () -> "FPS: " + Settings.FPS[Settings.fps], () -> Settings.fps = (Settings.fps + 1) % 3);
            cycle(2, () -> "Chunks: " + (Settings.CHUNKS[Settings.chunks] == 0 ? "Current" : Settings.CHUNKS[Settings.chunks]),
                    () -> Settings.chunks = (Settings.chunks + 1) % Settings.CHUNKS.length);
            cycle(3, () -> "Speed: " + Settings.SPEEDS[Settings.speed] + "x", () -> Settings.speed = (Settings.speed + 1) % 3);
            cycle(4, () -> "FOV: " + Settings.FOVS[Settings.fov], () -> Settings.fov = (Settings.fov + 1) % Settings.FOVS.length);
            cycle(5, () -> "Format: " + (Settings.fast ? "Fast MOV" : "MP4 (very slow)"), () -> Settings.fast = !Settings.fast);
            add("Shaders", width / 2 - 100, 32 + 6 * 22, 200, b -> minecraft.setScreen(new ShaderList(this)));
            add("Done", width / 2 - 100, 32 + 7 * 22, 200, b -> onClose());
        }
    }
}
