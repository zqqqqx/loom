package loom.client.ui;

import com.mojang.blaze3d.platform.NativeImage;
import java.io.IOException;
import loom.client.Game;
import loom.client.Loom;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;

/** Loom's logo as a small moving picture: it weaves a new night while it turns, then light and threads go on. */
final class Sign {
	private static final int COLUMNS = 8, ROWS = 7, WIDE = 140, HIGH = 180;
	/** The first pictures are the weaving, the others repeat for as long as the mouse stays. */
	private static final int WEAVING = 32, ALL = 56;
	private static final Identifier NAME = Identifier.fromNamespaceAndPath("loom", "sign");
	private static Runnable old;
	private static int made, width;

	private Sign() { }

	/** Which picture is seen after this many seconds. The first one is the logo at rest. */
	static int frame(float seconds) {
		if (seconds <= 0) return 0;
		int n = (int) (seconds * 20);
		return n < WEAVING ? n : WEAVING + (n - WEAVING) % (ALL - WEAVING);
	}
	/** After how many seconds the running part is through, so that it can come to rest without a jump. */
	static float end(float seconds) {
		float weaving = WEAVING / 20f, loop = (ALL - WEAVING) / 20f;
		return seconds <= weaving ? weaving : weaving + (float) Math.ceil((seconds - weaving) / loop) * loop;
	}
	/** In real pixels. The picture is made once for every size, because the game would only drop pixels. */
	static void draw(GuiGraphicsExtractor g, int x, int y, int high, int frame, float alpha) {
		if (made != high) make(high);
		if (width == 0) return;
		float u = frame % COLUMNS, v = frame / COLUMNS;
		g.blit(Game.TEXTURED, NAME, x, y, u * width, v * high, width, high, width * COLUMNS, high * ROWS, Math.round(255 * alpha) << 24 | 0xFFFFFF);
	}
	static int width(int high) {
		return Math.round((float) high * WIDE / HIGH);
	}
	private static void make(int high) {
		made = high;
		width = 0;
		try (var in = Sign.class.getResourceAsStream("/assets/loom/sign.png"); var big = NativeImage.read(in)) {
			int wide = width(high);
			var small = new NativeImage(wide * COLUMNS, high * ROWS, false);
			for (int f = 0; f < COLUMNS * ROWS; f++) for (int y = 0; y < high; y++) for (int x = 0; x < wide; x++) small.setPixel(f % COLUMNS * wide + x, f / COLUMNS * high + y, mean(big, f % COLUMNS * WIDE, f / COLUMNS * HIGH, x, y, wide, high));
			if (old != null) old.run();
			old = Game.picture(NAME, small);
			width = wide;
		} catch (IOException | RuntimeException e) {
			Loom.LOG.warn("The logo could not be read: {}", e.toString());
		}
	}
	/** The mean of all dots that fall on this one. What is see-through does not darken the edge. */
	private static int mean(NativeImage from, int left, int top, int x, int y, int wide, int high) {
		int x0 = x * WIDE / wide, x1 = Math.max(x0 + 1, (x + 1) * WIDE / wide), y0 = y * HIGH / high, y1 = Math.max(y0 + 1, (y + 1) * HIGH / high);
		long a = 0, r = 0, g = 0, b = 0;
		for (int j = y0; j < y1; j++) for (int i = x0; i < x1; i++) {
			int c = from.getPixel(left + i, top + j), alpha = c >>> 24;
			a += alpha;
			r += (long) (c >> 16 & 255) * alpha;
			g += (long) (c >> 8 & 255) * alpha;
			b += (long) (c & 255) * alpha;
		}
		if (a == 0) return 0;
		return (int) (a / ((x1 - x0) * (y1 - y0))) << 24 | (int) (r / a) << 16 | (int) (g / a) << 8 | (int) (b / a);
	}
}
