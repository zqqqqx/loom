package loom.client.ui;

import java.util.ArrayList;
import java.util.List;
import loom.client.Game;
import loom.client.Option;
import loom.client.Options;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractContainerWidget;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.InputWithModifiers;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/** Small buttons in the corner of the game's own menus: Loom's sign, and ViaFabricPlus in a dark box next to it. */
public final class Chip extends Game.LoomButton {
	private static final int HIGH = 20, GAP = 6, EDGE = 6, SIGN = 24;
	private final Runnable click;
	/** The button of another mod that this one stands for, or null for Loom. */
	private final Button other;
	private float lit;
	/** Seconds the sign has been moving, and when its round is through. */
	private float played, stop;
	private long last;
	private static final Option MOTION = Options.get("menu.motion");

	private Chip(int width, int height, Component name, Button other, Runnable click) {
		super(width, height, name);
		this.other = other;
		this.click = click;
	}
	public static Chip loom(Screen on) {
		return new Chip(SIGN * 7 / 9, SIGN, Component.literal("Loom"), null, () -> Minecraft.getInstance().gui.setScreen(new MenuScreen(on)));
	}
	/** The same button in the new look. It still does what the other mod wants. */
	public static Chip via(Button other) {
		return new Chip(Minecraft.getInstance().font.width(other.getMessage()) + 30, HIGH, other.getMessage(), other, () -> { });
	}
	public static boolean isLoom(Object widget) {
		return widget instanceof Chip c && c.other == null;
	}
	public static boolean isVia(Object widget) {
		return widget instanceof Button b && b.getMessage().getString().equals("ViaFabricPlus");
	}

	/** From the right edge to the left, out of the way of what other mods put there. */
	public static void settle(Screen on) {
		List<Chip> mine = new ArrayList<>();
		for (var w : on.children()) if (w instanceof Chip c) mine.add(c);
		mine.sort(java.util.Comparator.comparing(c -> c.other != null));
		int right = on.width - EDGE;
		for (Chip c : mine) {
			for (int tries = 0, before = -1; tries < 8 && before != right; tries++) {
				before = right;
				for (var w : on.children()) if (w instanceof AbstractWidget o && !(w instanceof Chip) && !(w instanceof AbstractContainerWidget) && o.getX() < right + GAP && o.getRight() > right - c.getWidth() - GAP && o.getY() < EDGE + HIGH && o.getBottom() > EDGE) right = Math.min(right, o.getX() - GAP);
			}
			c.setPosition(Math.max(GAP, right - c.getWidth()), c.other == null ? EDGE - 2 : EDGE);
			right = c.getX() - GAP;
		}
	}

	@Override
	public void onPress(InputWithModifiers event) {
		if (other != null) other.onPress(event);
		else click.run();
	}
	@Override
	protected void draw(GuiGraphicsExtractor g) {
		var mc = Minecraft.getInstance();
		long now = System.nanoTime();
		boolean over = isHovered() || isFocused();
		float seconds = last == 0 ? 0 : Math.min(0.1f, (now - last) / 1e9f);
		last = now;
		lit = Math.clamp(lit + (over ? seconds : -seconds) * 7, 0, 1);
		int scale = mc.getWindow().getGuiScale();
		g.pose().pushMatrix();
		g.pose().translate(getX(), getY());
		g.pose().scale(1f / scale);
		int w = getWidth() * scale, h = HIGH * scale, cut = Math.max(1, scale / 2);
		if (other == null) {
			if (over && !MOTION.active()) played = 0;
			else if (over || played > 0) {
				played += seconds;
				// Without the mouse it plays to the end of the round and rests.
				if (!over && played >= stop) played = 0;
				if (over) stop = Sign.end(played);
			}
			int high = SIGN * scale;
			Sign.draw(g, (w - Sign.width(high)) / 2, 0, high, Sign.frame(played), 0.78f + 0.22f * lit);
			g.pose().popMatrix();
			return;
		}
		int back = Ui.alpha(0xFF0A0B0E, 0.78f + 0.16f * lit);
		g.fill(cut, 0, w - cut, h, back);
		g.fill(0, cut, cut, h - cut, back);
		g.fill(w - cut, cut, w, h - cut, back);
		int line = Math.round((w - 2 * cut) * lit);
		if (line > 0) g.fill(cut, h - cut, cut + line, h, 0xFFD8DADF);
		int size = 12 * scale;
		g.blit(Identifier.fromNamespaceAndPath("viafabricplus", "icon.png"), 5 * scale, 4 * scale, 5 * scale + size, 4 * scale + size, 0, 1, 0, 1);
		g.pose().popMatrix();
		g.text(mc.font, getMessage(), getX() + 22, getY() + 6, Ui.alpha(Ui.WHITE, 0.82f + 0.18f * lit), false);
	}
}
