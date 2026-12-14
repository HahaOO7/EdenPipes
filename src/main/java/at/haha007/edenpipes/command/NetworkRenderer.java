package at.haha007.edenpipes.command;

import at.haha007.edenpipes.config.EdenConfig;
import at.haha007.edenpipes.index.PackedPos;
import at.haha007.edenpipes.topology.Network;
import at.haha007.edenpipes.topology.TubeClassifier;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.DyeColor;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;
import org.joml.Quaternionf;
import org.joml.Quaternionfc;
import org.joml.Vector3f;
import org.joml.Vector3fc;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/**
 * Debug network outlines (§1.5): one glowing glass BlockDisplay per network
 * node, visible only to the invoking player. Displays are never spawned
 * server-side — the renderer sends ClientboundAddEntity +
 * ClientboundSetEntityData packets (and a remove packet on clear) over the
 * viewer's own connection only, so they cost no entities, tracking or ticks.
 * Colour = node role/kind (see {@link #colorFor}).
 *
 * <p>NMS packet/entity types are reached reflectively (Paper exposes no
 * packet API) and resolved lazily in {@link Nms}, so pure colour logic stays
 * unit-testable without a server. A shape change upstream fails loud with
 * IllegalStateException instead of silently rendering nothing.
 */
public final class NetworkRenderer implements Listener {

    private final Supplier<EdenConfig> config;

    private int maxDisplays() {
        return config.get().maxDisplays();
    }

    private static final float SCALE = 1.02f;

    /** Fake entity ids descend from MAX_VALUE: never collide with server-issued ids. */
    private static final AtomicInteger NEXT_ID = new AtomicInteger(Integer.MAX_VALUE);

    private final Plugin plugin;
    private final Map<UUID, Session> active = new ConcurrentHashMap<>();

    public NetworkRenderer(Plugin plugin, Supplier<EdenConfig> config) {
        this.plugin = plugin;
        this.config = config;
    }

    /** One player's in-flight render: packets built, and ids actually sent to that client. */
    private static final class Session {
        final Set<Integer> shownIds = new LinkedHashSet<>();
        BukkitTask animation;
    }

    /** Pre-built spawn+metadata packets for one fake display. */
    private record FakeDisplay(int id, Object addPacket, Object dataPacket) {
    }

    public boolean isActive(UUID playerId) {
        return active.containsKey(playerId);
    }

    /** Sends a display per node (up to the cap) to the viewer only; returns how many were sent. */
    public int render(Player viewer, World world, Network network) {
        clear(viewer.getUniqueId());
        Session session = new Session();
        active.put(viewer.getUniqueId(), session);
        try {
            Object level = Nms.levelOf(world);
            int count = Math.min(network.size(), maxDisplays());
            for (int i = 0; i < count; i++) {
                long packed = network.position(i);
                int x = PackedPos.x(packed), y = PackedPos.y(packed), z = PackedPos.z(packed);
                Color glow = colorFor(network.kind(i), network.sinkKind(i), i == 0,
                        network.filter(i) != null,
                        TubeClassifier.colorOf(world.getBlockAt(x, y, z).getType()));
                show(viewer, session, buildDisplay(level, x, y, z, glow, SCALE));
            }
        } catch (RuntimeException e) {
            // Unwind: remove any partially-shown displays instead of stranding the session.
            clear(viewer.getUniqueId());
            throw e;
        }
        return session.shownIds.size();
    }

    /**
     * Removes the player's displays (remove-entities packet to that client
     * only); returns how many were removed. Offline players need no packet:
     * their client already discarded the fake entities.
     */
    public int clear(UUID playerId) {
        Session session = active.remove(playerId);
        if (session == null) return 0;
        if (session.animation != null) session.animation.cancel();
        int removed = session.shownIds.size();
        Player viewer = Bukkit.getPlayer(playerId);
        if (viewer != null && removed > 0) {
            int[] ids = session.shownIds.stream().mapToInt(Integer::intValue).toArray();
            Nms.send(viewer, Nms.removeEntitiesPacket(ids));
        }
        return removed;
    }

