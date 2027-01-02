package loom.client.ui;

import net.minecraft.client.gui.GuiGraphicsExtractor;

/** Loom's name as in its logo: own letters, and the second O is a loom that weaves a night. */
final class Mark {
	private static final int WHITE = 0xFFF1EEF6, THREAD = 0xFF8FC9E8;
	/** Snow, water, northern light and two kinds of dark sky, from below. */
	private static final int[] SKY = { 0xFF86AED6, 0xFF2C6496, 0xFF4FDDAE, 0xFF2A3A80, 0xFF222B66 };
	/** How far each column is woven. */
	private static final int[] TOP = { 2, 3, 3, 4, 4 };

	private Mark() { }

	/** `unit` is the size of one dot in pixels, `woven` how much of the night is done. */
	static void draw(GuiGraphicsExtractor g, int x, int y, int unit, float woven, float alpha) {
		rect(g, x, y, unit, 0, 0, 1, 7, WHITE, alpha);
		rect(g, x, y, unit, 1, 6, 5, 7, WHITE, alpha);
		for (int at : new int[] { 7, 16 }) {
			rect(g, x, y, unit, at, 0, at + 7, 1, WHITE, alpha);
			rect(g, x, y, unit, at, 6, at + 7, 7, WHITE, alpha);
			rect(g, x, y, unit, at, 1, at + 1, 6, WHITE, alpha);
			rect(g, x, y, unit, at + 6, 1, at + 7, 6, WHITE, alpha);
		}
		rect(g, x, y, unit, 25, 0, 32, 1, WHITE, alpha);
		for (int at : new int[] { 25, 28, 31 }) rect(g, x, y, unit, at, 1, at + 1, 7, WHITE, alpha);
		weave(g, x + 16 * unit, y, unit, woven, alpha);
	}
	/** Row by row from the left to the right, like a shuttle. Above it the threads that are still bare. */
	private static void weave(GuiGraphicsExtractor g, int x, int y, int unit, float woven, float alpha) {
		float done = woven * 25;
		int thread = Math.max(1, Math.round(unit / 3f));
		for (int column = 0; column < 5; column++) {
			int rows = 0;
			for (int row = 0; row < TOP[column]; row++) {
				if (row * 5 + (row % 2 == 0 ? column : 4 - column) >= done) break;
				rect(g, x, y, unit, 1 + column, 5 - row, 2 + column, 6 - row, SKY[row], alpha);
				rows++;
			}
			int left = x + (1 + column) * unit + (unit - thread) / 2;
			g.fill(left, y + unit, left + thread, y + (6 - rows) * unit, Ui.alpha(THREAD, alpha));
		}
	}
	private static void rect(GuiGraphicsExtractor g, int x, int y, int unit, int x0, int y0, int x1, int y1, int color, float alpha) {
		g.fill(x + x0 * unit, y + y0 * unit, x + x1 * unit, y + y1 * unit, Ui.alpha(color, alpha));
	}
}
