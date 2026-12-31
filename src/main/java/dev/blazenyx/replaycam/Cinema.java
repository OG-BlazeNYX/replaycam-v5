package dev.blazenyx.replaycam;

import dev.blazenyx.replaycam.core.Clip;
import dev.blazenyx.replaycam.core.Pose;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Marker;
import net.minecraft.world.phys.Vec3;

/** Spectator-style viewing of a clip with a free camera. */
public final class Cinema {
    private static Clip clip;
    private static Scene scene;
    private static Marker camera;
    private static List<Pose> take;
    private static int time;
    private static boolean oldHideGui;
    private static long lastNanos;
    private static double x, y, z;

    private Cinema() {}

    public static boolean active() { return clip != null; }
    public static boolean recording() { return take != null; }
    public static Clip clip() { return clip; }

    public static void enter(Clip c) {
        Minecraft mc = Minecraft.getInstance();
        if (active() || Exporter.running() || mc.level == null || c.camera.isEmpty()) return;
        if (Recorder.running()) Recorder.stop();
        if (!c.world.equals(Recorder.worldKey(mc))) {
            say("This clip belongs to another world or dimension: " + c.world);
            return;
        }
        clip = c;
        scene = new Scene(c, mc.level);
        Pose p = c.camera.get(0);
        x = p.x(); y = p.y(); z = p.z();
        mc.player.setYRot(p.yaw());
        mc.player.setXRot(p.pitch());
        camera = new Marker(EntityType.MARKER, mc.level);
        time = 0;
        lastNanos = System.nanoTime();
        frame();
        mc.setCameraEntity(camera);
        // No HUD and no first-person hand while filming.
        oldHideGui = mc.options.hideGui;
        mc.options.hideGui = true;
    }

    public static void toggleRecording() {
        if (!active()) return;
        if (take == null) {
            take = new ArrayList<>();
            time = 0;
            say("Recording cinematic from the start of the clip");
        } else {
            if (take.size() > 1) {
                Recorder.save(clip.withCamera(take), "cinematic");
                say("Cinematic saved");
            }
            take = null;
        }
    }

    public static void restart() { time = 0; }

    public static void tick(Minecraft mc) {
        if (!active() || mc.isPaused()) return;
        if (mc.level != camera.level()) {
            exit();
            return;
        }
        scene.apply(time);
        scene.playSounds(time);
        if (take != null) take.add(new Pose(time, x, y, z, mc.player.getYRot(), mc.player.getXRot()));
        if (++time > clip.length) {
            if (take != null) toggleRecording();
            time = 0;
        }
    }

    public static void frame() {
        if (!active()) return;
        Minecraft mc = Minecraft.getInstance();
        long now = System.nanoTime();
        double dt = Math.min(0.1, (now - lastNanos) / 1e9);
        lastNanos = now;
        var o = mc.options;
        if (mc.screen == null) {
            double f = axis(o.keyUp.isDown(), o.keyDown.isDown());
            double s = axis(o.keyLeft.isDown(), o.keyRight.isDown());
            double u = axis(o.keyJump.isDown(), o.keyShift.isDown());
            double speed = (o.keySprint.isDown() ? 36 : 12) * dt;
            double yaw = Math.toRadians(mc.player.getYRot());
            Vec3 move = new Vec3(-Math.sin(yaw) * f + Math.cos(yaw) * s, u, Math.cos(yaw) * f + Math.sin(yaw) * s);
            x += move.x * speed;
            y += move.y * speed;
            z += move.z * speed;
        }
        camera.snapTo(x, y, z, mc.player.getYRot(), mc.player.getXRot());
        camera.setOldPosAndRot();
    }

    private static double axis(boolean plus, boolean minus) {
        return (plus ? 1 : 0) - (minus ? 1 : 0);
    }

    public static void exit() {
        if (!active()) return;
        if (take != null) toggleRecording();
        Minecraft mc = Minecraft.getInstance();
        mc.options.hideGui = oldHideGui;
        scene.close();
        clip = null;
        scene = null;
        camera = null;
        if (mc.player != null) mc.setCameraEntity(mc.player);
    }

    public static void say(String text) {
        var p = Minecraft.getInstance().player;
        if (p != null) p.displayClientMessage(Component.literal(text), false);
    }
}
