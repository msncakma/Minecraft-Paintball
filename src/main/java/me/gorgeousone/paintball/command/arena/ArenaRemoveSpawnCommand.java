package me.gorgeousone.paintball.command.arena;

import me.gorgeousone.paintball.Message;
import me.gorgeousone.paintball.arena.PbArena;
import me.gorgeousone.paintball.arena.PbArenaHandler;
import me.gorgeousone.paintball.cmdframework.argument.ArgType;
import me.gorgeousone.paintball.cmdframework.argument.ArgValue;
import me.gorgeousone.paintball.cmdframework.argument.Argument;
import me.gorgeousone.paintball.cmdframework.command.ArgCommand;
import me.gorgeousone.paintball.team.TeamType;
import me.gorgeousone.paintball.util.LocationUtil;
import org.bukkit.Location;
import org.bukkit.command.CommandSender;

import java.util.LinkedList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * OP command to remove a spawn point from an arena for a specific team.
 */
public class ArenaRemoveSpawnCommand extends ArgCommand {
	
	private final PbArenaHandler arenaHandler;
	
	public ArenaRemoveSpawnCommand(PbArenaHandler arenaHandler) {
		super("remove-spawn");
		this.addArg(new Argument("arena", ArgType.STRING));
		this.addArg(new Argument("ember|ice|neutral", ArgType.STRING));
		this.addArg(new Argument("spawn index", ArgType.INTEGER));
		
		this.arenaHandler = arenaHandler;
	}
	
	@Override
	protected void executeArgs(CommandSender sender, List<ArgValue> argValues, Set<String> usedFlags) {
		if (argValues.size() != 3) {
			sendUsage(sender);
			return;
		}
		String arenaName = argValues.get(0).get();
		
		if (!arenaHandler.containsArena(arenaName)) {
			Message.ARENA_MISSING.send(sender, arenaName);
			return;
		}
		TeamType teamType;
		String teamName = argValues.get(1).get();
		
		try {
			teamType = teamName.equalsIgnoreCase("neutral") ? null : TeamType.valueOf(teamName.toUpperCase(java.util.Locale.ROOT));
		} catch (IllegalArgumentException e) {
			Message.TEAM_MISSING.send(sender, teamName);
			return;
		}
		PbArena arena = arenaHandler.getArena(arenaName);
		int spawnIndex = argValues.get(2).getInt();
		try {
			Location spawnPos = arena.removeSpawn(teamType, spawnIndex);
			Message.TEAM_SPAWN_REMOVE.send(sender, spawnIndex, teamType == null ? "neutral" : teamType.displayName,
					arenaName, LocationUtil.humanBlockPos(spawnPos));
		} catch (IllegalArgumentException e) {
			sender.sendMessage(e.getMessage());
		}
	}
	
	@Override
	protected List<String> onTabComplete(CommandSender sender, String[] stringArgs) {
		switch (stringArgs.length) {
			case 1:
				return arenaHandler.getArenas().stream().map(PbArena::getName).collect(Collectors.toList());
			case 2:
				return List.of("ember", "ice", "neutral");
			case 3:
				return List.of("1", "2", "3");
		}
		return new LinkedList<>();
	}
}
