package loom.client.ui;

import com.mojang.blaze3d.platform.InputConstants;
import loom.client.Keys;
import loom.client.Option;
import loom.client.Options;
import loom.client.hud.Hud;

/** Draws settings with their controls. The menu, the search and the screen editor share this. */
final class Rows {
	static final float LINE = 60;
	/** The slider being dragged, the key being chosen, the color being mixed. */
	Option dragging, binding, mixing;
	private Option typing;
	private final Field field = new Field(250);
	/** The feature that shows all its settings although it has a ready-made look. */
	Option own;
	/** Hue, saturation and brightness of the color being mixed. They stay while a color is black or grey. */
	private final float[] hsv = new float[3];
	private int square;
	private static final int ICONS = 5;
	private final Ui ui;

	Rows(Ui ui) {
		this.ui = ui;
	}

	/** One line. With `found`, the name shows what matched and where the setting lives. Returns true if the name was clicked. */
	boolean row(Option o, float x, float y, float w, float height, String found, boolean chosen, boolean more, boolean open) {
		float mid = y + height / 2;
		boolean over = ui.over(x - 20, y, w + 40, height);
		float lit = ui.move("row" + o.id, chosen ? 1 : open ? 0.8f : over ? 0.5f : 0, 0.1f);
		if (lit > 0) ui.box(x - 20, y, w + 40, height, Ui.alpha(Ui.WHITE, 0.09f * lit));
		boolean off = o.type == Option.Type.TOGGLE && o.get() == 0;
		int tone = off ? Ui.FAINT : Ui.WHITE;
		float room = w - taken(o) - 24;
		if (found == null) {
			String note = o.blocked() ? "Off on this server" : o.note;
			ui.text(ui.fit(o.shortName(), room, 3), x, note.isEmpty() ? mid : mid - 11, 3, tone);
			if (!note.isEmpty()) ui.text(ui.fit(note, room, 2), x, mid + 15, 2, o.blocked() ? 0xFFFFD479 : Ui.FAINT);
			if (more) ui.chevron(x + w - 76, mid, open, Ui.FAINT);
		} else {
			marked(ui.fit(o.name, room, 3), found, x, mid - 15);
			ui.text(ui.fit(o.where, room, 2), x, mid + 18, 2, Ui.FAINT);
		}
		control(o, x + w, mid);
		return ui.hit(x - 20, y, w + 40, height);
	}
	private void marked(String name, String found, float x, float y) {
		int at = found.isEmpty() ? -1 : name.toLowerCase(java.util.Locale.ROOT).indexOf(found);
		if (at < 0) {
			ui.text(name, x, y, 3, Ui.GREY);
			return;
		}
		String a = name.substring(0, at), b = name.substring(at, at + found.length());
		ui.text(a, x, y, 3, Ui.GREY);
		ui.text(b, x + ui.width(a, 3), y, 3, Ui.WHITE);
		ui.text(name.substring(at + found.length()), x + ui.width(a + b, 3), y, 3, Ui.GREY);
	}

	/** Width of the control on the right. */
	private float taken(Option o) {
		return switch (o.type) {
			case TOGGLE -> 90;
			case NUMBER -> 420;
			case CHOICE -> chips(o) ? wide(o.choices) : 200;
			case MANY -> wide(o.options.stream().map(c -> c.name).toList());
			case ITEMS -> 150 + ICONS * 44;
			case COLOR -> (COLORS.length + 1) * 42 + (o.zero.isEmpty() ? 0 : 42);
			default -> 180;
		};
	}
	private static boolean chips(Option o) {
		return o.choices.size() <= 5;
	}
	private float wide(java.util.List<String> names) {
		float w = -8;
		for (String n : names) w += ui.width(n, 2) + 32 + 8;
		return w;
	}

