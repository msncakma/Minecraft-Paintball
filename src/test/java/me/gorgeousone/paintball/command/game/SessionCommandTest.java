package me.gorgeousone.paintball.command.game;

import me.gorgeousone.paintball.game.PbLobby;
import me.gorgeousone.paintball.game.PbLobbyHandler;
import org.bukkit.command.CommandSender;
import org.junit.Test;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class SessionCommandTest {
    @Test public void configurationAndLifecycleUseTheirOwnPermissions() {
        PbLobbyHandler lobbies = mock(PbLobbyHandler.class);
        PbLobby lobby = mock(PbLobby.class);
        when(lobbies.getLobby("test")).thenReturn(lobby);
        SessionCommand command = new SessionCommand(lobbies);
        for (int grants = 0; grants < 4; grants++) {
            boolean configure = (grants & 1) != 0;
            boolean moderate = (grants & 2) != 0;
            CommandSender sender = mock(CommandSender.class);
            when(sender.hasPermission("paintball.configure")).thenReturn(configure);
            when(sender.hasPermission("paintball.moderator")).thenReturn(moderate);
            command.execute(sender, new String[]{"configure", "test", "tdm", "0", "8", "5", "30", "1", "2", "3", "10", "preserve"});
            command.execute(sender, new String[]{"start", "test"});
            verify(lobby, times(configure ? 1 : 0)).configure(any(), any());
            verify(lobby, times(moderate ? 1 : 0)).startSession();
            assertEquals(configure, command.getTabList(sender, new String[]{""}).contains("configure"));
            assertEquals(moderate, command.getTabList(sender, new String[]{""}).contains("start"));
            clearInvocations(lobby);
        }
    }
}
