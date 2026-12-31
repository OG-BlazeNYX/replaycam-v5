package dev.blazenyx.replaycam;

import com.google.common.collect.ImmutableMultimap;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import com.mojang.authlib.properties.PropertyMap;
import dev.blazenyx.replaycam.core.Clip;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/** Shows a clip on the client only: ghost entities and temporary block states. */
public final class Scene {
    private static Scene active;
    private final Clip clip;
    private final ClientLevel level;
    private final Map<String, Entity> ghosts = new HashMap<>();
    private final Map<BlockPos, BlockState> real = new LinkedHashMap<>();
    private final Map<BlockPos, BlockState> initial = new LinkedHashMap<>();
    private final Map<Entity, PlayerInfo> infos = new HashMap<>();
    private final Map<Entity, Integer> parts = new HashMap<>();
    private final Map<Entity, UUID> originals = new HashMap<>();
    private final Map<Entity, String> worn = new HashMap<>();
    private final Map<String, float[][]> walks = new HashMap<>();
    private final Map<Object, float[]> legs = new IdentityHashMap<>();
    private static boolean applying, playingSound;
    private int next, nextSound;
    private int ids = -100000;
    private double last;

    public Scene(Clip clip, ClientLevel level) {
        this.clip = clip;
        this.level = level;
        for (Clip.Change c : clip.blocks) {
            BlockPos pos = new BlockPos(c.x(), c.y(), c.z());
            real.putIfAbsent(pos, level.getBlockState(pos));
            initial.putIfAbsent(pos, Block.stateById(c.from()));
        }
        initial.forEach(this::set);
        active = this;
    }

    /** True for real entities that must not be drawn while a clip is shown. */
    public static boolean hides(Entity e, double camX, double camY, double camZ) {
        if (active == null) return false;
        if (!active.ghosts.containsValue(e)) return !scenery(EntityType.getKey(e.getType()).toString());
        // A ghost whose head surrounds the camera (first-person view) would block the picture.
        double dx = e.getX() - camX, dy = e.getEyeY() - camY, dz = e.getZ() - camZ;
        return dx * dx + dy * dy + dz * dz < 0.36;
    }

    /** Decorations stay as they are in the world; copies of them would look wrong. */
    private static boolean scenery(String type) {
        return type.endsWith("item_frame") || type.endsWith("_display") || type.equals("minecraft:painting")
                || type.equals("minecraft:armor_stand") || type.equals("minecraft:leash_knot");
    }

    /** The live player behind a ghost, if still online, so that the ghost wears exactly the same skin. */
    public static AbstractClientPlayer original(Object ghost) {
        if (active == null) return null;
        UUID id = active.originals.get(ghost);
        if (id == null) return null;
        var self = Minecraft.getInstance().player;
        if (self != null && self.getUUID().equals(id)) return self;
        return active.level.getPlayerByUUID(id) instanceof AbstractClientPlayer p ? p : null;
    }

    /** {swing position, swing speed} for a ghost's legs, or null for anything else. */
    public static float[] legs(Object walkState) {
        return active == null ? null : active.legs.get(walkState);
    }

    public static PlayerInfo info(Object ghost) {
        return active == null ? null : active.infos.get(ghost);
    }

    /** Bit mask of the outer skin layers, or null if the entity is not a ghost. */
    public static Integer parts(Object ghost) {
        return active == null ? null : active.parts.get(ghost);
    }

    public static boolean playingSound() { return playingSound; }

    /** A real block update arrived while the clip is shown: restore to this state later. */
    public static void realChange(Level where, BlockPos pos, BlockState state) {
        if (active != null && !applying && where == active.level && active.real.containsKey(pos))
            active.real.put(pos.immutable(), state);
    }

