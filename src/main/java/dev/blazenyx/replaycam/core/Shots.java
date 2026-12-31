package dev.blazenyx.replaycam.core;

import java.util.ArrayList;
import java.util.List;

/** Automatic camera moves around a target. The camera always keeps a clear line to the target. */
public final class Shots {
    public enum Preset {
        ORBIT("Classic", "Orbit 360"), TOP("Classic", "Top Shot"), LOW_HERO("Classic", "Low Hero Angle"),
        REVEAL("Classic", "Pull-out Reveal"), PUSH_IN("Classic", "Wide Push-in"), FOLLOW("Classic", "Behind Follow"),
        SIDE("Classic", "Side Tracking"), CRANE("Classic", "Crane Up"),
        SIDE_FOCUS("Focus", "Side Focus (3s)"), CLOSE_UP("Focus", "Slow Close-up"), PROFILE("Focus", "Profile Drift"),
        FACE("Focus", "Face Push"),
        SLOW_ORBIT("Slow", "Slow Orbit"), SLOW_PULL("Slow", "Slow Pull-back"), HIGH_WATCH("Slow", "High Watch"),
        SHOULDER("Action", "Over Shoulder"), CHASE("Action", "Low Chase"), LEAD("Action", "Front Lead"),
        WHIP("Action", "Whip Around"), SPIRAL_UP("Action", "Spiral Up"),
        ESTABLISH("Epic", "Establishing Wide"), VISTA("Epic", "Back Vista"), SPIRAL_DOWN("Epic", "Spiral Down"),
        SKY_DIVE("Epic", "Sky Dive-in"), GROUND_RISE("Epic", "Ground Rise"),
        MONTAGE("Montage", "Auto Montage"), FIGHT("Montage", "Fight Montage"), TRAILER("Montage", "Trailer Montage"),
        POV_MIX("Montage", "POV + Cinematic Cuts");

        public static final String[] CATEGORIES = {"Classic", "Focus", "Slow", "Action", "Epic", "Montage"};
        public final String category, label;

        Preset(String category, String label) {
            this.category = category;
            this.label = label;
        }

        public static List<Preset> in(String category) {
            return java.util.Arrays.stream(values()).filter(p -> p.category.equals(category)).toList();
        }
    }

    /** One tick of the target: eye position and facing. */
    public record Target(double tick, double x, double y, double z, float yaw) {}

    public interface World {
        /** How far the camera can travel from (x,y,z) along the unit vector before it would hit something. */
        double clear(double tick, double x, double y, double z, double dx, double dy, double dz, double max);
    }

    private static final double[][] TRIES = {{0, 0}, {0, 15}, {0, 30}, {30, 0}, {-30, 0}, {30, 20}, {-30, 20},
            {60, 15}, {-60, 15}, {90, 30}, {-90, 30}, {180, 20}, {0, 55}};
    private static final Preset[] MONTAGE = {Preset.PUSH_IN, Preset.LOW_HERO, Preset.TOP, Preset.FOLLOW, Preset.REVEAL};

    private Shots() {}

    public static List<Pose> plan(Preset preset, List<Target> target, World world) {
        return plan(preset, target, world, false);
    }

    /** plain: the camera drifts around one fixed spot and does not follow the target. */
    public static List<Pose> plan(Preset preset, List<Target> target, World world, boolean plain) {
        Preset[] sequence = switch (preset) {
            case MONTAGE -> MONTAGE;
            case FIGHT -> new Preset[] {Preset.SHOULDER, Preset.CHASE, Preset.WHIP, Preset.LEAD, Preset.SIDE, Preset.LOW_HERO};
            case TRAILER, POV_MIX -> new Preset[] {Preset.ESTABLISH, Preset.VISTA, Preset.CLOSE_UP, Preset.SPIRAL_DOWN, Preset.FACE, Preset.REVEAL};
            default -> null;
        };
        if (sequence == null) return shot(preset, target, world, plain);
        List<Pose> out = new ArrayList<>();
        int parts = Math.max(1, Math.min(sequence.length, target.size() / (preset == Preset.FIGHT ? 30 : 50)));
        for (int i = 0; i < parts; i++) {
            int from = i * target.size() / parts, to = (i + 1) * target.size() / parts;
            out.addAll(shot(sequence[i], target.subList(from, to), world, plain));
        }
        return out;
    }

