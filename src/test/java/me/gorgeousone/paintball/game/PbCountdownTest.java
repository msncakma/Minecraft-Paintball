package me.gorgeousone.paintball.game;

import org.bukkit.scheduler.BukkitTask;
import org.junit.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

public class PbCountdownTest {

	@Test
	public void cancelledCallbackCannotTickOrFinishReplacementCountdown() {
		List<Runnable> scheduled = new ArrayList<>();
		List<Integer> ticks = new ArrayList<>();
		List<String> completions = new ArrayList<>();
		PbCountdown countdown = new PbCountdown(ticks::add, () -> completions.add("finished"), tick -> {
			scheduled.add(tick);
			return (BukkitTask) Proxy.newProxyInstance(BukkitTask.class.getClassLoader(), new Class<?>[]{BukkitTask.class},
					(proxy, method, args) -> {
						if (method.getName().equals("cancel")) return null;
						throw new AssertionError(method);
					});
		});

		countdown.start(0);
		countdown.cancel();
		countdown.cancel();
		countdown.start(1);

		scheduled.get(0).run();
		assertTrue(ticks.isEmpty());
		assertTrue(completions.isEmpty());
		Runnable current = scheduled.get(1);
		current.run();
		current.run();
		current.run();
		assertEquals(List.of(1, 0), ticks);
		assertEquals(List.of("finished"), completions);
		assertFalse(countdown.isRunning());
	}
}
