package dev.blazenyx.replaycam;

import dev.blazenyx.replaycam.core.CameraPath;
import dev.blazenyx.replaycam.core.Clip;
import dev.blazenyx.replaycam.core.Pose;
import dev.blazenyx.replaycam.core.Shots;
import java.util.List;
import java.util.function.Function;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Marker;

/** Plays a camera path, either as an on-screen preview or into an MP4. */
public final class Exporter {
    private static List<Pose> keys;
    private static Function<Scene, List<Pose>> planner;
    private static CameraPath.Style style;
    private static Scene scene;
    private static boolean cuts, preview, oldHideGui;
    private static Marker camera;
    private static ClientLevel level;
    private static Video video;
    private static Runnable after;
    private static int frame, total, fps, oldChunks, oldFov;
    private static double speed, elapsed;
    private static long readyAt, lastNanos;
    private static int inFlight, oldLimit;

    private Exporter() {}

    public static boolean running() { return keys != null; }
    public static int frame() { return frame; }
    public static int total() { return total; }

    public static void export(Clip clip, List<Pose> path, CameraPath.Style s, boolean shaders) {
        start(clip, path, null, s, shaders, false, null);
    }

    /**
     * clip may be null (camera points in the live world). If plan is given, it builds the camera path
     * after the chunks have loaded, and path only says where to wait meanwhile.
     */
    public static void start(Clip clip, List<Pose> path, Function<Scene, List<Pose>> plan, CameraPath.Style s,
                             boolean shaders, boolean isPreview, Runnable whenDone) {
        Minecraft mc = Minecraft.getInstance();
        if (running() || mc.level == null || mc.player == null) return;
        if (plan == null && path.size() < 2) {
            Cinema.say("Need a clip or at least 2 camera points");
            return;
        }
        if (clip != null && !clip.world.equals(Recorder.worldKey(mc))) {
            Cinema.say("This clip belongs to another world or dimension: " + clip.world);
            return;
        }
        Recorder.stop();
        level = mc.level;
        keys = List.copyOf(path);
        planner = plan;
        style = s;
        cuts = clip != null;
        preview = isPreview;
        after = whenDone;
        frame = 0;
        total = 0;
        elapsed = 0;
        inFlight = 0;
        oldLimit = mc.options.framerateLimit().get();
        oldChunks = mc.options.renderDistance().get();
        oldFov = mc.options.fov().get();
        oldHideGui = mc.options.hideGui;
        try {
            if (!isPreview) mc.options.framerateLimit().set(260);
            fps = Settings.FPS[Settings.fps];
            speed = Settings.SPEEDS[Settings.speed];
            int chunks = Settings.CHUNKS[Settings.chunks] == 0 ? oldChunks : Settings.CHUNKS[Settings.chunks];
            if (plan != null) chunks = Math.max(chunks, 6);
            if (chunks > 12 && Runtime.getRuntime().maxMemory() < 3L << 30) {
                chunks = 12;
                Cinema.say("Low memory: chunks limited to 12 so the game does not crash");
            }
            scene = clip == null ? null : new Scene(clip, level);
            camera = new Marker(EntityType.MARKER, level);
            mc.options.renderDistance().set(chunks);
            mc.options.fov().set(Settings.FOVS[Settings.fov]);
            mc.options.hideGui = true;
            if (!preview) {
                if (shaders) Shaders.apply(Settings.shader);
                video = new Video(FabricLoader.getInstance().getGameDir().resolve("replaycam-"
                        + (shaders ? "cinematic-" : "clip-") + System.currentTimeMillis() + (Settings.fast ? ".mov" : ".mp4")), fps,
                        Settings.HEIGHTS[Settings.size], Settings.fast);
            }
            readyAt = System.currentTimeMillis() + (chunks > oldChunks || shaders && !preview ? 8000 : 1500);
            place(keys.get(0));
            mc.setCameraEntity(camera);
        } catch (Throwable t) {
            fail(t);
        }
    }

