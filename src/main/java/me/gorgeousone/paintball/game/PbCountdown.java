package me.gorgeousone.paintball.game;

import org.bukkit.Bukkit;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.function.Consumer;
import java.util.function.Function;

public class PbCountdown {

	private final Function<Runnable, BukkitTask> schedule;
	private final Consumer<Integer> onTick;
	private final Runnable onTimeOut;
	private Tick activeTick;
	private int secondsLeft;

	public PbCountdown(Consumer<Integer> onTick, Runnable onTimeOut, JavaPlugin plugin) {
		this(onTick, onTimeOut, tick -> Bukkit.getScheduler().runTaskTimer(plugin, tick, 0, 20));
	}

	PbCountdown(Consumer<Integer> onTick, Runnable onTimeOut, Function<Runnable, BukkitTask> schedule) {
		this.onTick = onTick;
		this.onTimeOut = onTimeOut;
		this.schedule = schedule;
	}

	public boolean isRunning() {
		return activeTick != null;
	}

	public void start(int seconds) {
		if (isRunning()) return;
		secondsLeft = seconds;
		Tick tick = new Tick();
		tick.task = schedule.apply(tick);
		activeTick = tick;
	}

	public void cancel() {
		if (activeTick != null) {
			Tick tick = activeTick;
			activeTick = null;
			tick.task.cancel();
		}
	}

	public int getSecondsLeft() {
		return secondsLeft;
	}

	private final class Tick implements Runnable {
		private BukkitTask task;

		@Override
		public void run() {
			if (activeTick != this) return;
			onTick.accept(secondsLeft);
			if (activeTick != this) return;

			if (secondsLeft <= 0) {
				cancel();
				onTimeOut.run();
			} else {
				secondsLeft--;
			}
		}
	}
}
