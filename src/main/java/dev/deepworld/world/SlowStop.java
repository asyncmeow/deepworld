package dev.deepworld.world;

import dev.deepworld.DeepWorld;
import net.minecraft.server.MinecraftServer;

/**
 * Logs what the server thread is doing when stopping takes long. It happened once in testing (5 minutes at "Saving
 * worlds", one core busy) and couldn't be repeated, and a Java debugger can't attach to a server by then.
 */
public final class SlowStop {
	private static final long FIRST_MS = 30_000L;
	private static final long EVERY_MS = 20_000L;
	private static final int REPORTS = 10;

	private SlowStop() {
	}

	/** Starts watching; ends with the server thread. A daemon, so it never keeps the game open itself. */
	public static void watch(MinecraftServer server) {
		Thread serverThread = server.getRunningThread();
		Thread watcher = new Thread(() -> {
			long started = System.currentTimeMillis();
			try {
				serverThread.join(FIRST_MS);
				for (int report = 0; report < REPORTS && serverThread.isAlive(); report++) {
					StringBuilder stack = new StringBuilder();
					for (StackTraceElement frame : serverThread.getStackTrace()) {
						stack.append("\n\tat ").append(frame);
					}
					DeepWorld.LOGGER.warn("Deep World: still stopping after {} s, don't kill it (it may be saving). The server thread is at:{}",
						(System.currentTimeMillis() - started) / 1000L, stack);
					serverThread.join(EVERY_MS);
				}
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
		}, "Deep World slow stop watcher");
		watcher.setDaemon(true);
		watcher.start();
	}
}
