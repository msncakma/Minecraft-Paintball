package me.gorgeousone.paintball.game;

import me.gorgeousone.paintball.Message;
import me.gorgeousone.paintball.equipment.SlotClickEvent;
import me.gorgeousone.paintball.team.TeamType;
import me.gorgeousone.paintball.util.ItemUtil;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;

import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Class to keep track of players that queued for a team and to assign them to the teams when the game starts.
 */
public class TeamQueue {
	
	private final Map<UUID, TeamType> teamQueues;
	
	public TeamQueue() {
		this.teamQueues = new HashMap<>();
	}
	
	public void onQueueForTeam(SlotClickEvent event) {
		togglePreference(event.getPlayer(), TeamType.values()[event.getClickedSlot()]);
	}

	public void togglePreference(Player player, TeamType newTeam) {
		UUID playerId = player.getUniqueId();
		TeamType queuedTeam = teamQueues.getOrDefault(playerId, null);
		
		if (newTeam == queuedTeam) { //I hope it's not possible to queue for team null :D
			Message.TEAM_UNQUEUE.send(player, newTeam.displayName);
		} else {
			Message.TEAM_QUEUE.send(player, newTeam.displayName);
		}
		changeQueuedTeam(player, queuedTeam, newTeam);
	}
	
	private void changeQueuedTeam(Player player, TeamType oldTeam, TeamType newTeam) {
		UUID playerId = player.getUniqueId();
		Inventory inv = player.getInventory();
		
		if (oldTeam != null) {
			ItemUtil.removeMagicGlow(inv.getItem(oldTeam.ordinal()));
			teamQueues.remove(playerId, oldTeam);
		}
		if (oldTeam != newTeam) {
			teamQueues.put(playerId, newTeam);
			ItemUtil.addMagicGlow(inv.getItem(newTeam.ordinal()));
			player.playSound(player.getEyeLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1f, 2f);
		}
	}
	
	public enum Policy { PRESERVE, SHUFFLE, BALANCED }

	public Map<UUID, TeamType> plan(Collection<UUID> players, Policy policy, Map<UUID, TeamType> previous,
	                                GameStats sessionStats) {
		List<UUID> ordered = new LinkedList<>(players);
		ordered.sort(UUID::compareTo);
		if (policy == Policy.SHUFFLE) Collections.shuffle(ordered);
		if (policy == Policy.BALANCED && sessionStats != null) ordered.sort(sessionStats.performanceOrder());

		Map<UUID, TeamType> assignment = new HashMap<>();
		int limit = (players.size() + 1) / 2;
		int ember = 0;
		int ice = 0;

		if (policy == Policy.PRESERVE) {
			for (UUID id : ordered) {
				TeamType preferred = previous.getOrDefault(id, teamQueues.get(id));
				if (preferred == TeamType.EMBER && ember < limit) {
					assignment.put(id, preferred);
					ember++;
				} else if (preferred == TeamType.ICE && ice < limit) {
					assignment.put(id, preferred);
					ice++;
				}
			}
		}
		for (UUID id : ordered) {
			if (assignment.containsKey(id)) continue;
			// Snake through the standings in balanced mode (1/4/5 and 2/3/6).
			boolean emberFirst = policy != Policy.BALANCED || ember % 2 == 0;
			if (ember < ice || (ember == ice && emberFirst)) {
				assignment.put(id, TeamType.EMBER);
				ember++;
			} else {
				assignment.put(id, TeamType.ICE);
				ice++;
			}
		}
		return assignment;
	}

	void clear() {
		teamQueues.clear();
	}

	public void removePlayer(UUID playerId) {
		teamQueues.remove(playerId);
	}
}
