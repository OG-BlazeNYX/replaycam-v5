package dev.blazenyx.replaycam.core;

import java.util.List;

public final class CameraPath {
    public enum Style { SMOOTH_GLIDE, QUICK_MOVEMENT }

    private CameraPath() {}

    public static Pose sample(List<Pose> keys, double tick, Style style) {
        if (keys.isEmpty()) throw new IllegalArgumentException("no camera points");
        int last = keys.size() - 1;
        if (tick <= keys.get(0).tick()) return keys.get(0);
        if (tick >= keys.get(last).tick()) return keys.get(last);
        int i = 0;
        while (keys.get(i + 1).tick() < tick) i++;
        Pose a = keys.get(Math.max(i - 1, 0)), b = keys.get(i), c = keys.get(i + 1), d = keys.get(Math.min(i + 2, last));
        double t = (tick - b.tick()) / (c.tick() - b.tick());
        if (style == Style.QUICK_MOVEMENT) {
            double e = 1 - Math.pow(1 - t, 3);
            return new Pose(tick, lerp(b.x(), c.x(), e), lerp(b.y(), c.y(), e), lerp(b.z(), c.z(), e),
                    (float) (b.yaw() + turn(b.yaw(), c.yaw()) * e), (float) lerp(b.pitch(), c.pitch(), e));
        }
        double y1 = b.yaw();
        double y0 = y1 - turn(a.yaw(), b.yaw());
        double y2 = y1 + turn(b.yaw(), c.yaw());
        double y3 = y2 + turn(c.yaw(), d.yaw());
        return new Pose(tick,
                spline(a.x(), b.x(), c.x(), d.x(), t),
                spline(a.y(), b.y(), c.y(), d.y(), t),
                spline(a.z(), b.z(), c.z(), d.z(), t),
                (float) spline(y0, y1, y2, y3, t),
                (float) Math.max(-90, Math.min(90, spline(a.pitch(), b.pitch(), c.pitch(), d.pitch(), t))));
    }

    public static int frameCount(double ticks, int fps) {
        return (int) Math.floor(ticks * fps / 20.0 + 1e-9) + 1;
    }

    public static double frameTick(int frame, int fps) {
        return frame * 20.0 / fps;
    }

    private static double turn(double from, double to) {
        double d = (to - from) % 360;
        if (d > 180) d -= 360;
        if (d < -180) d += 360;
        return d;
    }

    private static double lerp(double a, double b, double t) {
        return a + (b - a) * t;
    }

    private static double spline(double p0, double p1, double p2, double p3, double t) {
        return 0.5 * (2 * p1 + (p2 - p0) * t + (2 * p0 - 5 * p1 + 4 * p2 - p3) * t * t + (3 * p1 - p0 - 3 * p2 + p3) * t * t * t);
    }
}
