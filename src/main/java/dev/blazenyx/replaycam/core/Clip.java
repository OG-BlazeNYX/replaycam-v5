package dev.blazenyx.replaycam.core;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** A recorded scene (entities and block changes) plus one camera path. */
public final class Clip {
    public record Sample(double tick, String type, String name, double x, double y, double z,
                         float yaw, float pitch, float head, boolean swing) {}
    public record Change(double tick, int x, int y, int z, int from, int to) {}

    public record Skin(String textures, String signature, int parts) {}
    public record Noise(double tick, String event, String file, String source, float volume, float pitch,
                        double x, double y, double z, int range) {}

    public final Map<String, Skin> skins = new LinkedHashMap<>();
    public final List<Noise> sounds = new ArrayList<>();
    public record Gear(double tick, String items) {}

    public final Map<String, List<Gear>> gear = new LinkedHashMap<>();
    public String world = "";
    public final List<Pose> camera = new ArrayList<>();
    public final Map<String, List<Sample>> actors = new LinkedHashMap<>();
    public final List<Change> blocks = new ArrayList<>();
    public double length;

    /** Same scene with a different camera path, cut to that path's length. */
    public Clip withCamera(List<Pose> path) {
        Clip c = new Clip();
        c.world = world;
        c.camera.addAll(path);
        c.length = path.isEmpty() ? 0 : path.get(path.size() - 1).tick();
        c.actors.putAll(actors);
        c.blocks.addAll(blocks);
        c.skins.putAll(skins);
        c.gear.putAll(gear);
        c.sounds.addAll(sounds);
        return c;
    }

    /**
     * Leg animation worked out from the distance walked, the way the game does it each tick.
     * For each sample: {swing position, swing speed}.
     */
    public static float[][] walk(List<Sample> s) {
        float[][] out = new float[s.size()][2];
        float position = 0, speed = 0;
        for (int i = 1; i < s.size(); i++) {
            Sample a = s.get(i - 1), b = s.get(i);
            double ticks = b.tick() - a.tick();
            double distance = ticks > 0 && ticks <= 2 ? Math.hypot(b.x() - a.x(), b.z() - a.z()) / ticks : 0;
            float target = (float) Math.min(1, distance * 4);
            speed += (target - speed) * 0.4f;
            position += speed;
            out[i][0] = position;
            out[i][1] = speed;
        }
        return out;
    }

    /** Smooth {position, speed} between ticks. */
    public static float[] walkAt(List<Sample> s, float[][] walk, double tick) {
        int lo = 0, hi = s.size() - 1, i = 0;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (s.get(mid).tick() <= tick) { i = mid; lo = mid + 1; } else hi = mid - 1;
        }
        if (i + 1 >= s.size()) return walk[i].clone();
        float t = (float) Math.max(0, Math.min(1, (tick - s.get(i).tick()) / (s.get(i + 1).tick() - s.get(i).tick())));
        return new float[] {walk[i][0] + (walk[i + 1][0] - walk[i][0]) * t, walk[i][1] + (walk[i + 1][1] - walk[i][1]) * t};
    }

    /** Interpolated actor state, or null if the actor is not there at this time. */
    public static Sample at(List<Sample> s, double tick) {
        int lo = 0, hi = s.size() - 1, i = -1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (s.get(mid).tick() <= tick) { i = mid; lo = mid + 1; } else hi = mid - 1;
        }
        if (i < 0) return null;
        Sample a = s.get(i);
        Sample b = i + 1 < s.size() ? s.get(i + 1) : null;
        if (b == null || b.tick() - a.tick() > 2) return tick - a.tick() <= 1 ? a : null;
        double t = (tick - a.tick()) / (b.tick() - a.tick());
        return new Sample(tick, a.type(), a.name(),
                a.x() + (b.x() - a.x()) * t, a.y() + (b.y() - a.y()) * t, a.z() + (b.z() - a.z()) * t,
                angle(a.yaw(), b.yaw(), t), angle(a.pitch(), b.pitch(), t), angle(a.head(), b.head(), t), a.swing());
    }

    private static float angle(float a, float b, double t) {
        float d = (b - a) % 360;
        if (d > 180) d -= 360;
        if (d < -180) d += 360;
        return (float) (a + d * t);
    }

    public void save(Path file) throws IOException {
        Files.createDirectories(file.getParent());
        try (BufferedWriter w = Files.newBufferedWriter(file)) {
            line(w, "W", world, length);
            for (Pose p : camera) line(w, "C", p.tick(), p.x(), p.y(), p.z(), p.yaw(), p.pitch());
            for (var e : actors.entrySet())
                for (Sample s : e.getValue())
                    line(w, "E", e.getKey(), s.tick(), s.type(), s.name(), s.x(), s.y(), s.z(), s.yaw(), s.pitch(), s.head(), s.swing());
            for (Change b : blocks) line(w, "B", b.tick(), b.x(), b.y(), b.z(), b.from(), b.to());
            for (var e : skins.entrySet())
                line(w, "P", e.getKey(), e.getValue().textures(), e.getValue().signature(), e.getValue().parts());
            for (var e : gear.entrySet())
                for (Gear g : e.getValue()) line(w, "Q", e.getKey(), g.tick(), g.items());
            for (Noise n : sounds)
                line(w, "S", n.tick(), n.event(), n.file(), n.source(), n.volume(), n.pitch(), n.x(), n.y(), n.z(), n.range());
        }
    }

    private static void line(BufferedWriter w, Object... parts) throws IOException {
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) w.write('\t');
            w.write(String.valueOf(parts[i]));
        }
        w.newLine();
    }

    public static Clip load(Path file) throws IOException {
        Clip c = new Clip();
        try (BufferedReader r = Files.newBufferedReader(file)) {
            String l;
            while ((l = r.readLine()) != null) {
                String[] f = l.split("\t", -1);
                switch (f[0]) {
                    case "W" -> { c.world = f[1]; c.length = d(f[2]); }
                    case "C" -> c.camera.add(new Pose(d(f[1]), d(f[2]), d(f[3]), d(f[4]), (float) d(f[5]), (float) d(f[6])));
                    case "E" -> c.actors.computeIfAbsent(f[1], k -> new ArrayList<>()).add(new Sample(d(f[2]), f[3], f[4],
                            d(f[5]), d(f[6]), d(f[7]), (float) d(f[8]), (float) d(f[9]), (float) d(f[10]), Boolean.parseBoolean(f[11])));
                    case "B" -> c.blocks.add(new Change(d(f[1]), i(f[2]), i(f[3]), i(f[4]), i(f[5]), i(f[6])));
                    case "P" -> c.skins.put(f[1], new Skin(f[2], f[3], i(f[4])));
                    case "S" -> c.sounds.add(new Noise(d(f[1]), f[2], f[3], f[4], (float) d(f[5]), (float) d(f[6]),
                            d(f[7]), d(f[8]), d(f[9]), i(f[10])));
                    case "Q" -> c.gear.computeIfAbsent(f[1], k -> new ArrayList<>()).add(new Gear(d(f[2]), f[3]));
                    default -> {}
                }
            }
        }
        return c;
    }

    private static double d(String s) { return Double.parseDouble(s); }
    private static int i(String s) { return Integer.parseInt(s); }
}