    public void clearAll() {
        for (UUID playerId : List.copyOf(active.keySet())) clear(playerId);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        // Client is gone; just drop state (no packet to send).
        drop(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent event) {
        drop(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onChangedWorld(PlayerChangedWorldEvent event) {
        drop(event.getPlayer().getUniqueId());
    }

    /** Client discarded every entity (respawn/dimension change/quit): forget ids without a packet. */
    private void drop(UUID playerId) {
        Session session = active.remove(playerId);
        if (session != null && session.animation != null) session.animation.cancel();
    }

    /** Builds (but does not send) the spawn+metadata packets for one fake BlockDisplay. */
    private FakeDisplay buildDisplay(Object level, int x, int y, int z, Color glow, float scale) {
        int id = NEXT_ID.getAndDecrement();
        float outset = (scale - 1f) / 2f;
        Object entity = Nms.newBlockDisplay(level);
        Nms.invoke(entity, "setId", new Class<?>[]{int.class}, id);
        Nms.invoke(entity, "setUUID", new Class<?>[]{UUID.class}, UUID.randomUUID());
        Nms.invoke(entity, "setPos", new Class<?>[]{double.class, double.class, double.class},
                (double) x, (double) y, (double) z);
        Nms.invoke(entity, "setGlowingTag", new Class<?>[]{boolean.class}, true);
        Nms.invoke(entity, "setGlowColorOverride", new Class<?>[]{int.class}, glow.asRGB());
        // Centre the oversized cube on the block cell (display origin is a corner).
        Object transformation = Nms.newTransformation(
                new Vector3f(-outset, -outset, -outset), new Quaternionf(),
                new Vector3f(scale, scale, scale), new Quaternionf());
        Nms.invoke(entity, "setTransformation",
                new Class<?>[]{Nms.transformationClass()}, transformation);
        Nms.invoke(entity, "setBlockState",
                new Class<?>[]{Nms.blockStateClass()}, Nms.glassBlockState());
        List<?> metadata = (List<?>) Nms.invoke(Nms.invoke(entity, "getEntityData", new Class<?>[0]), "packAll", new Class<?>[0]);
        return new FakeDisplay(id,
                Nms.addEntityPacket(id, entity, x, y, z),
                Nms.setEntityDataPacket(id, metadata));
    }

    private void show(Player viewer, Session session, FakeDisplay display) {
        Nms.send(viewer, display.addPacket());
        // Track before the metadata send: if it throws, clear() must still remove this id.
        session.shownIds.add(display.id());
        Nms.send(viewer, display.dataPacket());
    }

    /** Path highlight colour: magenta destination, red blocked, yellow route. */
    static Color pathColor(boolean destination, boolean blocked) {
        if (destination) return Color.fromRGB(0xFF00FF);
        if (blocked) return Color.fromRGB(0xFF2222);
        return Color.fromRGB(0xFFFF00);
    }

    /**
     * Animated route outline for render path: route nodes reveal one by one
     * (3 ticks apart); blocked nodes and destination blocks appear at the end.
     */
    public void renderPath(Player viewer, World world, Network network, List<Integer> path,
                          Set<Integer> destinationSinks, List<Long> destinationBlocks,
                          Set<Integer> blockedNodes) {
        clear(viewer.getUniqueId());
        Session session = new Session();
        active.put(viewer.getUniqueId(), session);
        List<FakeDisplay> steps = new ArrayList<>();
        List<FakeDisplay> extras = new ArrayList<>();
        try {
            Object level = Nms.levelOf(world);
            Set<Long> shownPositions = new HashSet<>();
            Set<Integer> pathNodes = new HashSet<>(path);
            int total = 0;
            int maxDisplays = maxDisplays();
            for (int node : path) {
                if (total >= maxDisplays) break;
                long packed = network.position(node);
                shownPositions.add(packed);
                boolean destination = destinationSinks.contains(node);
                steps.add(buildDisplay(level, PackedPos.x(packed), PackedPos.y(packed), PackedPos.z(packed),
                        pathColor(destination, false), destination ? 1.15f : 1.08f));
                total++;
            }
            for (int node : blockedNodes) {
                if (total >= maxDisplays) break;
                if (pathNodes.contains(node)) continue;
                long packed = network.position(node);
                if (!shownPositions.add(packed)) continue;
                extras.add(buildDisplay(level, PackedPos.x(packed), PackedPos.y(packed), PackedPos.z(packed),
                        pathColor(false, true), 1.08f));
                total++;
            }
            for (long packed : destinationBlocks) {
                if (total >= maxDisplays) break;
                if (!shownPositions.add(packed)) continue;
                extras.add(buildDisplay(level, PackedPos.x(packed), PackedPos.y(packed), PackedPos.z(packed),
                        pathColor(true, false), 1.3f));
                total++;
            }
        } catch (RuntimeException e) {
            // No task scheduled yet: unstrand the session instead of leaking it in active.
            active.remove(viewer.getUniqueId(), session);
            throw e;
        }
        UUID viewerId = viewer.getUniqueId();
        BukkitTask[] taskRef = new BukkitTask[1];
        int[] step = {0};
        taskRef[0] = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            try {
                if (active.get(viewerId) != session) {
                    // Superseded/cleared: the current session (if any) owns the map entry.
                    if (taskRef[0] != null) taskRef[0].cancel();
                    return;
                }
                if (!viewer.isOnline()) {
                    drop(viewerId);
                    return;
                }
                if (step[0] < steps.size()) {
                    show(viewer, session, steps.get(step[0]++));
                } else {
                    for (FakeDisplay extra : extras) show(viewer, session, extra);
                    if (taskRef[0] != null) taskRef[0].cancel();
                    session.animation = null;
                }
            } catch (RuntimeException e) {
                // Stop instead of retrying next tick (would re-send already-shown extras).
                if (taskRef[0] != null) taskRef[0].cancel();
                session.animation = null;
                throw e;
            }
        }, 1L, 3L);
        session.animation = taskRef[0];
    }

    /**
     * Glow colour by role, highest precedence first: source sticky (node 0),
     * sink, sign-filtered piston, then plain kind. Stained glass/pane use the
     * block's actual dye colour.
     */
    static Color colorFor(TubeClassifier.TubeKind kind, Network.SinkKind sink,
                          boolean isSource, boolean filtered, DyeColor dye) {
        if (isSource) return Color.fromRGB(0x55FF55);
        if (sink == Network.SinkKind.PISTON) return Color.fromRGB(0x5555FF);
        if (sink == Network.SinkKind.DROPPER) return Color.fromRGB(0x00E5FF);
        if (filtered) return Color.fromRGB(0xFF5555);
        return switch (kind) {
            case PISTON -> Color.fromRGB(0xFF9500);
            case STICKY_PISTON -> Color.fromRGB(0xC060FF);
            case DROPPER -> Color.fromRGB(0x00E5FF);
            case STAINED_GLASS, STAINED_PANE -> dye.getColor();
            case GLASS, PANE -> Color.fromRGB(0xFFFFFF);
            case SIGN -> Color.fromRGB(0xFF69B4);
            case OTHER -> Color.fromRGB(0x808080);
        };
    }

    /**
     * Reflective NMS access (Paper has no packet API), resolved on first use.
     * All members used are public, so no setAccessible/module flags are needed.
     * The entity objects built here are never added to a level — only their
     * packets leave the server, addressed to one player's connection.
     */
    private static final class Nms {
        private static final Class<?> ENTITY_TYPE = load("net.minecraft.world.entity.EntityType");
        private static final Class<?> BLOCK_DISPLAY_TYPE = load("net.minecraft.world.entity.Display$BlockDisplay");
        /** minecraft:block_display from the built-in registry (EntityType has no static fields any more). */
        private static final Object BLOCK_DISPLAY_ENTITY_TYPE = blockDisplayEntityType();
        private static final Class<?> TRANSFORMATION = load("com.mojang.math.Transformation");
        private static final Class<?> VEC3 = load("net.minecraft.world.phys.Vec3");
        private static final Class<?> PACKET = load("net.minecraft.network.protocol.Packet");
        private static final Class<?> ADD_ENTITY = load("net.minecraft.network.protocol.game.ClientboundAddEntityPacket");
        private static final Class<?> SET_ENTITY_DATA = load("net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket");
        private static final Class<?> REMOVE_ENTITIES = load("net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket");
        private static final Class<?> BLOCKS = load("net.minecraft.world.level.block.Blocks");

        private static Class<?> load(String name) {
            try {
                return Class.forName(name);
            } catch (ClassNotFoundException e) {
                throw new IllegalStateException("NMS class missing (not running on Paper?): " + name, e);
            }
        }

        private static Class<?> transformationClass() {
            return TRANSFORMATION;
        }

        private static Class<?> blockStateClass() {
            try {
                return Class.forName("net.minecraft.world.level.block.state.BlockState");
            } catch (ClassNotFoundException e) {
                throw new IllegalStateException("NMS BlockState class missing", e);
            }
        }

        /** CraftWorld handle (ServerLevel) for creating detached display entities. */
        static Object levelOf(World world) {
            return invoke(world, "getHandle", new Class<?>[0]);
        }

        private static Object blockDisplayEntityType() {
            try {
                Class<?> builtIns = load("net.minecraft.core.registries.BuiltInRegistries");
                Object registry = builtIns.getField("ENTITY_TYPE").get(null);
                Class<?> identifier = load("net.minecraft.resources.Identifier");
                Object id = identifier.getMethod("withDefaultNamespace", String.class)
                        .invoke(null, "block_display");
                Object type = registry.getClass().getMethod("getValue", identifier).invoke(registry, id);
                if (type == null) throw new IllegalStateException("minecraft:block_display not in entity type registry");
                return type;
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("Cannot look up minecraft:block_display entity type", e);
            }
        }

        static Object newBlockDisplay(Object level) {
            try {
                Class<?> levelClass = Class.forName("net.minecraft.world.level.Level");
                Constructor<?> ctor = BLOCK_DISPLAY_TYPE.getConstructor(ENTITY_TYPE, levelClass);
                return ctor.newInstance(BLOCK_DISPLAY_ENTITY_TYPE, level);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("Cannot create detached BlockDisplay entity", e);
            }
        }

        static Object newTransformation(Vector3f translation, Quaternionf leftRotation,
                                        Vector3f scale, Quaternionf rightRotation) {
            try {
                Constructor<?> ctor = TRANSFORMATION.getConstructor(
                        Vector3fc.class, Quaternionfc.class, Vector3fc.class, Quaternionfc.class);
                return ctor.newInstance(translation, leftRotation, scale, rightRotation);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("Cannot construct mojang Transformation", e);
            }
        }

        static Object glassBlockState() {
            try {
                Object glass = BLOCKS.getField("GLASS").get(null);
                return glass.getClass().getMethod("defaultBlockState").invoke(glass);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("Cannot obtain glass BlockState", e);
            }
        }

        /** Explicit-ctor spawn packet: (id, uuid, x, y, z, xRot, yRot, type, data, movement, yHeadRot). */
        static Object addEntityPacket(int id, Object entity, int x, int y, int z) {
            try {
                UUID uuid = (UUID) invoke(entity, "getUUID", new Class<?>[0]);
                Object zeroVec;
                try {
                    zeroVec = VEC3.getField("ZERO").get(null);
                } catch (NoSuchFieldException e) {
                    Constructor<?> vecCtor = VEC3.getConstructor(double.class, double.class, double.class);
                    zeroVec = vecCtor.newInstance(0.0, 0.0, 0.0);
                }
                Constructor<?> ctor = ADD_ENTITY.getConstructor(int.class, UUID.class,
                        double.class, double.class, double.class, float.class, float.class,
                        ENTITY_TYPE, int.class, VEC3, double.class);
                return ctor.newInstance(id, uuid, (double) x, (double) y, (double) z,
                        0f, 0f, BLOCK_DISPLAY_ENTITY_TYPE, 0, zeroVec, 0.0);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("Cannot construct ClientboundAddEntityPacket", e);
            }
        }

        static Object setEntityDataPacket(int id, List<?> metadata) {
            try {
                Constructor<?> ctor = SET_ENTITY_DATA.getConstructor(int.class, List.class);
                return ctor.newInstance(id, metadata);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("Cannot construct ClientboundSetEntityDataPacket", e);
            }
        }

        static Object removeEntitiesPacket(int[] ids) {
            try {
                Constructor<?> ctor = REMOVE_ENTITIES.getConstructor(int[].class);
                return ctor.newInstance((Object) ids);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("Cannot construct ClientboundRemoveEntitiesPacket", e);
            }
        }

        /** Sends one packet over the given player's own connection. */
        static void send(Player viewer, Object packet) {
            try {
                Object handle = invoke(viewer, "getHandle", new Class<?>[0]); // CraftPlayer -> ServerPlayer
                Field connectionField = handle.getClass().getField("connection");
                Object connection = connectionField.get(handle);
                Method send = connection.getClass().getMethod("send", PACKET);
                send.invoke(connection, packet);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("Cannot send packet to " + viewer.getName(), e);
            }
        }

        static Object invoke(Object target, String method, Class<?>[] params, Object... args) {
            try {
                Method m = target.getClass().getMethod(method, params);
                return m.invoke(target, args);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("NMS call failed: " + method + " on "
                        + target.getClass().getName(), e);
            }
        }
    }
}
