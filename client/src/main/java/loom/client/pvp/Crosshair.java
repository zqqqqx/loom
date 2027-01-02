package loom.client.pvp;

import loom.client.Option;
import loom.client.Options;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/** The player's own crosshair, on whole pixels in every window size. */
public final class Crosshair {
	private static final Option ON = Options.get("crosshair"), SHAPE = Options.get("crosshair.shape"), SIZE = Options.get("crosshair.size"), GAP = Options.get("crosshair.gap"), WIDTH = Options.get("crosshair.width"), COLOR = Options.get("crosshair.color"), EDGE = Options.get("crosshair.outline");

	private Crosshair() { }

	public static boolean replaces() {
		return ON.active();
	}
	public static void draw(GuiGraphicsExtractor g) {
		if (!ON.active()) return;
		var window = Minecraft.getInstance().getWindow();
		g.pose().pushMatrix();
		g.pose().scale(1f / window.getGuiScale());
		paint(g, window.getWidth() / 2, window.getHeight() / 2, window.getHeight() / 1080f, 1);
		g.pose().popMatrix();
	}
	/** Around a middle given in real pixels. */
	public static void paint(GuiGraphicsExtractor g, int x, int y, float scale, float alpha) {
		int color = (int) (long) COLOR.get();
		if (EDGE.active()) shape(g, x, y, scale, Math.max(1, Math.round(scale)), Math.round(190 * alpha) << 24);
		shape(g, x, y, scale, 0, Math.round((color >>> 24) * alpha) << 24 | color & 0xFFFFFF);
	}
	private static void shape(GuiGraphicsExtractor g, int x, int y, float scale, int edge, int color) {
		int width = Math.max(1, Math.round(WIDTH.number() * scale)), size = Math.max(1, Math.round(SIZE.number() * scale)), gap = Math.round(GAP.number() * scale);
		// Lines of an odd width lie a little right and below the middle, the same on all arms.
		int a = width / 2, b = width - a;
		switch ((int) SHAPE.get()) {
			case 0, 1 -> {
				box(g, x - a - gap - size, y - a, x - a - gap, y + b, edge, color);
				box(g, x + b + gap, y - a, x + b + gap + size, y + b, edge, color);
				box(g, x - a, y + b + gap, x + b, y + b + gap + size, edge, color);
				if (SHAPE.get() == 0) box(g, x - a, y - a - gap - size, x + b, y - a - gap, edge, color);
			}
			case 2 -> box(g, x - a, y - a, x + b, y + b, edge, color);
			case 3 -> {
				int r = size + gap;
				// Line by line, so that the ring has no holes and no double spots.
				double out = r + edge + 0.5, in = r - width - edge + 0.5;
				for (int dy = -r - edge; dy <= r + edge; dy++) {
					int half = (int) Math.sqrt(Math.max(0, out * out - dy * dy));
					int hole = Math.abs(dy) < in ? (int) Math.sqrt(in * in - dy * dy) : -1;
					if (hole < 0) g.fill(x - half, y + dy, x + half + 1, y + dy + 1, color);
					else if (half > hole) {
						g.fill(x - half, y + dy, x - hole, y + dy + 1, color);
						g.fill(x + hole + 1, y + dy, x + half + 1, y + dy + 1, color);
					}
				}
			}
			default -> {
				int r = size + gap;
				box(g, x - r, y - r, x + r, y - r + width, edge, color);
				box(g, x - r, y + r - width, x + r, y + r, edge, color);
				box(g, x - r, y - r + width, x - r + width, y + r - width, edge, color);
				box(g, x + r - width, y - r + width, x + r, y + r - width, edge, color);
			}
		}
	}
	private static void box(GuiGraphicsExtractor g, int x0, int y0, int x1, int y1, int edge, int color) {
		g.fill(x0 - edge, y0 - edge, x1 + edge, y1 + edge, color);
	}
}
