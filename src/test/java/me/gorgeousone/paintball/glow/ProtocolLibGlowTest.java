package me.gorgeousone.paintball.glow;

import com.comphenix.protocol.PacketType;
import com.comphenix.protocol.ProtocolManager;
import com.comphenix.protocol.events.ListenerPriority;
import com.comphenix.protocol.events.PacketAdapter;
import com.comphenix.protocol.events.PacketEvent;
import com.comphenix.protocol.events.PacketListener;
import com.comphenix.protocol.utility.ClassSource;
import com.comphenix.protocol.utility.MinecraftReflection;
import me.gorgeousone.paintball.game.PbGame;
import me.gorgeousone.paintball.game.PbLobby;
import me.gorgeousone.paintball.game.PbLobbyHandler;
import me.gorgeousone.paintball.game.RoundRules;
import me.gorgeousone.paintball.team.PbTeam;
import me.gorgeousone.paintball.team.TeamType;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scheduler.BukkitTask;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class ProtocolLibGlowTest {
    private static final byte FLAGS = (byte) 0x83;
    private static final byte GLOWING = (byte) 0xC3;
    private static final byte CANCELLED_FLAGS = 0x01;

    public interface TrackedPlayer extends Player {
        Set<Player> getTrackedBy();
    }

    private final JavaPlugin plugin = mock(JavaPlugin.class);
    private final BukkitScheduler scheduler = mock(BukkitScheduler.class);
    private final PbLobbyHandler lobbies = mock(PbLobbyHandler.class);
    private final ProtocolManager protocol = mock(ProtocolManager.class);
    private final ProtocolLibGlow.MetadataPackets metadata = mock(ProtocolLibGlow.MetadataPackets.class);
    private final World world = mock(World.class);
    private final List<TrackedPlayer> players = new ArrayList<>();
    private MockedStatic<Bukkit> bukkit;
    private PacketListener highest;
    private PacketListener monitor;
    private Runnable tick;
    private ProtocolLibGlow adapter;

    @Before
    public void installAdapter() throws ReflectiveOperationException {
        bukkit = mockStatic(Bukkit.class);
        bukkit.when(Bukkit::getVersion).thenReturn("Paper (MC: 1.20.4)");
        bukkit.when(Bukkit::isPrimaryThread).thenReturn(true);
        bukkit.when(Bukkit::getOnlinePlayers).thenAnswer(call -> players);
        bukkit.when(Bukkit::getScheduler).thenReturn(scheduler);
        when(plugin.getLogger()).thenReturn(Logger.getAnonymousLogger());
        BukkitTask task = mock(BukkitTask.class);
        when(scheduler.runTaskTimer(eq(plugin), any(Runnable.class), eq(1L), eq(1L)))
                .thenReturn(task);
        // PacketType initializes a legacy sign-packet lookup even on modern versions.
        // Give it an empty NMS class source for this server-free test.
        Field nms = MinecraftReflection.class.getDeclaredField("minecraftPackage");
        nms.setAccessible(true);
        Constructor<?> cachedPackage = nms.getType().getDeclaredConstructor(String.class, ClassSource.class);
        cachedPackage.setAccessible(true);
        Object previous = nms.get(null);
        nms.set(null, cachedPackage.newInstance("net.minecraft", ClassSource.empty()));
        try {
            adapter = new ProtocolLibGlow(plugin, lobbies, TrackedPlayer.class.getMethod("getTrackedBy"),
                    protocol, metadata);
        } finally {
            nms.set(null, previous);
        }
        ArgumentCaptor<PacketListener> listeners = ArgumentCaptor.forClass(PacketListener.class);
        verify(protocol, times(2)).addPacketListener(listeners.capture());
        highest = listeners.getAllValues().get(0);
        monitor = listeners.getAllValues().get(1);
        assertEquals(ListenerPriority.HIGHEST, highest.getSendingWhitelist().getPriority());
        assertEquals(ListenerPriority.MONITOR, monitor.getSendingWhitelist().getPriority());
        ArgumentCaptor<Runnable> scheduled = ArgumentCaptor.forClass(Runnable.class);
        verify(scheduler).runTaskTimer(eq(plugin), scheduled.capture(), eq(1L), eq(1L));
        tick = scheduled.getValue();
    }

    @After
    public void closeBukkitMock() {
        if (bukkit != null) bukkit.close();
    }

    @Test
    public void cancelledFlagsAfterRoundEndStillRestoreOnRefresh() {
        assertRestoreAfterCancelledFlags(tick);
    }

    @Test
    public void cancelledFlagsAfterRoundEndStillRestoreOnShutdown() {
        assertRestoreAfterCancelledFlags(adapter);
    }

    @Test
    public void hubMetadataAndDestroyTrafficRetainNoPairsOrTrackingWork() throws ReflectiveOperationException {
        for (int id = 1; id <= 12; id++) player(id);
        tick.run();

        for (TrackedPlayer viewer : players) {
            for (TrackedPlayer target : players) {
                if (viewer == target) continue;
                int id = target.getEntityId();
                when(metadata.entityId(null)).thenReturn(id);
                when(metadata.destroyedIds(null)).thenReturn(List.of(id));
                dispatch(event(viewer, PacketType.Play.Server.ENTITY_METADATA), null);
                dispatch(event(viewer, PacketType.Play.Server.ENTITY_DESTROY), null);
            }
        }
        tick.run();

        assertEquals(0, retainedPairs());
        for (TrackedPlayer player : players) verify(player, never()).getTrackedBy();
        verify(metadata, never()).flags(any());
        verify(protocol, never()).sendServerPacket(any(), any(), anyBoolean());
    }

    @Test
    public void acceptedDestroyAndLossOfTrackingDropOwnedPairs() throws ReflectiveOperationException {
        TrackedPlayer viewer = player(1);
        TrackedPlayer target = player(2);
        liveTeammates(viewer, target);
        tick.run();
        assertEquals(1, retainedPairs());

        int targetEntityId = target.getEntityId();
        when(metadata.destroyedIds(null)).thenReturn(List.of(targetEntityId));
        dispatch(event(viewer, PacketType.Play.Server.ENTITY_DESTROY), null);
        assertEquals(0, retainedPairs());
        when(target.getTrackedBy()).thenReturn(Set.of());
        tick.run();
        assertEquals(0, retainedPairs());

        when(target.getTrackedBy()).thenReturn(Set.of(viewer));
        tick.run();
        assertEquals(1, retainedPairs());
        when(target.getTrackedBy()).thenReturn(Set.of());
        tick.run();
        assertEquals(0, retainedPairs());
        verify(protocol, times(2)).sendServerPacket(viewer, null, false);
    }

    @Test
    public void acceptedExternalGlowReleasesOwnershipForThatRecipient() throws ReflectiveOperationException {
        TrackedPlayer viewer = player(1);
        TrackedPlayer target = player(2);
        PbGame game = liveTeammates(viewer, target);
        tick.run();

        when(game.canAttack(target.getUniqueId())).thenReturn(false);
        int targetEntityId = target.getEntityId();
        when(metadata.entityId(null)).thenReturn(targetEntityId);
        when(metadata.flags(null)).thenReturn((byte) 0x47);
        dispatch(event(viewer, PacketType.Play.Server.ENTITY_METADATA), null);

        assertEquals(0, retainedPairs());
        adapter.run();
        verify(protocol).sendServerPacket(viewer, null, false);
    }

    private void assertRestoreAfterCancelledFlags(Runnable finish) {
        TrackedPlayer viewer = player(1);
        TrackedPlayer target = player(2);
        PbGame game = liveTeammates(viewer, target);
        tick.run();
        verify(metadata).create(target.getEntityId(), GLOWING);
        verify(protocol).sendServerPacket(viewer, null, false);

        when(game.canAttack(target.getUniqueId())).thenReturn(false);
        int targetEntityId = target.getEntityId();
        when(metadata.entityId(null)).thenReturn(targetEntityId);
        when(metadata.flags(null)).thenReturn(CANCELLED_FLAGS);
        PacketListener canceller = new PacketAdapter(plugin, ListenerPriority.HIGHEST,
                PacketType.Play.Server.ENTITY_METADATA) {
            @Override
            public void onPacketSending(PacketEvent event) {
                event.setCancelled(true);
            }
        };
        dispatch(event(viewer, PacketType.Play.Server.ENTITY_METADATA), canceller);

        finish.run();
        verify(metadata).create(target.getEntityId(), FLAGS);
        verify(metadata, never()).create(target.getEntityId(), CANCELLED_FLAGS);
        verify(protocol, times(2)).sendServerPacket(viewer, null, false);
        verify(protocol, never()).sendServerPacket(eq(target), any(), anyBoolean());
    }

    private void dispatch(PacketEvent event, PacketListener laterHighest) {
        highest.onPacketSending(event);
        if (laterHighest != null) laterHighest.onPacketSending(event);
        event.setReadOnly(true);
        monitor.onPacketSending(event);
    }

    private PacketEvent event(Player viewer, PacketType type) {
        // The wire codec is stubbed. Use the real event's cancellation and read-only behavior.
        return new PacketEvent(this) {
            @Override
            public Player getPlayer() {
                return viewer;
            }

            @Override
            public PacketType getPacketType() {
                return type;
            }
        };
    }

    private TrackedPlayer player(int entityId) {
        TrackedPlayer player = mock(TrackedPlayer.class);
        UUID uuid = UUID.randomUUID();
        when(player.getUniqueId()).thenReturn(uuid);
        when(player.getEntityId()).thenReturn(entityId);
        when(player.getWorld()).thenReturn(world);
        when(player.isOnline()).thenReturn(true);
        bukkit.when(() -> Bukkit.getPlayer(uuid)).thenReturn(player);
        players.add(player);
        return player;
    }

    private PbGame liveTeammates(TrackedPlayer viewer, TrackedPlayer target) {
        PbLobby lobby = mock(PbLobby.class);
        PbGame game = mock(PbGame.class);
        PbTeam team = mock(PbTeam.class);
        when(lobby.getGame()).thenReturn(game);
        when(game.getRules()).thenReturn(RoundRules.defaults());
        when(team.getType()).thenReturn(TeamType.EMBER);
        for (Player player : List.of(viewer, target)) {
            UUID id = player.getUniqueId();
            when(lobbies.getLobby(id)).thenReturn(lobby);
            when(game.canAttack(id)).thenReturn(true);
            when(game.getTeam(id)).thenReturn(team);
            when(lobby.getMembership(id)).thenReturn(new Object());
        }
        when(viewer.getTrackedBy()).thenReturn(Set.of());
        when(target.getTrackedBy()).thenReturn(Set.of(viewer));
        when(viewer.canSee(target)).thenReturn(true);
        when(metadata.serverFlags(target)).thenReturn(FLAGS);
        return game;
    }

    private int retainedPairs() throws ReflectiveOperationException {
        Field flags = ProtocolLibGlow.class.getDeclaredField("flags");
        flags.setAccessible(true);
        return ((Map<?, ?>) flags.get(adapter)).size();
    }
}