    public void apply(double t) {
        if (t < last) {
            initial.forEach(this::set);
            next = 0;
            nextSound = 0;
        }
        last = t;
        while (next < clip.blocks.size() && clip.blocks.get(next).tick() <= t) {
            Clip.Change c = clip.blocks.get(next++);
            set(new BlockPos(c.x(), c.y(), c.z()), Block.stateById(c.to()));
        }
        clip.actors.forEach((key, samples) -> {
            Clip.Sample s = Clip.at(samples, t);
            if (s != null && scenery(s.type())) return;
            Entity g = ghosts.get(key);
            if (s == null) {
                if (g != null) {
                    if (g instanceof LivingEntity gone) legs.remove(gone.walkAnimation);
                    worn.remove(g);
                    remove(ghosts.remove(key));
                }
                return;
            }
            if (g == null) {
                g = create(key, s);
                if (g == null) return;
                ghosts.put(key, g);
            }
            g.snapTo(s.x(), s.y(), s.z(), s.yaw(), s.pitch());
            g.setOldPosAndRot();
            if (g instanceof LivingEntity living) {
                living.setYHeadRot(s.head());
                living.setYBodyRot(s.yaw());
                // Without matching old values the head and body shake between frames.
                living.yBodyRotO = s.yaw();
                living.yHeadRotO = s.head();
                legs.put(living.walkAnimation,
                        Clip.walkAt(samples, walks.computeIfAbsent(key, k -> Clip.walk(samples)), t));
                dress(living, key, t);
                if (s.swing() && !living.swinging) living.swing(InteractionHand.MAIN_HAND);
            }
        });
    }

    /** Plays the sounds that are due, for live viewing. Exports mix their audio separately. */
    public void playSounds(double t) {
        while (nextSound < clip.sounds.size() && clip.sounds.get(nextSound).tick() <= t) {
            Clip.Noise n = clip.sounds.get(nextSound++);
            if (t - n.tick() > 2) continue;
            playingSound = true;
            level.playLocalSound(n.x(), n.y(), n.z(), SoundEvent.createVariableRangeEvent(Identifier.parse(n.event())),
                    SoundSource.valueOf(n.source()), n.volume(), n.pitch(), false);
            playingSound = false;
        }
    }

    private void dress(LivingEntity living, String key, double t) {
        var list = clip.gear.get(key);
        if (list == null) return;
        String items = "";
        for (Clip.Gear g : list) {
            if (g.tick() > t) break;
            items = g.items();
        }
        if (items.equals(worn.put(living, items))) return;
        for (EquipmentSlot slot : EquipmentSlot.values()) living.setItemSlot(slot, ItemStack.EMPTY);
        for (String entry : items.split(",")) {
            int eq = entry.indexOf('=');
            if (eq < 0) continue;
            String id = entry.substring(eq + 1);
            boolean glint = id.endsWith("*");
            if (glint) id = id.substring(0, id.length() - 1);
            ItemStack stack = new ItemStack(BuiltInRegistries.ITEM.getValue(Identifier.parse(id)));
            if (glint) stack.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
            living.setItemSlot(EquipmentSlot.valueOf(entry.substring(0, eq)), stack);
        }
    }

    private Entity create(String key, Clip.Sample s) {
        Entity e;
        if (s.type().equals("minecraft:player")) {
            e = new RemotePlayer(level, new GameProfile(UUID.randomUUID(), s.name()));
            Clip.Skin skin = clip.skins.get(key);
            UUID original = UUID.fromString(key);
            var connection = Minecraft.getInstance().getConnection();
            PlayerInfo info = connection == null ? null : connection.getPlayerInfo(original);
            if (info == null && skin != null && !skin.textures().isEmpty()) {
                Property property = new Property("textures", skin.textures(),
                        skin.signature().isEmpty() ? null : skin.signature());
                info = new PlayerInfo(new GameProfile(original, s.name(),
                        new PropertyMap(ImmutableMultimap.of("textures", property))), false);
            }
            originals.put(e, original);
            if (info != null) infos.put(e, info);
            parts.put(e, skin != null ? skin.parts() : 127);
        } else {
            var type = EntityType.byString(s.type()).orElse(null);
            e = type == null ? null : type.create(level, EntitySpawnReason.LOAD);
        }
        if (e == null) return null;
        e.setId(ids--);
        e.setNoGravity(true);
        e.snapTo(s.x(), s.y(), s.z(), s.yaw(), s.pitch());
        level.addEntity(e);
        return e;
    }

    private void remove(Entity e) {
        level.removeEntity(e.getId(), Entity.RemovalReason.DISCARDED);
    }

    private void set(BlockPos pos, BlockState state) {
        applying = true;
        level.setBlock(pos, state, 19);
        applying = false;
    }

    public void close() {
        ghosts.values().forEach(this::remove);
        ghosts.clear();
        legs.clear();
        real.forEach(this::set);
        active = null;
    }
}
