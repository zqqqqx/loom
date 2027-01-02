package loom.client.hud;

import java.util.List;
import loom.client.Option;
import loom.client.Options;
import loom.client.WorldData;
import loom.client.play.Points;
import loom.client.play.Shots;
import loom.client.look.Look;
import loom.client.pvp.Fight;
import loom.client.ui.HudScreen;
import loom.client.ui.Ui;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;

public final class Hud {
	public static final List<HudPart> PARTS = List.of(new Keystrokes(), new Armor(), new Potions(), new Board(), new Totems(),
		new Value("reach", 70, "3.02 m", () -> Fight.reach() == 0 ? "" : String.format(java.util.Locale.ROOT, "%.2f m", Fight.reach())), new Value("combo", 120, "4 hits", () -> Fight.combo() < 2 ? "" : Fight.combo() + " hits"));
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
	static int color() {
		return (int) (long) COLOR.get();
	}

	public static void draw(GuiGraphicsExtractor g) {
		var mc = Minecraft.getInstance();
		if (mc.player == null) return;
		// Also tells that the player is in, for what is kept per world.
		WorldData.now();
		Look.update();
		Points.watch(mc.player);
		if (mc.gui.hud.isHidden() || mc.gui.screen() instanceof HudScreen || mc.gui.hud.getDebugOverlay().showDebugScreen()) return;
		long start = System.nanoTime();
		UI.begin(g);
		UI.shadow = SHADOW.active();
		Points.draw(UI);
		for (HudPart p : PARTS) if (p.option.active()) p.show(UI, false);
		Shots.draw(UI);
		UI.end();
		cost += ((System.nanoTime() - start) - cost) * 0.02;
	}
}
