package me.gorgeousone.paintball.event;

import me.gorgeousone.paintball.papi.PresentationSnapshots;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerChatEvent;

public class ChatListener implements Listener {
    private final PresentationSnapshots snapshots;

    public ChatListener(PresentationSnapshots snapshots) {
        this.snapshots = snapshots;
    }

    @EventHandler(ignoreCancelled = true)
    public void onPlayerChat(AsyncPlayerChatEvent event) {
        String format = snapshots.value(event.getPlayer().getUniqueId(), "chat_format");
        if (format != null) event.setFormat(format);
    }
}
