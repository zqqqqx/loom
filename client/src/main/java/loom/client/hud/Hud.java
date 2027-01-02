package loom.client.hud;

import java.util.List;
import loom.client.ui.HudScreen;
import loom.client.ui.Ui;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;

public final class Hud {
	public static final List<HudPart> PARTS = List.of(new Keystrokes(), new Armor(), new Potions());
	private static final Ui UI = new Ui();
	/** What all parts together cost, in nanoseconds. Smoothed, for measuring. */
	public static double cost;

	private Hud() { }

	public static void draw(GuiGraphicsExtractor g) {
		var mc = Minecraft.getInstance();
		if (mc.player == null || mc.gui.hud.isHidden() || mc.gui.screen() instanceof HudScreen || mc.gui.hud.getDebugOverlay().showDebugScreen()) return;
		long start = System.nanoTime();
		UI.begin(g);
		for (HudPart p : PARTS) if (p.option.active()) p.show(UI, false);
		UI.end();
		cost += ((System.nanoTime() - start) - cost) * 0.02;
	}
}
