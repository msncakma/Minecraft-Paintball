package me.gorgeousone.paintball.glow;

import com.comphenix.protocol.PacketType;
import com.comphenix.protocol.ProtocolLibrary;
import com.comphenix.protocol.ProtocolManager;
import com.comphenix.protocol.events.ListenerPriority;
import com.comphenix.protocol.events.NetworkMarker;
import com.comphenix.protocol.events.PacketAdapter;
import com.comphenix.protocol.events.PacketContainer;
import com.comphenix.protocol.events.PacketEvent;
import com.comphenix.protocol.injector.PacketConstructor;
import com.comphenix.protocol.wrappers.WrappedDataValue;
import com.comphenix.protocol.wrappers.WrappedDataWatcher;
import me.gorgeousone.paintball.game.PbLobbyHandler;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.logging.Level;

public final class ProtocolLibGlow implements Runnable {
    private static final PacketType METADATA = PacketType.Play.Server.ENTITY_METADATA;
    private static final PacketType DESTROY = PacketType.Play.Server.ENTITY_DESTROY;
    private static final PacketType SPAWN = PacketType.Play.Server.SPAWN_ENTITY;
    private static final PacketType BUNDLE = PacketType.Play.Server.BUNDLE;

    // Endpoint identity survives a refresh only for the very same Bukkit entity and world.
    private static final class Endpoint {
        final Player player;
        final UUID uuid;
        final int entityId;
        final World world;

        Endpoint(Player player, int entityId) {
            this.player = player;
            this.uuid = player.getUniqueId();
            this.entityId = entityId;
            this.world = player.getWorld();
        }

        boolean current() {
            return player.isOnline() && player.getWorld() == world && player.getEntityId() == entityId
                    && Bukkit.getPlayer(uuid) == player;
        }
    }

    private static final class Snapshot {
        final Map<Integer, Endpoint> entities;
        final Map<Endpoint, GlowPolicy.Member> members;
        final Map<Endpoint, Set<Endpoint>> targetsByViewer;

        Snapshot(Map<Integer, Endpoint> entities, Map<Endpoint, GlowPolicy.Member> members,
                 Map<Endpoint, Set<Endpoint>> targetsByViewer) {
            this.entities = Map.copyOf(entities);
            this.members = Map.copyOf(members);
            this.targetsByViewer = Map.copyOf(targetsByViewer);
        }
    }

    private final JavaPlugin plugin;
    private final PbLobbyHandler lobbies;
    private final Method trackedBy;
    private final ProtocolManager protocol;
    private final MetadataPackets metadata;
    private final PacketAdapter listener;
    private final PacketAdapter monitor;
    private final BukkitTask task;
    private final Map<Map.Entry<Endpoint, Endpoint>, GlowMetadata> flags = new HashMap<>();
    private final Map<PacketEvent, PacketContainer> rewrites = new WeakHashMap<>();
    private final Set<NetworkMarker> deferredBundles = Collections.newSetFromMap(new WeakHashMap<>());
    private Snapshot snapshot = new Snapshot(Map.of(), Map.of(), Map.of());
    private boolean closed;
    private Throwable packetFailure;

    public ProtocolLibGlow(JavaPlugin plugin, PbLobbyHandler lobbies, Method trackedBy) {
        this(plugin, lobbies, trackedBy, ProtocolLibrary.getProtocolManager(), new MetadataPackets());
    }

