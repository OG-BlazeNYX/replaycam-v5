package dev.blazenyx.replaycam;

import dev.blazenyx.replaycam.core.Clip;
import dev.blazenyx.replaycam.core.Pose;
import dev.blazenyx.replaycam.core.Shots;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;

/** Connects the automatic shots to the actual blocks of the world. */
public final class Director {
    private Director() {}

    public static List<Shots.Target> target(Clip clip, String key, double from, double to) {
        List<Shots.Target> out = new ArrayList<>();
        var samples = clip.actors.get(key);
        if (samples == null) return out;
        for (Clip.Sample s : samples) {
            if (s.tick() < from || s.tick() > to) continue;
            double eye = s.type().equals("minecraft:player") ? 1.62 : 1.0;
            out.add(new Shots.Target(s.tick(), s.x(), s.y() + eye, s.z(), s.head()));
        }
        return out;
    }

    public static List<Pose> plan(ClientLevel level, Scene scene, Shots.Preset preset, List<Shots.Target> target,
                                  boolean plain) {
        return Shots.plan(preset, target, world(level, scene), plain);
    }

    public static List<Pose> sideFocus(ClientLevel level, Scene scene, List<Shots.Target> target, Vec3 focus) {
        return Shots.sideFocus(target, focus.x, focus.y, focus.z, world(level, scene));
    }

    private static Shots.World world(ClientLevel level, Scene scene) {
        double[] applied = {-1};
        return (tick, x, y, z, dx, dy, dz, max) -> {
            if (applied[0] != tick) {
                scene.apply(tick);
                applied[0] = tick;
            }
            Vec3 dir = new Vec3(dx, dy, dz);
            Vec3 side = Math.abs(dy) > 0.99 ? new Vec3(1, 0, 0) : new Vec3(-dz, 0, dx).normalize();
            Vec3 up = side.cross(dir).normalize();
            Vec3[] offsets = {Vec3.ZERO, side.scale(0.25), side.scale(-0.25), up.scale(0.25), up.scale(-0.25)};
            double free = max;
            for (Vec3 off : offsets) {
                Vec3 start = new Vec3(x, y, z).add(off);
                var hit = level.clip(new ClipContext(start, start.add(dir.scale(max + 0.35)),
                        ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, CollisionContext.empty()));
                if (hit.getType() != HitResult.Type.MISS)
                    free = Math.min(free, hit.getLocation().distanceTo(start) - 0.35);
                // VISUAL ignores some solid see-through blocks such as glass, so check shapes too.
                var solid = level.clip(new ClipContext(start, start.add(dir.scale(max + 0.35)),
                        ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, CollisionContext.empty()));
                if (solid.getType() != HitResult.Type.MISS)
                    free = Math.min(free, solid.getLocation().distanceTo(start) - 0.35);
            }
            // Never fly into terrain that has not loaded.
            while (free > 0 && !level.getChunkSource().hasChunk(
                    (int) Math.floor(x + dx * free) >> 4, (int) Math.floor(z + dz * free) >> 4)) free -= 4;
            return Math.max(0, free);
        };
    }
}