	/** Draws the control with its right edge at `right`. */
	private void control(Option o, float right, float mid) {
		switch (o.type) {
			case TOGGLE -> {
				ui.toggle("t" + o.id, right - 44, mid - 12, o.get() != 0);
				if (ui.hit(right - 56, mid - 24, 68, 48)) o.turn(1);
			}
			case NUMBER -> {
				ui.right(ui.fit(o.shown(), 130, 3), right, mid, 3, Ui.WHITE);
				if (slider(o, right - 410, mid, 270, o.part())) o.setPart(part(right - 410, 270));
			}
			case CHOICE -> {
				if (chips(o)) {
					float x = right - wide(o.choices);
					for (int i = 0; i < o.choices.size(); i++) {
						float w = ui.width(o.choices.get(i), 2) + 32;
						if (pick(o.id + i, o.choices.get(i), x, mid, w, o.get() == i)) o.set(i);
						x += w + 8;
					}
				} else {
					String shown = o.shown();
					float w = ui.width(shown, 3) + 36;
					if (chip(o, shown, right, mid, w, false)) o.turn(1);
				}
			}
			case MANY -> {
				float x = right - taken(o);
				for (Option c : o.options) {
					float w = ui.width(c.name, 2) + 32;
					if (pick(c.id, c.name, x, mid, w, c.get() != 0)) c.turn(1);
					x += w + 8;
				}
			}
			case KEY, MACRO -> {
				boolean asks = binding == o;
				String text = asks ? "Press a key" : o.shown();
				if (chip(o, text, right, mid, Math.max(44, ui.width(text, 3) + 28), asks)) binding = o;
			}
			case ITEMS -> {
				var mc = net.minecraft.client.Minecraft.getInstance();
				if (chip(o, "Choose", right, mid, 140, false)) mc.gui.setScreen(new ItemsScreen(mc.gui.screen(), o));
				float x = right - 140;
				for (var stack : ItemsScreen.first(o, ICONS)) {
					x -= 44;
					ui.gameBox(x, mid - 16, 32);
					ui.g.fakeItem(stack, 0, 0);
					ui.unbox();
				}
			}
			case TEXT -> { }
			case BUTTON -> {
				String text = o.hint.isEmpty() ? "Open" : o.hint;
				if (chip(o, text, right, mid, ui.width(text, 3) + 36, false)) o.run.run();
			}
			case COLOR -> colors(o, right, mid);
		}
	}
	/** One of several answers next to each other. */
	private boolean pick(String id, String text, float x, float mid, float w, boolean on) {
		float lit = ui.move("p" + id, on ? 1 : 0, 0.1f), over = !on && ui.over(x, mid - 20, w, 40) ? 0.08f : 0;
		ui.box(x, mid - 20, w, 40, Ui.alpha(Ui.WHITE, 0.1f + over + 0.9f * lit));
		ui.middle(text, x + w / 2, mid, 2, lit > 0.5f ? Ui.DARK : Ui.WHITE);
		return ui.hit(x, mid - 20, w, 40);
	}
	private boolean chip(Option o, String text, float right, float mid, float w, boolean lit) {
		float hover = ui.move("c" + o.id, lit ? 1 : ui.over(right - w, mid - 22, w, 44) ? 0.4f : 0, 0.1f);
		ui.box(right - w, mid - 22, w, 44, Ui.alpha(Ui.WHITE, 0.14f + 0.86f * (lit ? hover : hover * 0.2f)));
		ui.middle(text, right - w / 2, mid, 3, lit && hover > 0.5f ? Ui.DARK : Ui.WHITE);
		return ui.hit(right - w, mid - 22, w, 44);
	}
	/** Returns true while the player drags it. */
	private boolean slider(Option o, float x, float mid, float w, double part) {
		float at = ui.move("s" + o.id, (float) part, dragging == o ? 0.02f : 0.1f) * w;
		ui.fill(x, mid - 2, w, 4, Ui.alpha(Ui.WHITE, 0.2f));
		ui.fill(x, mid - 2, at, 4, Ui.WHITE);
		ui.fill(x + at - 5, mid - 10, 10, 20, Ui.WHITE);
		if (ui.hit(x - 12, mid - 20, w + 24, 40)) dragging = o;
		if (!ui.down) dragging = null;
		return dragging == o;
	}
	private double part(float x, float w) {
		return Math.clamp((ui.mx - x) / w, 0, 1);
	}

	/** The next key or button goes to the setting that waits for it. */
	boolean bind(int code) {
		if (binding == null) return false;
		boolean escape = code == InputConstants.KEY_ESCAPE;
		// Without a usable key nobody could open the menu again.
		if (binding.id.equals("menu.key")) {
			if (!escape && code != Keys.MOUSE + InputConstants.MOUSE_BUTTON_LEFT && code != Keys.MOUSE + InputConstants.MOUSE_BUTTON_RIGHT) binding.set(code);
		} else binding.set(escape ? Keys.NONE : code);
		binding = null;
		return true;
	}

