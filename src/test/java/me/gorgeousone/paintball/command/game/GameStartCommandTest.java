package me.gorgeousone.paintball.command.game;

import me.gorgeousone.paintball.cmdframework.argument.ArgValue;
import org.bukkit.command.CommandSender;
import org.junit.Test;

import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.*;

public class GameStartCommandTest {
    @Test
    public void randomWithoutLobbyUsesCurrentLobby() {
        RecordingCommand command = new RecordingCommand();
        command.onCommand(sender(), new String[]{"--random"});
        assertEquals("~", command.lobby);
        assertTrue(command.flags.contains("random"));
    }

    @Test
    public void randomAndNamedLobbyWorkInEitherOrder() {
        for (String[] args : new String[][]{{"--random", "arena"}, {"arena", "--random"}}) {
            RecordingCommand command = new RecordingCommand();
            command.onCommand(sender(), args);
            assertEquals("arena", command.lobby);
            assertTrue(command.flags.contains("random"));
        }
    }

    @Test
    public void normalStartDoesNotInheritRandomOption() {
        RecordingCommand command = new RecordingCommand();
        command.onCommand(sender(), new String[]{"--random"});
        command.onCommand(sender(), new String[0]);
        assertEquals("~", command.lobby);
        assertTrue(command.flags.isEmpty());
    }

    private static CommandSender sender() {
        return (CommandSender) Proxy.newProxyInstance(CommandSender.class.getClassLoader(),
                new Class<?>[]{CommandSender.class}, (proxy, method, args) -> null);
    }

    private static class RecordingCommand extends GameStartCommand {
        private String lobby;
        private Set<String> flags;

        RecordingCommand() {
            super(null);
        }

        @Override
        protected void executeArgs(CommandSender sender, List<ArgValue> args, Set<String> flags) {
            lobby = args.get(0).get();
            this.flags = flags;
        }
    }
}
