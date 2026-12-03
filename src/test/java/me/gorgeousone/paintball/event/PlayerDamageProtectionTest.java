package me.gorgeousone.paintball.event;

import me.gorgeousone.paintball.game.PbLobby;
import me.gorgeousone.paintball.game.PbLobbyHandler;
import org.bukkit.entity.Player;
import org.bukkit.entity.Snowball;
import org.bukkit.event.EventException;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.RegisteredListener;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class PlayerDamageProtectionTest {

	@Test
	public void normalPriorityLetsEarlierGuardWarnForOwnedVictim() throws Exception {
		Fixture f = new Fixture();
		EntityDamageEvent damage = f.projectileDamage(f.participant);

		f.dispatch(damage, EventPriority.NORMAL);

		assertEquals(1, f.guard.warnings);
		assertTrue(damage.isCancelled());
	}

	@Test
	public void ownedParticipantAndSpectatorProjectileDamageIsCancelledBeforeGuard() throws Exception {
		Fixture f = new Fixture();

		for (Player victim : List.of(f.participant, f.spectator)) {
			EntityDamageEvent damage = f.projectileDamage(victim);
			f.dispatch(damage);
			assertEquals(0, f.guard.warnings);
			assertTrue(damage.isCancelled());
		}

		assertEquals(EventPriority.LOWEST, Fixture.DAMAGE_HANDLER.priority());
	}

	@Test
	public void guardStillProtectsVictimsOutsidePaintballMembership() throws Exception {
		Fixture f = new Fixture();
		Player outsider = f.player();
		Player pending = f.player();
		when(f.lobbies.getLobby(pending.getUniqueId())).thenReturn(f.lobby);

		for (Player victim : List.of(outsider, pending)) {
			EntityDamageEvent damage = f.projectileDamage(victim);
			f.dispatch(damage);
			assertTrue(damage.isCancelled());
		}

		assertEquals(2, f.guard.warnings);
	}

	@Test
	public void customDamageRemainsAllowedForParticipantAndCancelledForSpectator() throws Exception {
		Fixture f = new Fixture();
		EntityDamageEvent participantDamage = new EntityDamageEvent(f.participant, DamageCause.CUSTOM, 2);
		EntityDamageEvent spectatorDamage = new EntityDamageEvent(f.spectator, DamageCause.CUSTOM, 2);

		f.dispatch(participantDamage);
		f.dispatch(spectatorDamage);

		assertFalse(participantDamage.isCancelled());
		assertTrue(spectatorDamage.isCancelled());
		assertEquals(0, f.guard.warnings);
	}

	private static class Fixture {
		static final EventHandler DAMAGE_HANDLER = damageHandler();

		final PbLobbyHandler lobbies = mock(PbLobbyHandler.class);
		final PbLobby lobby = mock(PbLobby.class);
		final PlayerListener listener = new PlayerListener(null, lobbies, null);
		final Plugin plugin = mock(Plugin.class);
		final PvpGuard guard = new PvpGuard();
		final Player participant = member(false);
		final Player spectator = member(true);
		final Player shooter = member(false);
		final Snowball projectile = mock(Snowball.class);

		Fixture() {
			when(projectile.getShooter()).thenReturn(shooter);
		}

		private static EventHandler damageHandler() {
			try {
				return PlayerListener.class.getMethod("onPlayerDamage", EntityDamageEvent.class)
						.getAnnotation(EventHandler.class);
			} catch (NoSuchMethodException e) {
				throw new AssertionError(e);
			}
		}

		Player player() {
			Player player = mock(Player.class);
			when(player.getUniqueId()).thenReturn(UUID.randomUUID());
			return player;
		}

		Player member(boolean spectating) {
			Player player = player();
			UUID id = player.getUniqueId();
			when(lobbies.getLobby(id)).thenReturn(lobby);
			when(lobby.hasPlayer(id)).thenReturn(true);
			when(lobby.isSpectating(id)).thenReturn(spectating);
			return player;
		}

		EntityDamageEvent projectileDamage(Player victim) {
			return new EntityDamageByEntityEvent(projectile, victim, DamageCause.PROJECTILE, 0);
		}

		void dispatch(EntityDamageEvent damage) throws EventException {
			dispatch(damage, DAMAGE_HANDLER.priority());
		}

		void dispatch(EntityDamageEvent damage, EventPriority paintballPriority) throws EventException {
			RegisteredListener protection = new RegisteredListener(guard,
					(ignored, event) -> guard.onDamage((EntityDamageEvent) event),
					EventPriority.NORMAL, plugin, true);
			RegisteredListener paintball = new RegisteredListener(listener,
					(ignored, event) -> listener.onPlayerDamage((EntityDamageEvent) event),
					paintballPriority, plugin, DAMAGE_HANDLER.ignoreCancelled());

			// Stable sorting preserves registration order for equal priorities.
			List<RegisteredListener> handlers = new ArrayList<>(List.of(protection, paintball));
			handlers.sort(Comparator.comparingInt(handler -> handler.getPriority().getSlot()));
			for (RegisteredListener handler : handlers) {
				handler.callEvent(damage);
			}
		}
	}

	private static class PvpGuard implements Listener {
		int warnings;

		void onDamage(EntityDamageEvent damage) {
			if (!(damage instanceof EntityDamageByEntityEvent) || !(damage.getEntity() instanceof Player)) {
				return;
			}
			EntityDamageByEntityEvent hit = (EntityDamageByEntityEvent) damage;
			if (hit.getDamager() instanceof Snowball
					&& ((Snowball) hit.getDamager()).getShooter() instanceof Player) {
				warnings++;
				damage.setCancelled(true);
			}
		}
	}
}