	static final int[] COLORS = { 0xFFFFFFFF, 0xFFFFD479, 0xFFFFA05C, 0xFFFF5C5C, 0xFFFF9AD5, 0xFFC7A0FF, 0xFF8FB8FF, 0xFF7FE3E0, 0xFF8FE08A };
	/** Ready colors, and a last one to mix anything else. */
	private void colors(Option o, float right, float mid) {
		float size = 30, step = 42, x = right - taken(o) + 12;
		int now = (int) (long) o.get();
		boolean other = now != 0;
		if (!o.zero.isEmpty()) {
			// Follows the color of the whole HUD.
			swatch(x, mid, size, Hud.color(), now == 0);
			ui.text("=", x + 11, mid + 1, 2, Ui.DARK);
			if (ui.hit(x - 5, mid - 20, size + 10, 40)) o.set(0);
			x += step;
		}
		for (int c : COLORS) {
			swatch(x, mid, size, c, now == c);
			other &= now != c;
			if (ui.hit(x - 5, mid - 20, size + 10, 40)) o.set(c & 0xFFFFFFFFL);
			x += step;
		}
		swatch(x, mid, size, other ? now : Ui.alpha(Ui.WHITE, 0.14f), other || mixing == o);
		if (!other) ui.plus(x + 7, mid - 8, Ui.WHITE);
		if (ui.hit(x - 5, mid - 20, size + 10, 40)) {
			mixing = mixing == o ? null : o;
			if (mixing != null) split(now == 0 ? Hud.color() : now);
		}
	}
	private void swatch(float x, float mid, float size, int color, boolean on) {
		if (on) ui.frame(x - 5, mid - size / 2 - 5, size + 10, size + 10, Ui.WHITE);
		ui.fill(x, mid - size / 2, size, size, color);
	}
	private void split(int color) {
		java.awt.Color.RGBtoHSB(color >> 16 & 255, color >> 8 & 255, color & 255, hsv);
	}
	private void mixer(Option o, float x, float y, float w) {
		float h = 120, side = w - 60;
		int steps = 64;
		for (int i = 0; i < steps; i++) ui.gradient(x + side * i / steps, y, side / steps + 1, h, java.awt.Color.HSBtoRGB(hsv[0], (i + 0.5f) / steps, 1), 0xFF000000);
		for (int i = 0; i < 24; i++) ui.gradient(x + w - 40, y + h * i / 24, 40, h / 24 + 1, java.awt.Color.HSBtoRGB(i / 24f, 1, 1), java.awt.Color.HSBtoRGB((i + 1) / 24f, 1, 1));
		if (ui.hit(x, y, side, h)) square = 1;
		else if (ui.hit(x + w - 40, y, 40, h)) square = 2;
		if (!ui.down) square = 0;
		if (square == 1) {
			hsv[1] = Math.clamp((ui.mx - x) / side, 0, 1);
			hsv[2] = 1 - Math.clamp((ui.my - y) / h, 0, 1);
		}
		if (square == 2) hsv[0] = Math.clamp((ui.my - y) / h, 0, 0.999f);
		if (square != 0) o.set(java.awt.Color.HSBtoRGB(hsv[0], hsv[1], hsv[2]) & 0xFFFFFFFFL);
		ui.frame(x + side * hsv[1] - 7, y + h * (1 - hsv[2]) - 7, 14, 14, hsv[2] > 0.5f ? 0xFF000000 : Ui.WHITE);
		ui.fill(x + w - 44, y + h * hsv[0] - 2, 48, 4, Ui.WHITE);
	}

	static boolean opens(Option o) {
		return !o.options.isEmpty() || Preview.has(o);
	}
	/** Height of what belongs under the line: a color to mix, or a field to type in. */
	float below(Option o) {
		return switch (o.type) {
			case COLOR -> mixing == o ? 136 : 0;
			case TEXT, MACRO -> 62;
			case CHOICE -> fonts(o) ? 120 : 0;
			default -> 0;
		};
	}
	void drawBelow(Option o, float x, float y, float w) {
		if (below(o) == 0) return;
		if (o.type == Option.Type.COLOR) mixer(o, x, y + 4, w);
		else if (fonts(o)) fonts(o, x, y - 4, w);
		else field(o, x, y - 4, w);
	}
	/** Fonts are chosen by what they look like. */
	private static boolean fonts(Option o) {
		return o.id.equals("lyrics.font");
	}
	private void fonts(Option o, float x, float y, float w) {
		int row = (o.choices.size() + 1) / 2;
		float gap = 10, wide = (w - gap * (row - 1)) / row;
		for (int i = 0; i < o.choices.size(); i++) {
			float tx = x + i % row * (wide + gap), ty = y + i / row * 58, lit = ui.move("font" + i, o.get() == i ? 1 : 0, 0.1f);
			ui.box(tx, ty, wide, 48, Ui.alpha(Ui.WHITE, 0.1f + (ui.over(tx, ty, wide, 48) ? 0.08f : 0) * (1 - lit) + 0.9f * lit));
			ui.line(loom.client.lyrics.Lyrics.inFont(o.choices.get(i), i), tx + 16, ty + 24, 3, lit > 0.5f ? Ui.DARK : Ui.WHITE);
			if (ui.hit(tx, ty, wide, 48)) o.set(i);
		}
	}

