package loom.client.play;

import java.util.Set;
import loom.client.Option;
import loom.client.Options;
import loom.client.Servers;
import loom.client.WorldData;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;

/** Goes back to the server after the connection was lost. */
public final class Again {
	private static final Option ON = Options.get("again"), TRIES = Options.get("again.tries"), WAIT = Options.get("again.wait"), KICK = Options.get("again.kick");
	/** What Minecraft says when nobody sent the player away. */
	private static final Set<String> LOST = Set.of("disconnect.timeout", "disconnect.lost", "disconnect.endOfStream", "disconnect.closed", "disconnect.genericReason", "disconnect.overflow", "multiplayer.disconnect.server_shutdown", "multiplayer.disconnect.slow_login");
	private static int tries;
	private static long at;
	private static boolean wasIn;

	private Again() { }

	/** Returns whether a new try comes. Called once per broken connection. */
	public static boolean start(Component reason) {
		// Somebody who was in for a while had a working connection, so the counting starts again.
		if (wasIn && WorldData.seconds() > 30) tries = 0;
		wasIn = false;
		if (!ON.active() || Servers.last() == null || !(lost(reason) || KICK.active()) || tries >= TRIES.get()) {
			tries = 0;
			return false;
		}
		at = System.nanoTime() + (long) (WAIT.get() * Math.pow(2, Math.min(tries, 5)) * 1e9);
		tries++;
		return true;
	}
	public static void in() {
		wasIn = true;
	}
	public static boolean lost(Component reason) {
		return reason.getContents() instanceof TranslatableContents t && LOST.contains(t.getKey());
	}
	public static int seconds() {
		return (int) Math.max(0, Math.ceilDiv(at - System.nanoTime(), 1_000_000_000L));
	}
	public static String text() {
		return "Connecting again in " + seconds() + " s  (" + tries + " of " + Math.round(TRIES.get()) + ")";
	}
	public static void stop() {
		tries = 0;
	}
}
