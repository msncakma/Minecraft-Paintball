package me.gorgeousone.paintball.command.game;

import me.gorgeousone.paintball.Message;
import me.gorgeousone.paintball.cmdframework.argument.ArgValue;
import me.gorgeousone.paintball.cmdframework.command.ArgCommand;
import me.gorgeousone.paintball.game.PbLobby;
import me.gorgeousone.paintball.game.PbLobbyHandler;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Command to leave a paintball game and teleport back to the lobby.
 */
public class GameLeaveCommand extends ArgCommand {
	
	private final PbLobbyHandler lobbyHandler;
	
	public GameLeaveCommand(PbLobbyHandler lobbyHandler) {
		super("leave");
		addAlias("ayrıl");
		addAlias("ayril");
		addFlag("-here");
		this.lobbyHandler = lobbyHandler;
	}
	
	@Override
	protected void executeArgs(CommandSender sender, List<ArgValue> argValues, Set<String> usedFlags) {
		Player player = (Player) sender;
		leave(lobbyHandler, player, usedFlags.contains("here"));
	}

	public static void leave(PbLobbyHandler lobbyHandler, Player player, boolean here) {
		UUID playerId = player.getUniqueId();
		boolean cancelledEntry = lobbyHandler.cancelPendingEntry(playerId);
		lobbyHandler.closeMenu(player);
		if (cancelledEntry) {
			player.sendMessage("Paintball katılımı iptal edildi.");
			return;
		}
		PbLobby lobby = lobbyHandler.getLobby(playerId);
		
		if (lobby == null) {
			if (!lobbyHandler.recoverPlayer(player, here)) Message.NOT_IN_LOBBY.send(player);
			return;
		}
		if (here) {
			player.sendMessage("Önce Paintball lobisinden ayrılmak için /pb leave kullan.");
			return;
		}
		lobby.removePlayer(player, true);
	}
}
