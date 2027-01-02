package loom.client.lyrics;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FormattedCharSequence;

/** One line of a song, split into rows, words and letters that are ready to draw. Measured in pixels of the font around its middle. */
final class Verse {
	static final float ROW = 13;
	private static final String[] FONTS = { "", "poppins", "serif", "bangers", "pacifico", "italic", "abril", "kaushan", "lilita", "audiowide" };

	/** What the letters look like. Another one means other letters. `hue` starts a rainbow, below zero there is none. */
	record Type(int font, boolean upper, int first, int second, float gap, float row, float hue) { }
	/** A letter or a whole word. `plain` has no color of its own, for the light and the edge around it. */
	interface Piece {
		FormattedCharSequence text();
		FormattedCharSequence plain();
		float width();
		int color();
	}
	record Letter(FormattedCharSequence text, FormattedCharSequence plain, float x, float width, int color) implements Piece { }
	record Word(FormattedCharSequence text, FormattedCharSequence plain, int color, Letter[] letters, float x, float y, float width, double from, double to, boolean spaced) implements Piece { }

	final List<Word> words = new ArrayList<>();
	final float height;
	final int seed;

	Verse(Song.Line line, Type type) {
		Font font = Minecraft.getInstance().font;
		Style style = style(type.font);
		int n = line.words().length;
		String[] texts = new String[n];
		float[] wide = new float[n];
		float all = 0, space = width(font, " ", style) + 0.8f + type.gap;
		for (int i = 0; i < n; i++) {
			texts[i] = type.upper ? line.words()[i].toUpperCase(Locale.ROOT) : line.words()[i];
			wide[i] = width(font, texts[i], style) + type.gap * (texts[i].codePointCount(0, texts[i].length()) - 1);
			all += wide[i] + (i > 0 ? space : 0);
		}
		// Rows of about the same length look calmer than one full row and a rest.
		int rows = Math.max(1, (int) Math.ceil(all / type.row));
		float most = all / rows + 8;
		List<int[]> parts = new ArrayList<>();
		for (int i = 0; i < n; ) {
			int from = i;
			float w = wide[i++];
			while (i < n && (w + space + wide[i] / 2 <= most || parts.size() == rows - 1)) w += space + wide[i++];
			parts.add(new int[] { from, i });
		}
		for (int r = 0; r < parts.size(); r++) {
			int from = parts.get(r)[0], to = parts.get(r)[1];
			float w = -space;
			for (int i = from; i < to; i++) w += wide[i] + space;
			float x = -w / 2, y = (r - (parts.size() - 1) / 2f) * ROW;
			for (int i = from; i < to; i++) {
				float left = x, before = 0;
				var whole = Component.empty();
				int[] codes = texts[i].codePoints().toArray();
				Letter[] letters = new Letter[codes.length];
				for (int c = 0; c < codes.length; c++) {
					String s = Character.toString(codes[c]);
					float lw = width(font, s, style);
					float along = (left + before + lw / 2 + w / 2) / Math.max(1, w);
					int color = type.hue >= 0 ? java.awt.Color.HSBtoRGB(type.hue - along * 0.7f, 0.5f, 1) : mix(type.first, type.second, along);
					MutableComponent letter = Component.literal(s).withStyle(style.withColor(color & 0xFFFFFF));
					whole.append(letter);
					letters[c] = new Letter(letter.getVisualOrderText(), Component.literal(s).withStyle(style).getVisualOrderText(), before + lw / 2 - wide[i] / 2, lw, color);
					before += lw + type.gap;
				}
				double next = i + 1 < n ? line.times()[i + 1] : line.end();
				words.add(new Word(whole.getVisualOrderText(), Component.literal(texts[i]).withStyle(style).getVisualOrderText(), letters[letters.length / 2].color, letters, x + wide[i] / 2, y, wide[i], line.times()[i], Math.max(next, line.times()[i] + 60), type.gap != 0));
				x += wide[i] + space;
			}
		}
		height = Math.max(1, parts.size()) * ROW;
		seed = String.join(" ", line.words()).hashCode();
	}
	/** A text in one piece. */
	static Letter whole(String text, int font, int color) {
		Style style = style(font);
		var plain = Component.literal(text).withStyle(style);
		return new Letter(Component.literal(text).withStyle(style.withColor(color & 0xFFFFFF)).getVisualOrderText(), plain.getVisualOrderText(), 0, Minecraft.getInstance().font.getSplitter().stringWidth(plain), color);
	}
	/** The sum of its letters, so that a word does not jump when it turns from letters into one piece. */
	private static float width(Font font, String text, Style style) {
		return (float) text.codePoints().mapToObj(c -> Component.literal(Character.toString(c)).withStyle(style)).mapToDouble(font.getSplitter()::stringWidth).sum();
	}
	/** Without Fabric API the game does not see Loom's fonts, then its own one is used. */
	static Style style(int font) {
		if (font <= 0 || Minecraft.getInstance().getResourceManager().getResource(Identifier.fromNamespaceAndPath("loom", "font/" + FONTS[font] + ".json")).isEmpty()) return Style.EMPTY;
		return Style.EMPTY.withFont(new FontDescription.Resource(Identifier.fromNamespaceAndPath("loom", FONTS[font])));
	}
	static int mix(int a, int b, float t) {
		float k = Math.clamp(t, 0, 1);
		int out = 0xFF;
		for (int s = 16; s >= 0; s -= 8) out = out << 8 | Math.round((a >> s & 255) * (1 - k) + (b >> s & 255) * k);
		return out;
	}
}
