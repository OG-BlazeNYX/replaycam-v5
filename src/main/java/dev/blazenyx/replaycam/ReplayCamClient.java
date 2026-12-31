package dev.blazenyx.replaycam;

import dev.blazenyx.replaycam.core.CameraPath;
import dev.blazenyx.replaycam.core.Pose;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;

public final class ReplayCamClient implements ClientModInitializer {
    private final List<Pose> points = new ArrayList<>();
    private String pointsWorld = "";
    static Vec3 focus;
    static String focusWorld = "";

    @Override
    public void onInitializeClient() {
        ClientTickEvents.START_CLIENT_TICK.register(client -> {
            if (!Cinema.active() && !Exporter.running()) return;
            // No breaking, placing or attacking while viewing a clip.
            while (client.options.keyAttack.consumeClick()) {}
            while (client.options.keyUse.consumeClick()) {}
            client.options.keyAttack.setDown(false);
            client.options.keyUse.setDown(false);
        });
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            Exporter.check();
            Recorder.tick(client);
            Cinema.tick(client);
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(() -> {
            Exporter.stop();
            Cinema.exit();
            Recorder.stop();
            points.clear();
            focus = null;
        }));
        ScreenEvents.AFTER_INIT.register((client, screen, w, h) -> {
            if (!(screen instanceof PauseScreen pause) || !pause.showsPauseMenu() || client.player == null) return;
            var buttons = Screens.getButtons(screen);
            if (Exporter.running()) {
                buttons.add(button(0, "Stop Playback", b -> Exporter.stop()));
                return;
            }
            buttons.add(button(0, "Export Settings", b -> client.setScreen(new Screens2.Export(screen))));
            buttons.add(button(Cinema.active() ? 5 : 8, "Set Focus", b -> {
                var e = client.getCameraEntity();
                Vec3 eye = e.getEyePosition(), look = e.getViewVector(1);
                var hit = client.level.clip(new ClipContext(eye, eye.add(look.scale(32)),
                        ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, CollisionContext.empty()));
                focus = hit.getType() == HitResult.Type.MISS ? eye.add(look.scale(5)) : hit.getLocation().subtract(look.scale(0.3));
                focusWorld = Recorder.worldKey(client);
                b.setMessage(Component.literal("Focus set"));
            }));
            if (Cinema.active()) {
                buttons.add(button(1, Cinema.recording() ? "Stop Cinematic" : "Record Cinematic", b -> {
                    Cinema.toggleRecording();
                    client.setScreen(null);
                }));
                buttons.add(button(2, "Restart Clip", b -> {
                    Cinema.restart();
                    client.setScreen(null);
                }));
                buttons.add(button(3, "Export", b -> client.setScreen(new Screens2.ExportChooser(screen))));
                buttons.add(button(4, "Exit Clip", b -> {
                    Cinema.exit();
                    client.setScreen(null);
                }));
                return;
            }
            buttons.add(button(1, "Enter Cinematics", b -> client.setScreen(new Screens2.Cinematics(screen))));
            buttons.add(button(2, Recorder.running() ? "Stop Recording" : "Start Recording", b -> {
                if (Recorder.running()) Recorder.stop();
                else Recorder.start(client);
                client.setScreen(null);
            }));
            buttons.add(button(3, "Add Point (" + points.size() + ")", b -> {
                var p = client.player;
                if (!pointsWorld.equals(Recorder.worldKey(client))) points.clear();
                pointsWorld = Recorder.worldKey(client);
                points.add(new Pose(0, p.getX(), p.getEyeY(), p.getZ(), p.getYRot(), p.getXRot()));
                b.setMessage(Component.literal("Add Point (" + points.size() + ")"));
            }));
            buttons.add(button(4, "Smooth Glide", b -> path(60, CameraPath.Style.SMOOTH_GLIDE)));
            buttons.add(button(5, "Quick Movement", b -> path(16, CameraPath.Style.QUICK_MOVEMENT)));
            buttons.add(button(6, "Clear Points", b -> points.clear()));
            buttons.add(button(7, "Export", b -> client.setScreen(new Screens2.ExportChooser(screen))));
        });
    }

    private static Button button(int row, String label, Button.OnPress action) {
        return Button.builder(Component.literal(label), action).bounds(4, 4 + row * 22, 96, 20).build();
    }

    private void path(int gap, CameraPath.Style style) {
        if (!pointsWorld.equals(Recorder.worldKey(net.minecraft.client.Minecraft.getInstance()))) points.clear();
        List<Pose> out = new ArrayList<>();
        for (Pose p : points) out.add(new Pose(out.size() * gap, p.x(), p.y(), p.z(), p.yaw(), p.pitch()));
        net.minecraft.client.Minecraft.getInstance().setScreen(null);
        Exporter.export(null, out, style, true);
    }
}
