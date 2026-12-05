package me.gorgeousone.paintball.game;

import me.gorgeousone.paintball.kit.KitType;
import me.gorgeousone.paintball.stats.EventSnapshot;
import me.gorgeousone.paintball.team.TeamType;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Tracks gameplay counters and produces immutable persistence rows.
 */
public class GameStats {
	
	private final HashMap<UUID, KitType> playerGuns;
	private final HashMap<UUID, Integer> shotsFired;
	private final HashMap<UUID, Integer> bulletHits;
	private final HashMap<UUID, Integer> kills;
	private final HashMap<UUID, Integer> deaths;
	private final HashMap<UUID, Integer> revives;
	private final HashMap<UUID, Boolean> isWin;
	private final Map<UUID, Integer> games = new HashMap<>();
	private final Map<UUID, Integer> wins = new HashMap<>();
	private final Map<UUID, Map<String, EventSnapshot.Gun>> aggregateGuns = new HashMap<>();
	
	public GameStats() {
		playerGuns = new HashMap<>();
		shotsFired = new HashMap<>();
		bulletHits = new HashMap<>();
		kills = new HashMap<>();
		deaths = new HashMap<>();
		revives = new HashMap<>();
		isWin = new HashMap<>();
	}
	
	public void addPlayer(UUID playerId, KitType gunType) {
		if (playerGuns.containsKey(playerId)) return;
		playerGuns.put(playerId, gunType);
		shotsFired.put(playerId, 0);
		bulletHits.put(playerId, 0);
		kills.put(playerId, 0);
		deaths.put(playerId, 0);
		revives.put(playerId, 0);
		isWin.put(playerId, false);
	}
	
	public void addGunShot(UUID shooterId) {
		assert playerGuns.containsKey(shooterId);
		shotsFired.merge(shooterId, 1, Integer::sum);
	}
	
	public void addBulletHit(UUID shooterId) {
		assert playerGuns.containsKey(shooterId);
		bulletHits.merge(shooterId, 1, Integer::sum);
	}
	
	public void addKill(UUID shooterId, UUID victimId) {
		assert playerGuns.containsKey(shooterId);
		kills.merge(shooterId, 1, Integer::sum);
		addDeath(victimId);
	}

	public void addDeath(UUID victimId) {
		deaths.merge(victimId, 1, Integer::sum);
	}
	
	public void addRevive(UUID playerId) {
		assert playerGuns.containsKey(playerId);
		revives.merge(playerId, 1, Integer::sum);
	}
	
	public int getKills(UUID playerId) {
		return kills.getOrDefault(playerId, 0);
	}

	public int getDeaths(UUID playerId) {
		return deaths.getOrDefault(playerId, 0);
	}

	Comparator<UUID> performanceOrder() {
		return Comparator.comparingInt(this::getKills).reversed().thenComparingInt(this::getDeaths);
	}

	public List<UUID> rankedPlayers(int limit) {
		return playerGuns.keySet().stream().sorted(performanceOrder().thenComparing(UUID::compareTo))
				.limit(limit).collect(Collectors.toList());
	}

	public int rank(UUID id) {
		return 1 + (int) playerGuns.keySet().stream().filter(other -> performanceOrder().compare(other, id) < 0).count();
	}

	GameStats snapshot() {
		GameStats copy = new GameStats();
		copy.accumulate(this);
		copy.isWin.putAll(isWin);
		return copy;
	}

	void recordCompletedRound(GameStats round) {
		accumulate(round);
		for (UUID id : round.playerGuns.keySet()) {
			games.merge(id, 1, Integer::sum);
			if (Boolean.TRUE.equals(round.isWin.get(id))) wins.merge(id, 1, Integer::sum);
			String gun = round.playerGuns.get(id).name().toLowerCase(Locale.ROOT);
			aggregateGuns.computeIfAbsent(id, ignored -> new HashMap<>()).merge(gun,
					new EventSnapshot.Gun(1, round.shotsFired.get(id), round.bulletHits.get(id)),
					(a, b) -> new EventSnapshot.Gun(a.uses + b.uses, a.shots + b.shots, a.hits + b.hits));
		}
	}

	void accumulate(GameStats round) {
		for (UUID id : round.playerGuns.keySet()) {
			addPlayer(id, round.playerGuns.get(id));
			kills.merge(id, round.getKills(id), Integer::sum);
			deaths.merge(id, round.getDeaths(id), Integer::sum);
			shotsFired.merge(id, round.shotsFired.get(id), Integer::sum);
			bulletHits.merge(id, round.bulletHits.get(id), Integer::sum);
			revives.merge(id, round.revives.get(id), Integer::sum);
		}
	}

	public void setWin(UUID playerId) {
		assert playerGuns.containsKey(playerId);
		isWin.put(playerId, true);
	}
	
	List<EventSnapshot.Participant> persistenceRows(Set<UUID> history, Map<UUID, TeamType> teams,
	                                               Set<UUID> departed, boolean session, boolean completed) {
		return history.stream().sorted().map(id -> {
			TeamType team = teams.get(id);
			KitType kit = playerGuns.get(id);
			int played = session ? games.getOrDefault(id, 0) : completed && kit != null ? 1 : 0;
			int won = session ? wins.getOrDefault(id, 0) : Boolean.TRUE.equals(isWin.get(id)) ? 1 : 0;
			Map<String, EventSnapshot.Gun> guns = Map.of();
			if (session) {
				guns = aggregateGuns.getOrDefault(id, Map.of());
			} else if (kit != null) {
				guns = Map.of(kit.name().toLowerCase(Locale.ROOT), new EventSnapshot.Gun(played,
						shotsFired.get(id), bulletHits.get(id)));
			}
			return new EventSnapshot.Participant(id, team == null ? null : team.name(), departed.contains(id),
					played, won, getKills(id), getDeaths(id), revives.getOrDefault(id, 0), guns);
		}).collect(Collectors.toList());
	}
}
