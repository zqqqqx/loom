package loom.client.lyrics;

import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.function.IntPredicate;
import java.util.stream.IntStream;
import javax.imageio.ImageIO;

/** A small square PNG of an album, and its two strongest colors. */
public record Cover(byte[] png, int first, int second) {
	static final int SIZE = 96, PARTS = 24;

	static Cover of(byte[] file) throws IOException {
		BufferedImage all = ImageIO.read(new ByteArrayInputStream(file));
		if (all == null) throw new IOException("An unknown kind of picture");
		// Spotify puts its name below the cover and a border around it.
		if (all.getWidth() == 300 && all.getHeight() == 300) all = all.getSubimage(33, 0, 234, 234);
		var small = new BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_RGB);
		var g = small.createGraphics();
		g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
		// In two steps, or thin lines would flicker away.
		g.drawImage(all.getScaledInstance(SIZE, SIZE, java.awt.Image.SCALE_AREA_AVERAGING), 0, 0, null);
		g.dispose();
		var out = new ByteArrayOutputStream();
		ImageIO.write(small, "png", out);
		int[] colors = colors(small.getRGB(0, 0, SIZE, SIZE, null, 0, SIZE));
		return new Cover(out.toByteArray(), colors[0], colors[1]);
	}
	/** The color that is strongest in a picture and another one that differs, both bright enough to read. */
	public static int[] colors(int[] pixels) {
		float[][] sums = new float[PARTS][4];
		float[] hsb = new float[3];
		for (int p : pixels) {
			float r = (p >> 16 & 255) / 255f, green = (p >> 8 & 255) / 255f, b = (p & 255) / 255f;
			java.awt.Color.RGBtoHSB(p >> 16 & 255, p >> 8 & 255, p & 255, hsb);
			float range = hsb[1] * hsb[2];
			if (range < 0.08f) continue;
			float weight = range * hsb[1] * (float) Math.sqrt(hsb[2]);
			float[] part = sums[(int) (hsb[0] * PARTS) % PARTS];
			part[0] += r * weight;
			part[1] += green * weight;
			part[2] += b * weight;
			part[3] += weight;
		}
		int first = strongest(sums, i -> true);
		if (first < 0) return new int[] { 0xFFFFFFFF, 0xFFC8D2E6 };
		int second = strongest(sums, i -> Math.min(Math.abs(i - first), PARTS - Math.abs(i - first)) >= 3);
		return new int[] { bright(sums[first]), second < 0 ? 0xFFFFFFFF : bright(sums[second]) };
	}
	private static int strongest(float[][] sums, IntPredicate far) {
		return IntStream.range(0, PARTS).filter(i -> sums[i][3] > 0.5f).filter(far).reduce((a, b) -> sums[a][3] >= sums[b][3] ? a : b).orElse(-1);
	}
	/** Full light, and a little white so that it stays readable. */
	private static int bright(float[] c) {
		float most = Math.max(c[0], Math.max(c[1], c[2]));
		int out = 0xFF;
		for (int i = 0; i < 3; i++) out = out << 8 | Math.round((c[i] / most * 0.78f + 0.22f) * 255);
		return out;
	}
}
