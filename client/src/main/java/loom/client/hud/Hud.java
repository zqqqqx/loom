package loom.client.hud;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import loom.client.Keys;
import loom.client.Option;
import loom.client.Options;
import loom.client.WorldData;
import loom.client.play.Points;
import loom.client.play.Shots;
import loom.client.look.Look;
import loom.client.lyrics.Lyrics;
import loom.client.pvp.Fight;
import loom.client.ui.HudScreen;
import loom.client.ui.Ui;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;

public final class Hud {
	private static final Option DIRECTION = Options.get("position.way"), SECONDS = Options.get("clock.seconds");
	private static final DateTimeFormatter SHORT = DateTimeFormatter.ofPattern("HH:mm"), LONG = DateTimeFormatter.ofPattern("HH:mm:ss");
	public static final List<HudPart> PARTS = List.of(new Keystrokes(), new Armor(), new Potions(), new Board(), new Totems(),
		new Value("fps", 0, 0, 48, 40, "312", " fps", () -> Integer.toString(Minecraft.getInstance().getFps())),
		new Value("ping", 0, 0, 200, 40, "24", " ms", Hud::ping),
		new Value("position", 0, 0, 48, 84, "214 64 -88", "", Hud::position),
		new Value("day", 0, 0, 48, 128, "Day 42, 18:10", "", Hud::day),
		new Value("clock", 0, 0, 320, 40, "18:42", "", () -> LocalTime.now().format(SECONDS.active() ? LONG : SHORT)),
		new Value("clicks", 0.5f, 0.5f, 0, 170, "11 | 3", "", () -> Keys.clicks(0) + " | " + Keys.clicks(1)),
		new Value("reach", 0.5f, 0.5f, 0, 70, "3.02 m", "", () -> Fight.reach() == 0 ? "" : String.format(Locale.ROOT, "%.2f m", Fight.reach())),
		new Value("combo", 0.5f, 0.5f, 0, 120, "4 hits", "", () -> Fight.combo() < 2 ? "" : Fight.combo() + " hits"));

	private static String ping() {
		var mc = Minecraft.getInstance();
		// A world of one's own has no way to measure.
		if (mc.getConnection() == null || mc.getSingleplayerServer() != null) return "";
		var me = mc.getConnection().getPlayerInfo(mc.player.getUUID());
		return me == null || me.getLatency() <= 0 ? "" : Integer.toString(me.getLatency());
	}
	private static String position() {
		var mc = Minecraft.getInstance();
		// Servers can forbid coordinates the same way as in Minecraft.
		if (mc.showOnlyReducedInfo()) return "";
		var at = mc.player.blockPosition();
		String way = DIRECTION.active() ? "  " + mc.player.getDirection().getName().substring(0, 1).toUpperCase(Locale.ROOT) : "";
		return at.getX() + " " + at.getY() + " " + at.getZ() + way;
	}
	private static String day() {
		long ticks = Minecraft.getInstance().level.getOverworldClockTime(), hour = Math.floorMod(ticks + 6000, 24000);
		return String.format(Locale.ROOT, "Day %d, %02d:%02d", ticks / 24000 + 1, hour / 1000, hour % 1000 * 60 / 1000);
	}
	private static final Ui UI = new Ui();
	/** What all parts together cost, in nanoseconds. Smoothed, for measuring. */
	public static double cost;

	private static final Option SIZE = Options.get("hud.size"), BACK = Options.get("hud.back"), COLOR = Options.get("hud.color"), SHADOW = Options.get("hud.shadow");

	private Hud() { }

	static float size() {
		return SIZE.number() / 100;
	}
	static float back() {
		return BACK.number() / 100;
	}
	static boolean shadow() {
		return SHADOW.active();
	}
	public static int color() {
		return (int) (long) COLOR.get();
	}

	public static void draw(GuiGraphicsExtractor g) {
		var mc = Minecraft.getInstance();
		if (mc.player == null) return;
		// Also tells that the player is in, for what is kept per world.
		WorldData.now();
		Look.update();
		Points.watch(mc.player);
		Lyrics.update();
		if (mc.gui.hud.isHidden() || mc.gui.screen() instanceof HudScreen || mc.gui.hud.getDebugOverlay().showDebugScreen()) return;
		long start = System.nanoTime();
		Lyrics.flat(g);
		UI.begin(g);
		Points.draw(UI);
		for (HudPart p : PARTS) if (p.option.active()) p.show(UI, false);
		Shots.draw(UI);
		UI.end();
		cost += ((System.nanoTime() - start) - cost) * 0.02;
	}
}