    ProtocolLibGlow(JavaPlugin plugin, PbLobbyHandler lobbies, Method trackedBy,
                    ProtocolManager protocol, MetadataPackets metadata) {
        this.plugin = plugin;
        this.lobbies = lobbies;
        this.trackedBy = trackedBy;
        this.protocol = protocol;
        this.metadata = metadata;

        // ProtocolLib schedules outbound listeners on the main thread by default. It unwraps
        // bundles after invoking the outer listeners, so register the outer packet as well.
        listener = new PacketAdapter(plugin, ListenerPriority.HIGHEST, METADATA, BUNDLE) {
            @Override
            public void onPacketSending(PacketEvent event) {
                if (!Bukkit.isPrimaryThread() || closed || packetFailure != null || !accepted(event)) return;
                try {
                    intercept(event);
                } catch (RuntimeException | LinkageError e) {
                    packetFailure = e;
                }
            }
        };
        monitor = new PacketAdapter(plugin, ListenerPriority.MONITOR, METADATA, DESTROY, SPAWN, BUNDLE) {
            @Override
            public void onPacketSending(PacketEvent event) {
                if (!Bukkit.isPrimaryThread()) return;
                PacketContainer rewrite = rewrites.remove(event);
                if (event.isCancelled() || !event.isFiltered()) return;
                try {
                    if (event.getPacketType() == BUNDLE) {
                        // 5.4.0 shares the outer network marker with child events, but
                        // does not propagate the outer async marker to those events.
                        Endpoint viewer = awaitsAsyncFilters(event) ? viewer(event) : null;
                        if (viewer != null
                                && (!flags.isEmpty() || snapshot.targetsByViewer.containsKey(viewer))) {
                            deferredBundles.add(event.getNetworkMarker());
                        }
                    } else if (accepted(event)) {
                        observe(event, rewrite);
                    }
                } catch (RuntimeException | LinkageError e) {
                    packetFailure = e;
                }
            }
        };
        protocol.addPacketListener(listener);
        try {
            protocol.addPacketListener(monitor);
            task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 1L, 1L);
        } catch (RuntimeException | LinkageError e) {
            protocol.removePacketListener(listener);
            protocol.removePacketListener(monitor);
            throw e;
        }
        plugin.getLogger().info("Takım arkadaşı parlaması etkin (ProtocolLib 5.4.0).");
    }

    private GlowPolicy.Member member(Endpoint endpoint) {
        if (endpoint.player.getGameMode() == GameMode.SPECTATOR) return null;
        return GlowPolicy.member(lobbies.getLobby(endpoint.uuid), endpoint.uuid, endpoint.player.isDead());
    }

    @SuppressWarnings("unchecked")
    private Set<Player> trackers(Endpoint target) {
        try {
            return (Set<Player>) trackedBy.invoke(target.player);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Paper entity tracking lookup failed", e);
        }
    }

    private boolean visible(Endpoint viewer, Endpoint target) {
        return viewer != target && viewer.world == target.world && viewer.current() && target.current()
                && viewer.player.canSee(target.player);
    }

    private boolean eligible(Endpoint viewer, Endpoint target) {
        if (closed || !snapshot.targetsByViewer.getOrDefault(viewer, Set.of()).contains(target)) return false;
        // Match the captured round and membership against live ownership before writing a packet.
        return snapshot.members.get(viewer).matches(member(viewer))
                && snapshot.members.get(target).matches(member(target));
    }

    private static boolean awaitsAsyncFilters(PacketEvent event) {
        return event.getAsyncMarker() != null && !event.getAsyncMarker().isAsyncCancelled();
    }

    private boolean accepted(PacketEvent event) {
        // MONITOR precedes async dispatch in ProtocolLib 5.4.0.
        return !event.isCancelled() && !awaitsAsyncFilters(event)
                && !deferredBundles.contains(NetworkMarker.getNetworkMarker(event));
    }

    private Endpoint viewer(PacketEvent event) {
        Player recipient = event.getPlayer();
        if (recipient == null) return null;
        Endpoint viewer = snapshot.entities.get(recipient.getEntityId());
        return viewer != null && viewer.player == recipient && viewer.current() ? viewer : null;
    }

    private Endpoint target(PacketContainer packet) {
        Integer id = metadata.entityId(packet);
        return id == null ? null : snapshot.entities.get(id);
    }

    private void intercept(PacketEvent event) {
        Endpoint viewer = viewer(event);
        if (viewer == null || !snapshot.targetsByViewer.containsKey(viewer)) return;
        PacketContainer packet = event.getPacket();
        if (event.getPacketType() == BUNDLE) {
            if (snapshot.members.get(viewer).matches(member(viewer))) event.setPacket(packet.shallowClone());
            return;
        }

        Endpoint target = target(packet);
        if (target == null || !eligible(viewer, target) || !visible(viewer, target)
                || !trackers(target).contains(viewer.player)) return;
        PacketContainer rewrite = metadata.addGlow(packet, target.entityId);
        if (rewrite != packet) {
            event.setPacket(rewrite);
            rewrites.put(event, rewrite);
        }
    }

    private void observe(PacketEvent event, PacketContainer rewrite) {
        PacketContainer packet = event.getPacket();
        Endpoint viewer = viewer(event);
        if (viewer == null || (flags.isEmpty() && !snapshot.targetsByViewer.containsKey(viewer))) return;

        PacketType type = event.getPacketType();
        if (type == DESTROY) {
            List<Integer> ids = metadata.destroyedIds(packet);
            if (ids != null) {
                for (int id : ids) {
                    Endpoint target = snapshot.entities.get(id);
                    if (target != null) flags.remove(Map.entry(viewer, target));
                }
            }
            return;
        }

        Endpoint target = target(packet);
        if (target == null) return;
        Map.Entry<Endpoint, Endpoint> pair = Map.entry(viewer, target);
        if (type == SPAWN) {
            if (target.uuid.equals(packet.getUUIDs().readSafely(0))) flags.remove(pair);
            return;
        }
        boolean eligible = eligible(viewer, target) && visible(viewer, target);
        GlowMetadata state = flags.get(pair);
        boolean rewritten = rewrite != null && rewrite == packet;
        if (!rewritten && state == null && !eligible) return;
        Byte sent = metadata.flags(packet);
        if (sent == null) return;
        recordFlags(pair, rewritten ? GlowMetadata.withoutGlow(sent) : sent, sent, eligible);
    }

    private void recordFlags(Map.Entry<Endpoint, Endpoint> pair, byte original, byte sent, boolean eligible) {
        GlowMetadata state = flags.computeIfAbsent(pair, ignored -> new GlowMetadata());
        state.accepted(original, sent);
        if (!eligible && !state.isInjected()) flags.remove(pair);
    }

    private void refresh() {
        Map<Integer, Endpoint> entities = new HashMap<>();
        Map<Endpoint, GlowPolicy.Member> members = new HashMap<>();
        for (Player player : Bukkit.getOnlinePlayers()) {
            int id = player.getEntityId();
            Endpoint existing = snapshot.entities.get(id);
            Endpoint endpoint = existing != null && existing.player == player && existing.world == player.getWorld()
                    ? existing : new Endpoint(player, id);
            entities.put(id, endpoint);
            GlowPolicy.Member member = member(endpoint);
            if (member != null) members.put(endpoint, member);
        }

        Map<Endpoint, Set<Endpoint>> targets = new HashMap<>();
        Map<Endpoint, Set<Player>> tracking = new HashMap<>();
        for (Map.Entry<Endpoint, GlowPolicy.Member> entry : members.entrySet()) {
            Endpoint target = entry.getKey();
            for (Player player : tracking.computeIfAbsent(target, this::trackers)) {
                Endpoint viewer = entities.get(player.getEntityId());
                if (viewer != null && viewer.player == player
                        && GlowPolicy.teammates(members.get(viewer), entry.getValue()) && visible(viewer, target)) {
                    targets.computeIfAbsent(viewer, ignored -> new HashSet<>()).add(target);
                }
            }
        }
        targets.replaceAll((viewer, trackedTargets) -> Set.copyOf(trackedTargets));
        snapshot = new Snapshot(entities, members, targets);

        Set<Map.Entry<Endpoint, Endpoint>> pairs = new HashSet<>(flags.keySet());
        targets.forEach((viewer, trackedTargets) -> trackedTargets.forEach(target -> pairs.add(Map.entry(viewer, target))));
        for (Map.Entry<Endpoint, Endpoint> pair : pairs) {
            Endpoint viewer = pair.getKey();
            Endpoint target = pair.getValue();
            if (entities.get(viewer.entityId) != viewer || entities.get(target.entityId) != target) {
                flags.remove(pair);
                continue;
            }
            boolean eligible = eligible(viewer, target);
            GlowMetadata state = flags.get(pair);
            if (!eligible && state != null && !state.isInjected()) {
                flags.remove(pair);
                continue;
            }
            if (!visible(viewer, target) || !tracking.computeIfAbsent(target, this::trackers).contains(viewer.player)) {
                flags.remove(pair);
                continue;
            }
            reconcile(pair, eligible);
        }
    }

    private void reconcile(Map.Entry<Endpoint, Endpoint> pair, boolean eligible) {
        Endpoint viewer = pair.getKey();
        Endpoint target = pair.getValue();
        GlowMetadata state = flags.get(pair);
        if (state != null && state.isInjected() == eligible) return;
        if (!eligible && state == null) return;
        if (state == null) state = new GlowMetadata();

        if (!visible(viewer, target) || !trackers(target).contains(viewer.player)) return;
        if (eligible && !eligible(viewer, target)) return;
        Byte original = state.original();
        if (original == null) original = metadata.serverFlags(target.player);
        if (original == null) return;
        byte baseline = original;
        Byte sent = state.refresh(eligible, baseline);
        if (sent == null) return;

        PacketContainer packet = metadata.create(target.entityId, sent);
        flags.put(pair, state);
        // Bypass mutable filters so the explicit restore cannot be cancelled by them.
        protocol.sendServerPacket(viewer.player, packet, false);
        // A monitor can synchronously trigger a destroy during send.
        if (flags.get(pair) == state) recordFlags(pair, baseline, sent, eligible);
    }

    static final class MetadataPackets {
        private final WrappedDataWatcher.Serializer byteSerializer = WrappedDataWatcher.Registry.get(Byte.class);
        // The 1.20.4 metadata packet is a record. Copy through its canonical constructor.
        private final PacketConstructor constructor = PacketConstructor.DEFAULT.withUnwrappers(List.of())
                .withPacket(METADATA, new Object[]{int.class, List.class});

        Integer entityId(PacketContainer packet) {
            return packet.getIntegers().readSafely(0);
        }

        List<Integer> destroyedIds(PacketContainer packet) {
            return packet.getIntLists().readSafely(0);
        }

        PacketContainer addGlow(PacketContainer packet, int entityId) {
            List<WrappedDataValue> values = packet.getDataValueCollectionModifier().readSafely(0);
            int position = flagsPosition(values);
            if (position < 0) return packet;
            WrappedDataValue value = values.get(position);
            byte original = (Byte) value.getRawValue();
            byte sent = GlowMetadata.outgoing(original, true);
            if (sent == original) return packet;
            WrappedDataValue replacement = new WrappedDataValue(0, value.getSerializer(), sent);
            return create(entityId, GlowMetadata.replaceFlags(values, position, replacement));
        }

        Byte flags(PacketContainer packet) {
            List<WrappedDataValue> values = packet.getDataValueCollectionModifier().readSafely(0);
            int position = flagsPosition(values);
            return position < 0 ? null : (Byte) values.get(position).getRawValue();
        }

        private int flagsPosition(List<WrappedDataValue> values) {
            return values == null ? -1
                    : GlowMetadata.flagsPosition(values, WrappedDataValue::getIndex, WrappedDataValue::getRawValue);
        }

        Byte serverFlags(Player player) {
            return WrappedDataWatcher.getEntityWatcher(player).getByte(0);
        }

        PacketContainer create(int entityId, byte flags) {
            return create(entityId, List.of(new WrappedDataValue(0, byteSerializer, flags)));
        }

        private PacketContainer create(int entityId, List<WrappedDataValue> data) {
            List<Object> handles = new ArrayList<>(data.size());
            for (WrappedDataValue value : data) handles.add(value.getHandle());
            return constructor.createPacket(entityId, handles);
        }
    }

    private void tick() {
        if (closed) return;
        if (packetFailure != null) {
            plugin.getLogger().log(Level.WARNING, "Takım arkadaşı parlaması durduruldu.", packetFailure);
            run();
            return;
        }
        try {
            refresh();
        } catch (RuntimeException | LinkageError e) {
            plugin.getLogger().log(Level.WARNING, "Takım arkadaşı parlaması durduruldu.", e);
            run();
        }
    }

    @Override
    public void run() {
        if (closed) return;
        closed = true;
        task.cancel();
        try {
            for (Map.Entry<Endpoint, Endpoint> pair : Set.copyOf(flags.keySet())) {
                try {
                    reconcile(pair, false);
                } catch (RuntimeException | LinkageError e) {
                    plugin.getLogger().log(Level.WARNING, "Takım arkadaşı parlaması geri alınamadı.", e);
                }
            }
        } finally {
            try {
                protocol.removePacketListener(listener);
                protocol.removePacketListener(monitor);
            } catch (RuntimeException | LinkageError e) {
                plugin.getLogger().log(Level.WARNING, "Takım arkadaşı parlaması dinleyicisi kaldırılamadı.", e);
            } finally {
                flags.clear();
                rewrites.clear();
                deferredBundles.clear();
                snapshot = new Snapshot(Map.of(), Map.of(), Map.of());
            }
        }
    }
}