    /** Restores everything that playback changed. The window itself is never touched. */
    public static void stop() {
        if (!running()) return;
        Minecraft mc = Minecraft.getInstance();
        boolean sameWorld = mc.level == level;
        Video finished = video;
        Runnable next = after;
        keys = null;
        video = null;
        after = null;
        planner = null;
        if (mc.screen instanceof Screens2.Progress) safe(() -> mc.setScreen(null));
        safe(() -> {
            mc.options.renderDistance().set(oldChunks);
            mc.options.fov().set(oldFov);
            mc.options.hideGui = oldHideGui;
            mc.options.framerateLimit().set(oldLimit);
        });
        safe(Shaders::restore);
        Scene shown = scene;
        scene = null;
        if (shown != null) safe(shown::close);
        safe(() -> { if (mc.player != null) mc.setCameraEntity(mc.player); });
        if (finished != null) finished.finish(message -> mc.execute(() -> {
            Cinema.say(message);
            if (mc.level != null && mc.screen == null) mc.setScreen(new Screens2.Notice(message));
        }));
        if (next != null && sameWorld) next.run();
    }

    private static void safe(Runnable step) {
        try {
            step.run();
        } catch (Throwable t) {
            t.printStackTrace();
        }
    }

    private static void fail(Throwable t) {
        t.printStackTrace();
        stop();
        Cinema.say("Stopped because of an error: " + t);
    }

    /** Called every tick so that leaving the world always ends playback. */
    public static void check() {
        if (running() && Minecraft.getInstance().level != level) stop();
    }

    /** Any menu other than the export progress screen pauses playback. */
    private static boolean blocked(Minecraft mc) {
        return mc.screen != null && !(mc.screen instanceof Screens2.Progress);
    }

    private static void place(Pose p) {
        camera.snapTo(p.x(), p.y(), p.z(), p.yaw(), p.pitch());
        camera.setOldPosAndRot();
    }

    private static void move() {
        double offset = preview ? elapsed * 20 * speed : CameraPath.frameTick(frame, fps) * speed;
        double tick = keys.get(0).tick() + offset;
        if (scene != null) {
            scene.apply(tick);
            if (preview) scene.playSounds(tick);
        }
        place(cuts ? Shots.sample(keys, tick) : CameraPath.sample(keys, tick, style));
    }

    public static void beforeFrame() {
        if (!running()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level != level) {
            stop();
            return;
        }
        try {
            long now = System.nanoTime();
            double dt = Math.min(0.25, (now - lastNanos) / 1e9);
            lastNanos = now;
            if (!preview && mc.screen == null) mc.setScreen(new Screens2.Progress());
            if (System.currentTimeMillis() < readyAt || blocked(mc)) return;
            if (total == 0) {
                if (planner != null) {
                    List<Pose> planned = planner.apply(scene);
                    if (planned.size() < 2) {
                        stop();
                        Cinema.say("The target is not in that part of the clip");
                        return;
                    }
                    keys = planned;
                }
                total = CameraPath.frameCount((keys.get(keys.size() - 1).tick() - keys.get(0).tick()) / speed, fps);
                dt = 0;
            }
            elapsed += dt;
            move();
            if (preview && elapsed * 20 * speed >= keys.get(keys.size() - 1).tick() - keys.get(0).tick()) stop();
        } catch (Throwable t) {
            fail(t);
        }
    }

    public static void afterFrame() {
        Minecraft mc = Minecraft.getInstance();
        Video target = video;
        if (!running() || preview || target == null || total == 0 || blocked(mc)) return;
        if (frame >= total || inFlight >= target.capacity()) return;
        try {
            int index = frame;
            inFlight++;
            frame++;
            Screenshot.takeScreenshot(mc.getMainRenderTarget(), image -> target.add(index, image,
                    () -> mc.execute(() -> {
                        if (video == target && --inFlight == 0 && frame >= total) stop();
                    }),
                    error -> mc.execute(() -> {
                        if (video == target) fail(error);
                    })));
        } catch (Throwable t) {
            fail(t);
        }
    }
}
