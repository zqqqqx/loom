package loom.client;

import net.minecraft.client.Minecraft;

public final class Zoom {
	private static final Option ON = Options.get("zoom"), LEVEL = Options.get("zoom.level"), TIME = Options.get("zoom.time"), WHEEL = Options.get("zoom.wheel"), SLOW = Options.get("zoom.slow");
	/** How much closer everything is right now. 1 is normal. */
	private static float now = 1;
	/** What the mouse wheel added since the key went down. */
	private static float extra = 1;
	private static long last;

	private Zoom() { }

	private static boolean wanted() {
		return ON.active() && Keys.zooming() && Minecraft.getInstance().gui.screen() == null;
	}
	/** Called once per picture, moves towards the goal. */
	public static float now() {
		boolean wanted = wanted();
		long time = System.nanoTime();
		if (!wanted) {
			extra = 1;
			if (now == 1) {
				last = time;
				return 1;
			}
		}
		float goal = wanted ? Math.clamp(LEVEL.number() * extra, 1, 50) : 1;
		float step = Math.min((time - last) / 1e9f, 0.1f);
		last = time;
		now += (goal - now) * (TIME.number() == 0 ? 1 : 1 - (float) Math.exp(-step * 4 / TIME.number()));
		if (Math.abs(goal - now) < 0.004f * goal) now = goal;
		return now;
	}
	/** Returns true if the wheel was used for zooming. */
	public static boolean scroll(double by) {
		if (!wanted() || !WHEEL.active() || by == 0) return false;
		extra = Math.clamp(extra * (by > 0 ? 1.15f : 1 / 1.15f), 1 / LEVEL.number(), 50 / LEVEL.number());
		return true;
	}
	/** Minecraft turns by (0.6 s + 0.2)³, so this asks for the s that turns `now` times slower. */
	public static double sensitivity(double s) {
		if (now == 1 || !SLOW.active()) return s;
		return ((s * 0.6 + 0.2) / Math.cbrt(now) - 0.2) / 0.6;
	}
}