	/** Everything that unfolds below a feature: its picture, the ready-made looks and its settings. Returns the height. */
	float inside(Option o, float x, float y, float w, float picture) {
		float top = y;
		if (Preview.has(o) && picture > 0) {
			Preview.draw(ui, o, "big", x, y, w, picture, false);
			y += picture + 20;
		}
		Option.Style now = o.style();
		if (!o.styles.isEmpty()) {
			// Many looks take a second row, or nobody could see what they are.
			int all = o.styles.size() + 1, n = all <= 6 ? all : 5;
			float tile = Math.min(184, (w - (n - 1) * 16) / n), h = tile * 0.62f, gap = Math.min(22, (w - n * tile) / (n - 1));
			for (int i = 0; i < all; i++) {
				float tx = x + i % n * (tile + gap), down = i / n * (h + 44), ty = y + down;
				Option.Style s = i < all - 1 ? o.styles.get(i) : null;
				boolean on = s == null ? now == null : s == now;
				if (s != null) Options.as(s.values(), () -> Preview.draw(ui, o, o.id + s.name(), tx, top(o, top, picture) + down, tile, h, true));
				else {
					ui.fill(tx, ty, tile, h, Ui.alpha(Ui.WHITE, 0.06f));
					ui.sliders(tx + tile / 2 - 10, ty + h / 2 - 11, Ui.WHITE);
				}
				float over = ui.move("tile" + o.id + i, on ? 1 : ui.over(tx, ty, tile, h + 30) ? 0.45f : 0, 0.1f);
				if (over > 0) {
					int c = Ui.alpha(Ui.WHITE, over);
					ui.frame(tx - 4, ty - 4, tile + 8, h + 8, c);
					ui.frame(tx - 3, ty - 3, tile + 6, h + 6, c);
				}
				ui.middle(s == null ? "My own" : s.name(), tx + tile / 2, ty + h + 20, 2, on ? Ui.WHITE : Ui.GREY);
				if (ui.hit(tx, ty, tile, h + 30)) {
					if (s != null) {
						s.use();
						own = null;
					} else own = own == o ? null : o;
				}
			}
			y += (all + n - 1) / n * (h + 44);
		}
		// Switched off, the settings step back but the pictures still show what it would look like.
		float alpha = ui.alpha;
		if (o.type == Option.Type.TOGGLE && o.get() == 0) ui.alpha *= 0.5f;
		// With a ready-made look only what goes with every look is there.
		boolean all = o.styles.isEmpty() || now == null || own == o;
		for (Option c : o.options) {
			if (!all && !c.quick) continue;
			row(c, x, y, w, LINE, null, false, false, false);
			drawBelow(c, x, y + LINE, w);
			y += LINE + below(c);
		}
		ui.alpha = alpha;
		return y - top + 10;
	}
	private static float top(Option o, float top, float picture) {
		return Preview.has(o) && picture > 0 ? top + picture + 20 : top;
	}

	void field(Option o, float x, float y, float w) {
		boolean on = typing == o;
		float lit = ui.move("f" + o.id, on ? 1 : ui.over(x, y, w, 52) ? 0.4f : 0, 0.1f);
		ui.box(x, y, w, 52, Ui.alpha(Ui.WHITE, 0.07f + 0.07f * lit));
		if (on) {
			field.draw(ui, x + 18, y + 26, w - 40, o.hint, x, w);
			if (!field.focused) typing = null;
			return;
		}
		if (o.text().isEmpty()) ui.text(ui.fit(o.hint, w - 40, 3), x + 18, y + 26, 3, Ui.alpha(Ui.WHITE, 0.3f));
		else ui.text(ui.fit(o.text(), w - 40, 3), x + 18, y + 26, 3, Ui.WHITE);
		// The same click also puts the cursor where it belongs, one picture later.
		if (ui.pressed && ui.over(x, y, w, 52)) {
			ui.pressed = false;
			edit(o, false);
		}
	}
	boolean editing() {
		return typing != null;
	}
	/** Starts typing. With `fresh`, the first letter replaces everything. */
	void edit(Option o, boolean fresh) {
		typing = o;
		if (o == null) return;
		field.set(o.text());
		if (fresh) field.all();
		field.focused = true;
	}
	/** Keys for the open field. Returns true if the field took it. */
	boolean type(net.minecraft.client.input.KeyEvent event) {
		if (typing == null) return false;
		if (event.key() == InputConstants.KEY_ESCAPE || event.key() == InputConstants.KEY_RETURN) typing = null;
		else if (field.key(event)) typing.text(field.text());
		return true;
	}
	boolean type(net.minecraft.client.input.CharacterEvent event) {
		if (typing == null) return false;
		if (field.type(event)) typing.text(field.text());
		return true;
	}
}
