package dev.blazenyx.replaycam;

public final class Settings {
    /** Height of the video; 0 keeps the game's own size. Frames are scaled, the window is never resized. */
    public static final int[] HEIGHTS = {720, 0, 1080};
    public static final String[] SIZE_NAMES = {"720p (fast)", "Screen size", "1080p (scaled)"};
    public static final int[] FPS = {30, 60, 120};
    public static final double[] SPEEDS = {1.0, 0.5, 0.25};
    public static final int[] FOVS = {70, 50, 30, 90, 110};
    /** 0 means keep the current render distance. */
    public static final int[] CHUNKS = {0, 6, 8, 12, 16, 24, 32};

    public static int size = 0, fps = 0, speed = 0, fov = 0, chunks = 0;
    /** File or folder name inside shaderpacks, or null to leave shaders as they are. */
    public static String shader;
    /** true: quick MOV (large file). false: small MP4, very slow. */
    public static boolean fast = true;

    private Settings() {}
}
