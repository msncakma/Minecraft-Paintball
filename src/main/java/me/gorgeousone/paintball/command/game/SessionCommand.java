package me.gorgeousone.paintball.command.game;

import me.gorgeousone.paintball.cmdframework.command.BaseCommand;
import me.gorgeousone.paintball.game.PbLobby;
import me.gorgeousone.paintball.game.PbLobbyHandler;
import me.gorgeousone.paintball.game.RoundRules;
import me.gorgeousone.paintball.game.SessionSettings;
import me.gorgeousone.paintball.game.SessionAction;
import me.gorgeousone.paintball.game.TeamQueue;
import me.gorgeousone.paintball.menu.Presentation;
import org.bukkit.command.CommandSender;

import java.util.List;
import java.util.Locale;

public final class SessionCommand extends BaseCommand {
	private static final List<String> ACTIONS = List.of("start", "pause", "resume", "stop", "status", "configure");
	private final PbLobbyHandler lobbies;

	public SessionCommand(PbLobbyHandler lobbies) {
		super("session");
		setPlayerRequired(false);
		this.lobbies = lobbies;
	}

	@Override
	public boolean passesPermission(CommandSender sender) {
		return Presentation.canConfigure(sender) || Presentation.canModerate(sender);
	}

	private boolean canUse(CommandSender sender, String action) {
		return action.equals("configure") ? Presentation.canConfigure(sender) : Presentation.canModerate(sender);
	}

	@Override
	protected void onCommand(CommandSender sender, String[] args) {
		if (args.length < 2 || !ACTIONS.contains(args[0]) || args.length != (args[0].equals("configure") ? 12 : 2)) {
			sendUsage(sender);
			return;
		}
		if (!canUse(sender, args[0])) {
			sender.sendMessage(Presentation.NO_ACCESS);
			return;
		}
		PbLobby lobby = lobbies.getLobby(args[1]);
		if (lobby == null) {
			sender.sendMessage("Paintball lobisi bulunamadı.");
			return;
		}
		try {
			if (args[0].equals("configure")) {
				configure(lobby, args);
				sender.sendMessage(lobby.profileStatus());
			} else {
				SessionAction.valueOf(args[0].toUpperCase(Locale.ROOT)).execute(sender, lobby);
			}
		} catch (NumberFormatException e) {
			sender.sendMessage("Sınırlar tam sayı olmalı.");
			sendUsage(sender);
		} catch (IllegalArgumentException | IllegalStateException e) {
			sender.sendMessage(e.getMessage());
		}
	}

	private void configure(PbLobby lobby, String[] args) {
		RoundRules.Mode mode;
		TeamQueue.Policy policy;
		try {
			mode = RoundRules.Mode.valueOf(args[2].toUpperCase(Locale.ROOT));
			policy = TeamQueue.Policy.valueOf(args[11].toUpperCase(Locale.ROOT));
		} catch (IllegalArgumentException e) {
			throw new IllegalArgumentException("Mod elimination/tdm/dm, takım politikası preserve/shuffle/balanced olmalı.");
		}
		RoundRules rules = new RoundRules(mode, Integer.parseInt(args[3]), Integer.parseInt(args[4]),
				Integer.parseInt(args[5]), Integer.parseInt(args[6]), Integer.parseInt(args[7]), Integer.parseInt(args[8]));
		lobby.configure(rules, new SessionSettings(Integer.parseInt(args[9]), Integer.parseInt(args[10]), policy));
	}

	@Override
	public String getUsage() {
		return super.getUsage() + " <start|pause|resume|stop|status> <lobi>";
	}

	@Override
	public void sendUsage(CommandSender sender) {
		if (Presentation.canModerate(sender)) super.sendUsage(sender);
		if (Presentation.canConfigure(sender)) {
			sender.sendMessage(super.getUsage() + " configure <lobi> <elimination|tdm|dm> <takım-başı> <kapasite>"
					+ " <skor> <süre-sn> <respawn-sn> <koruma-sn> <tur> <ara-sn> <preserve|shuffle|balanced>");
		}
	}

	@Override
	protected List<String> onTabComplete(CommandSender sender, String[] args) {
		if (args.length == 1) return ACTIONS.stream().filter(action -> canUse(sender, action))
				.collect(java.util.stream.Collectors.toList());
		if (args.length == 0 || !ACTIONS.contains(args[0]) || !canUse(sender, args[0])) return List.of();
		if (args.length == 2) return lobbies.getLobbies().stream().map(PbLobby::getName).collect(java.util.stream.Collectors.toList());
		if (args[0].equals("configure") && args.length == 3) return List.of("elimination", "tdm", "dm");
		if (args[0].equals("configure") && args.length == 12) return List.of("preserve", "shuffle", "balanced");
		return List.of();
	}
}