    private static List<Pose> shot(Preset preset, List<Target> target, World world, boolean plain) {
        int n = target.size();
        double scale = 1;
        if (plain) {
            double cx = 0, cy = 0, cz = 0;
            for (Target t : target) { cx += t.x() / n; cy += t.y() / n; cz += t.z() / n; }
            // A real position of the target is always open air, unlike the mathematical middle.
            Target anchor = target.get(0);
            double nearest = Double.MAX_VALUE;
            for (Target t : target) {
                double q = Math.pow(t.x() - cx, 2) + Math.pow(t.y() - cy, 2) + Math.pow(t.z() - cz, 2);
                if (q < nearest) { nearest = q; anchor = t; }
            }
            double spread = 0;
            for (Target t : target) spread = Math.max(spread, Math.hypot(t.x() - anchor.x(), t.z() - anchor.z()));
            scale = 1 + Math.min(1.5, spread / 12);
            float yaw0 = target.get(0).yaw();
            List<Target> still = new ArrayList<>(n);
            for (Target t : target) still.add(new Target(t.tick(), anchor.x(), anchor.y(), anchor.z(), yaw0));
            target = still;
        }
        double[] x = new double[n], y = new double[n], z = new double[n], yaw = new double[n];
        for (int i = 0; i < n; i++) {
            Target t = target.get(i);
            x[i] = t.x();
            y[i] = t.y();
            z[i] = t.z();
            yaw[i] = i == 0 ? t.yaw() : yaw[i - 1] + wrap(t.yaw() - yaw[i - 1]);
        }
        double[] sx = average(x, 4), sy = average(y, 4), sz = average(z, 4), facing = average(yaw, 20);

        double[] az = new double[n], el = new double[n], dist = new double[n], offAz = new double[n], offEl = new double[n];
        int chosen = 0;
        for (int i = 0; i < n; i++) {
            double tick = target.get(i).tick();
            // Keep the smoothed focus point only if it is not on the far side of a block.
            double mx = sx[i] - x[i], my = sy[i] - y[i], mz = sz[i] - z[i];
            double moved = Math.sqrt(mx * mx + my * my + mz * mz);
            if (moved > 1e-3 && world.clear(tick, x[i], y[i], z[i], mx / moved, my / moved, mz / moved, moved) < moved - 1e-3) {
                sx[i] = x[i];
                sy[i] = y[i];
                sz[i] = z[i];
            }
            double u = n < 2 ? 0 : i / (double) (n - 1);
            double s = u * u * (3 - 2 * u);
            double front = yaw[0];
            double[] v = switch (preset) {
                case ORBIT -> new double[] {front + 360 * u, 20, 7};
                case TOP -> new double[] {front + 90 * u, 80, 15 - 5 * s};
                case LOW_HERO -> new double[] {front - 40 + 80 * s, -14, 4.5};
                case REVEAL -> new double[] {front, 8 + 35 * s, 3 + 22 * s};
                case PUSH_IN -> new double[] {front + 25, 25 - 15 * s, 24 - 19 * s};
                case FOLLOW -> new double[] {facing[i] + 180, 18, 5};
                case SIDE -> new double[] {facing[i] + 90, 8, 7};
                case CRANE -> new double[] {front + 150, -5 + 55 * s, 8};
                case CLOSE_UP -> new double[] {front + 20 + 12 * u, 5, 3 - 0.8 * s};
                case PROFILE -> new double[] {front + 80 + 20 * u, 3, 3.5};
                case FACE -> new double[] {front, 4, 6 - 3.5 * s};
                case SLOW_ORBIT -> new double[] {front + 90 * u, 15, 6};
                case SLOW_PULL -> new double[] {front + 15, 10 + 10 * s, 3.5 + 6 * s};
                case HIGH_WATCH -> new double[] {front + 180 + 25 * u, 45, 11};
                case SHOULDER -> new double[] {facing[i] + 155, 12, 3};
                case CHASE -> new double[] {facing[i] + 180, -5, 4};
                case LEAD -> new double[] {facing[i], 8, 5};
                case WHIP -> new double[] {front - 100 + 200 * s, 10, 5};
                case SPIRAL_UP -> new double[] {front + 270 * u, 5 + 45 * s, 4 + 8 * s};
                case ESTABLISH -> new double[] {front + 40 + 35 * u, 30, 30};
                case VISTA -> new double[] {front + 180, 5 + 15 * s, 5 + 9 * s};
                case SPIRAL_DOWN -> new double[] {front + 240 * u, 55 - 45 * s, 18 - 13 * s};
                case SKY_DIVE -> new double[] {front + 30, 75 - 60 * s, 28 - 23 * s};
                case GROUND_RISE -> new double[] {front - 20 + 40 * s, -20 + 45 * s, 4 + 4 * s};
                case SIDE_FOCUS, MONTAGE, FIGHT, TRAILER, POV_MIX -> throw new IllegalStateException();
            };
            if (plain && (preset == Preset.FOLLOW || preset == Preset.SIDE)) v[0] += 35 * s;
            v[2] *= scale;
            az[i] = v[0];
            el[i] = v[1];
            dist[i] = v[2];
            double best = -1e9;
            int pick = 0;
            for (int k = 0; k < TRIES.length; k++) {
                double free = free(world, tick, sx[i], sy[i], sz[i], az[i] + TRIES[k][0], limit(el[i] + TRIES[k][1]), dist[i]);
                double score = free / dist[i] - 0.6 * (Math.abs(TRIES[k][0]) / 360 + Math.abs(TRIES[k][1]) / 180)
                        + (k == chosen ? 0.15 : 0);
                if (score > best) {
                    best = score;
                    pick = k;
                }
            }
            chosen = pick;
            offAz[i] = TRIES[pick][0];
            offEl[i] = TRIES[pick][1];
        }

        offAz = average(offAz, 15);
        offEl = average(offEl, 15);
        double[] room = new double[n];
        for (int i = 0; i < n; i++) {
            az[i] += offAz[i];
            el[i] = limit(el[i] + offEl[i]);
            room[i] = free(world, target.get(i).tick(), sx[i], sy[i], sz[i], az[i], el[i], dist[i]);
        }
        // Averaging the window minimum eases in and out and can never exceed the free distance.
        double[] d = average(minimum(room, 10), 10);

        List<Pose> out = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            double a = Math.toRadians(az[i]), e = Math.toRadians(el[i]);
            out.add(new Pose(target.get(i).tick(),
                    sx[i] - Math.sin(a) * Math.cos(e) * d[i],
                    sy[i] + Math.sin(e) * d[i],
                    sz[i] + Math.cos(a) * Math.cos(e) * d[i],
                    (float) wrap(az[i] + 180), (float) el[i]));
        }
        return out;
    }

    /** Three seconds looking at a chosen point, with the character to one side, barely moving. */
    public static List<Pose> sideFocus(List<Target> target, double fx, double fy, double fz, World world) {
        List<Pose> out = new ArrayList<>();
        if (target.isEmpty()) return out;
        Target c = target.get(0);
        double gap = Math.hypot(fx - c.x(), fz - c.z());
        double line = gap < 0.1 ? c.yaw() + 90 : Math.toDegrees(Math.atan2(c.x() - fx, fz - c.z()));
        double dist = Math.max(3.5, Math.min(10, gap * 1.2 + 2.5));
        double az = line + 90;
        if (free(world, c.tick(), fx, fy, fz, line - 90, 10, dist) > free(world, c.tick(), fx, fy, fz, az, 10, dist)) az = line - 90;
        double room = dist;
        for (int k = 0; k <= 6; k++) room = Math.min(room, free(world, c.tick(), fx, fy, fz, az + k, 10, dist));
        for (Target t : target) {
            double u = (t.tick() - c.tick()) / 60;
            if (u > 1) break;
            double a = Math.toRadians(az + 6 * u), e = Math.toRadians(10), d = room * (1 - 0.08 * u);
            out.add(new Pose(t.tick(), fx - Math.sin(a) * Math.cos(e) * d, fy + Math.sin(e) * d,
                    fz + Math.cos(a) * Math.cos(e) * d, (float) wrap(az + 6 * u + 180), 10));
        }
        return out;
    }

    /** Alternates blocks of the recorded first-person view and the cinematic path. */
    public static List<Pose> mix(List<Pose> cinematic, List<Pose> pov, int block) {
        if (cinematic.isEmpty() || pov.isEmpty()) return cinematic;
        double first = cinematic.get(0).tick();
        List<Pose> out = new ArrayList<>(cinematic.size());
        for (Pose p : cinematic)
            out.add((int) ((p.tick() - first) / block) % 2 == 1 ? at(sample(pov, p.tick()), p.tick()) : p);
        return out;
    }

    private static Pose at(Pose p, double tick) {
        return new Pose(tick, p.x(), p.y(), p.z(), p.yaw(), p.pitch());
    }

    private static double free(World w, double tick, double x, double y, double z, double az, double el, double max) {
        double a = Math.toRadians(az), e = Math.toRadians(el);
        double got = w.clear(tick, x, y, z, -Math.sin(a) * Math.cos(e), Math.sin(e), Math.cos(a) * Math.cos(e), max);
        return Math.max(0, Math.min(max, got));
    }

    /** Linear playback of a per-tick path. A large position jump is a hard cut. */
    public static Pose sample(List<Pose> keys, double tick) {
        int lo = 0, hi = keys.size() - 1, i = 0;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (keys.get(mid).tick() <= tick) { i = mid; lo = mid + 1; } else hi = mid - 1;
        }
        Pose a = keys.get(i);
        if (i + 1 >= keys.size() || tick <= a.tick()) return a;
        Pose b = keys.get(i + 1);
        double dx = b.x() - a.x(), dy = b.y() - a.y(), dz = b.z() - a.z();
        if (dx * dx + dy * dy + dz * dz > 16) return a;
        double t = (tick - a.tick()) / (b.tick() - a.tick());
        return new Pose(tick, a.x() + dx * t, a.y() + dy * t, a.z() + dz * t,
                (float) (a.yaw() + wrap(b.yaw() - a.yaw()) * t), (float) (a.pitch() + (b.pitch() - a.pitch()) * t));
    }

    private static double limit(double elevation) { return Math.max(-60, Math.min(80, elevation)); }

    private static double wrap(double d) {
        d %= 360;
        if (d > 180) d -= 360;
        if (d < -180) d += 360;
        return d;
    }

    private static double[] average(double[] in, int r) {
        double[] out = new double[in.length];
        for (int i = 0; i < in.length; i++) {
            double sum = 0;
            for (int k = i - r; k <= i + r; k++) sum += in[Math.max(0, Math.min(in.length - 1, k))];
            out[i] = sum / (2 * r + 1);
        }
        return out;
    }

    private static double[] minimum(double[] in, int r) {
        double[] out = new double[in.length];
        for (int i = 0; i < in.length; i++) {
            double m = in[i];
            for (int k = Math.max(0, i - r); k <= Math.min(in.length - 1, i + r); k++) m = Math.min(m, in[k]);
            out[i] = m;
        }
        return out;
    }
}
