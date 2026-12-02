package me.gorgeousone.paintball.command.game;

import me.gorgeousone.paintball.Message;
import me.gorgeousone.paintball.cmdframework.argument.ArgType;
import me.gorgeousone.paintball.cmdframework.argument.ArgValue;
import me.gorgeousone.paintball.cmdframework.argument.Argument;
import me.gorgeousone.paintball.cmdframework.command.ArgCommand;
import me.gorgeousone.paintball.game.PbLobby;
import me.gorgeousone.paintball.game.PbLobbyHandler;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.LinkedList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * OP command to start a paintball game in a lobby before the start timer runs out.
 */
public class GameStartCommand extends ArgCommand {
	
	private final PbLobbyHandler lobbyHandler;
	
	public GameStartCommand(PbLobbyHandler lobbyHandler) {
		super("start");
		this.addArg(new Argument("lobby name", ArgType.STRING).setDefault("~"));
		this.addFlag("-random");
		setPermission("paintball.moderator");
		setPlayerRequired(false);
		
		this.lobbyHandler = lobbyHandler;
	}
	
	@Override
	protected void executeArgs(CommandSender sender, List<ArgValue> argValues, Set<String> usedFlags) {
		if (argValues.size() != 1) {
			sendUsage(sender);
			return;
		}
		String lobbyName = argValues.get(0).get();
		PbLobby lobby;
		
		if (lobbyName.equals("~")) {
			if (!(sender instanceof Player)) {
				sendUsage(sender);
				return;
			}
			Player player = (Player) sender;
			lobby = lobbyHandler.getLobby(player.getUniqueId());
			
			if (lobby == null) {
				Message.LOBBY_NOT_JOINED.send(sender);
				return;
			}
		} else {
			lobby = lobbyHandler.getLobby(lobbyName);
			
			if (lobby == null) {
				Message.LOBBY_MISSING.send(sender, lobbyName);
				return;
			}
		}
		try {
			lobby.startGame(usedFlags.contains("random"));
		} catch (IllegalArgumentException | IllegalStateException e) {
			sender.sendMessage(e.getMessage());
		}
	}
	
	@Override
	protected List<String> onTabComplete(CommandSender sender, String[] stringArgs) {
		if (stringArgs.length > 0 && stringArgs[stringArgs.length - 1].startsWith("-")) {
			return super.onTabComplete(sender, stringArgs);
		}
		if (stringArgs.length == 1) {
			return lobbyHandler.getLobbies().stream().map(PbLobby::getName).collect(Collectors.toList());
		}
		return new LinkedList<>();
	}
}
