package me.gorgeousone.paintball.game;

import me.gorgeousone.paintball.menu.Presentation;
import org.bukkit.command.CommandSender;

public enum SessionAction {
    START("Oturumu başlat"), PAUSE("Duraklat"), RESUME("Devam et"), STOP("Durdur"), STATUS("Oturum durumu");

    public final String label;

    SessionAction(String label) {
        this.label = label;
    }

    public void execute(CommandSender sender, PbLobby lobby) {
        if (!Presentation.canModerate(sender)) throw new IllegalStateException(Presentation.NO_ACCESS);
        switch (this) {
            case START: lobby.startSession(); break;
            case PAUSE: lobby.pauseSession(); break;
            case RESUME: lobby.resumeSession(); break;
            case STOP: lobby.stopGame(); break;
            case STATUS: Presentation.send(sender, lobby.profileStatus()); break;
        }
        Presentation.send(sender, lobby.sessionStatus());
    }
}
