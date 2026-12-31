package dev.blazenyx.replaycam;

import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import dev.blazenyx.replaycam.core.Clip;
import dev.blazenyx.replaycam.core.Pose;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.player.PlayerModelPart;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

public final class Recorder {
    private static Clip clip;
    private static ClientLevel level;
    private static int tick;

    private Recorder() {}

    public static boolean running() { return clip != null; }

    public static Path folder() {
        return FabricLoader.getInstance().getGameDir().resolve("replaycam");
    }

    public static String worldKey(Minecraft mc) {
        String name = mc.getSingleplayerServer() != null ? mc.getSingleplayerServer().getWorldData().getLevelName()
                : mc.getCurrentServer() != null ? mc.getCurrentServer().ip : "unknown";
        return (name + " " + mc.level.dimension()).replace('\t', ' ');
    }

    public static void start(Minecraft mc) {
        clip = new Clip();
        clip.world = worldKey(mc);
        level = mc.level;
        tick = 0;
    }

    public static void tick(Minecraft mc) {
        if (clip == null || mc.player == null || mc.isPaused()) return;
        if (mc.level != level) {
            stop();
            return;
        }
        var p = mc.player;
        clip.camera.add(new Pose(tick, p.getX(), p.getEyeY(), p.getZ(), p.getYRot(), p.getXRot()));
        for (Entity e : level.entitiesForRendering()) {
            if (e.getType() == EntityType.MARKER) continue;
            LivingEntity living = e instanceof LivingEntity l ? l : null;
            if (e instanceof Player pl) clip.skins.computeIfAbsent(e.getUUID().toString(), k -> skin(mc, pl));
            if (living != null) {
                String key = e.getUUID().toString(), items = gear(living);
                var list = clip.gear.computeIfAbsent(key, k -> new ArrayList<>());
                if (list.isEmpty() || !list.get(list.size() - 1).items().equals(items))
                    list.add(new Clip.Gear(tick, items));
            }
            clip.actors.computeIfAbsent(e.getUUID().toString(), k -> new ArrayList<>()).add(new Clip.Sample(tick,
                    EntityType.getKey(e.getType()).toString(),
                    e instanceof Player pl ? pl.getGameProfile().name() : "",
                    e.getX(), e.getY(), e.getZ(), e.getYRot(), e.getXRot(),
                    living != null ? living.yHeadRot : e.getYRot(),
                    living != null && living.swinging));
        }
        clip.length = tick;
        tick++;
    }

    private static Clip.Skin skin(Minecraft mc, Player player) {
        PlayerInfo info = mc.getConnection() == null ? null : mc.getConnection().getPlayerInfo(player.getUUID());
        GameProfile profile = info != null ? info.getProfile() : player.getGameProfile();
        var textures = profile.properties().get("textures");
        if (textures.isEmpty() && player == mc.player) textures = mc.getGameProfile().properties().get("textures");
        int parts = 0;
        for (PlayerModelPart part : PlayerModelPart.values())
            if (player.isModelPartShown(part)) parts |= 1 << part.ordinal();
        for (Property p : textures)
            return new Clip.Skin(p.value(), p.signature() == null ? "" : p.signature(), parts);
        return new Clip.Skin("", "", parts);
    }

    /** Armor and held items as SLOT=item, with * for the enchantment glint. */
    private static String gear(LivingEntity living) {
        StringBuilder out = new StringBuilder();
        for (EquipmentSlot slot : EquipmentSlot.values()) {
            ItemStack stack = living.getItemBySlot(slot);
            if (stack.isEmpty()) continue;
            out.append(slot.name()).append('=').append(BuiltInRegistries.ITEM.getKey(stack.getItem()));
            if (stack.hasFoil()) out.append('*');
            out.append(',');
        }
        return out.toString();
    }

    public static void sound(SoundInstance s) {
        if (clip == null || s.getSound() == null || s.isRelative() || s.isLooping()
                || s.getSource() == SoundSource.MUSIC) return;
        clip.sounds.add(new Clip.Noise(tick, s.getIdentifier().toString(), s.getSound().getPath().toString(),
                s.getSource().name(), s.getVolume(), s.getPitch(), s.getX(), s.getY(), s.getZ(),
                s.getSound().getAttenuationDistance()));
    }

    public static void blockChanged(ClientLevel where, BlockPos pos, BlockState from, BlockState to) {
        if (clip == null || where != level || from == to) return;
        clip.blocks.add(new Clip.Change(tick, pos.getX(), pos.getY(), pos.getZ(), Block.getId(from), Block.getId(to)));
    }

    public static void stop() {
        Clip done = clip;
        clip = null;
        level = null;
        if (done != null && done.camera.size() > 1) save(done, "clip");
    }

    public static void save(Clip c, String prefix) {
        Path file = folder().resolve(prefix + "-" + System.currentTimeMillis() + ".replay");
        new Thread(() -> {
            try {
                Path part = file.resolveSibling(file.getFileName() + ".tmp");
                c.save(part);
                Files.move(part, file);
            } catch (IOException e) {
                e.printStackTrace();
            }
        }, "replaycam-save").start();
    }
}
