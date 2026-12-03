package me.gorgeousone.paintball.game;

import me.gorgeousone.paintball.arena.PbArena;

import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

/**
 * Class to keep track of the map votes for the next game and to pick the map with the most votes.
 */
public class MapVoting {
	
	private final Map<UUID, PbArena> votes;
	private final Random rng = new Random();
	
	public MapVoting() {
		this.votes = new HashMap<>();
	}
	
	public void toggleVote(UUID playerId, PbArena arena) {
		if (votes.getOrDefault(playerId, null) == arena) {
			votes.remove(playerId);
		} else {
			votes.put(playerId, arena);
		}
	}
	
	public void removeVote(UUID playerId) {
		votes.remove(playerId);
	}

	public PbArena getVote(UUID playerId) {
		return votes.getOrDefault(playerId, null);
	}
	
	public PbArena pickArena(List<PbArena> arenas) {
		votes.values().removeIf(arena -> !arenas.contains(arena));
		if (votes.isEmpty()) {
			return arenas.get(rng.nextInt(arenas.size()));
		}
		Map<PbArena, Integer> voteCounts = new HashMap<>();
		votes.values().forEach(a -> voteCounts.put(a, voteCounts.getOrDefault(a, 0) + 1));
		int maxVotes = Collections.max(voteCounts.values());
		List<PbArena> tiedArenas = new LinkedList<>();
		
		for (PbArena arena : voteCounts.keySet()) {
			if (voteCounts.get(arena) == maxVotes) {
				tiedArenas.add(arena);
			}
		}
		votes.clear();
		return tiedArenas.get(rng.nextInt(tiedArenas.size()));
	}
	
}
