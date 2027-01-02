package loom.client.ui;

import com.mojang.blaze3d.platform.InputConstants;
import loom.client.Keys;
import loom.client.Option;

/** Draws settings with their controls. The menu, the search and the screen editor share this. */
final class Rows {
	/** The slider being dragged and the key being chosen. */
	Option dragging, binding, typing;
	/** The whole text is selected, so typing replaces it. */
	boolean fresh;
	private final Ui ui;

	Rows(Ui ui) {
		this.ui = ui;
	}

	/** One line. With `found`, the name shows what matched and where the setting lives. Returns true if the name was clicked. */
	boolean row(Option o, float x, float y, float w, float height, String found, boolean chosen, boolean more, boolean open) {
		float mid = y + height / 2;
		boolean over = ui.over(x - 24, y, w + 48, height);
		float lit = ui.move("row" + o.id, chosen ? 1 : over ? 0.55f : 0, 0.1f);
		if (lit > 0) ui.box(x - 24, y, w + 48, height, Ui.alpha(Ui.WHITE, 0.09f * lit));
		boolean off = o.type == Option.Type.TOGGLE && o.get() == 0;
		int tone = off ? Ui.FAINT : Ui.WHITE;
		float room = w - (o.type == Option.Type.NUMBER ? 450 : 160);
		if (found == null) {
			String note = o.blocked() ? "Off on this server" : o.note;
			ui.text(ui.fit(o.shortName(), room, 3), x, note.isEmpty() ? mid : mid - 11, 3, tone);
			if (!note.isEmpty()) ui.text(ui.fit(note, room, 2), x, mid + 15, 2, o.blocked() ? 0xFFFFD479 : Ui.FAINT);
			if (more) ui.chevron(x + w - 80, mid, open, Ui.FAINT);
		} else {
			marked(ui.fit(o.name, room, 3), found, x, mid - 15);
			ui.text(ui.fit(o.where, room, 2), x, mid + 18, 2, Ui.FAINT);
		}
		control(o, x + w, mid);
		return ui.hit(x - 24, y, w + 48, height);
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

	/** Draws the control with its right edge at `right`. */
	private void control(Option o, float right, float mid) {
		switch (o.type) {
			case TOGGLE -> {
				ui.toggle("t" + o.id, right - 44, mid - 12, o.get() != 0);
				if (ui.hit(right - 56, mid - 24, 68, 48)) o.turn(1);
			}
			case NUMBER -> {
				ui.right(ui.fit(o.shown(), 130, 3), right, mid, 3, Ui.WHITE);
				if (slider(o, right - 420, mid, 270, o.part())) o.setPart(part(right - 420, 270));
			}
			case CHOICE -> {
				float w = ui.width(o.shown(), 3) + 36;
				if (chip(o, o.shown(), right, mid, w, false)) o.turn(1);
			}
			case KEY, MACRO -> {
				boolean asks = binding == o;
				String text = asks ? "Press a key" : o.shown();
				if (chip(o, text, right, mid, Math.max(44, ui.width(text, 3) + 28), asks)) binding = o;
			}
			case TEXT -> { }
			case BUTTON -> {
				if (chip(o, "Open", right, mid, ui.width("Open", 3) + 36, false)) o.run.run();
			}
			case COLOR -> {
				ui.box(right - 44, mid - 14, 44, 28, Ui.alpha(Ui.WHITE, 0.3f));
				ui.fill(right - 41, mid - 11, 38, 22, (int) (long) o.get());
			}
		}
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

	static final int[] COLORS = { 0xFFFFFFFF, 0xFFFFD479, 0xFFFFA05C, 0xFFFF7A7A, 0xFFFF9AD5, 0xFFC7A0FF, 0xFF8FB8FF, 0xFF7FE3E0, 0xFF8FE08A };
	/** A line of colors under a color setting. */
	void colors(Option o, float x, float y, float w) {
		float size = 32, gap = 14;
		for (int i = 0; i < COLORS.length; i++) {
			float cx = x + i * (size + gap);
			boolean on = (int) (long) o.get() == COLORS[i];
			if (on) ui.frame(cx - 5, y - 5, size + 10, size + 10, Ui.WHITE);
			ui.fill(cx, y, size, size, COLORS[i]);
			if (ui.hit(cx - 5, y - 5, size + 10, size + 10)) o.set(COLORS[i] & 0xFFFFFFFFL);
		}
	}

	static boolean opens(Option o) {
		return !o.options.isEmpty();
	}
	/** Height of what belongs under the line: the colors, or a field to type in. */
	static float below(Option o) {
		return switch (o.type) {
			case COLOR -> 52;
			case TEXT, MACRO -> 62;
			default -> 0;
		};
	}
	void drawBelow(Option o, float x, float y, float w) {
		if (o.type == Option.Type.COLOR) colors(o, x, y + 2, w);
		else if (below(o) > 0) field(o, x, y - 8, w);
	}
	void field(Option o, float x, float y, float w) {
		boolean on = typing == o;
		float lit = ui.move("f" + o.id, on ? 1 : ui.over(x, y, w, 52) ? 0.4f : 0, 0.1f);
		ui.box(x, y, w, 52, Ui.alpha(Ui.WHITE, 0.07f + 0.07f * lit));
		String text = o.text();
		float room = w - 40;
		// The end stays visible while typing.
		while (on && ui.width(text, 3) > room) text = text.substring(1);
		if (on && fresh) ui.fill(x + 15, y + 11, ui.width(text, 3) + 6, 30, Ui.alpha(Ui.WHITE, 0.25f));
		if (text.isEmpty() && !on) ui.text(ui.fit(o.hint, room, 3), x + 18, y + 26, 3, Ui.alpha(Ui.WHITE, 0.3f));
		else ui.text(ui.fit(text, room, 3), x + 18, y + 26, 3, Ui.WHITE);
		if (on && System.nanoTime() / 530_000_000 % 2 == 0) ui.fill(x + 20 + ui.width(text, 3), y + 14, 3, 24, Ui.WHITE);
		if (ui.hit(x, y, w, 52)) {
			typing = o;
			fresh = false;
		}
		else if (on && ui.pressed) typing = null;
	}
	/** Keys for the open field. Returns true if the field took it. */
	boolean type(net.minecraft.client.input.KeyEvent event) {
		if (typing == null) return false;
		String text = typing.text();
		switch (event.key()) {
			case InputConstants.KEY_ESCAPE, InputConstants.KEY_RETURN -> typing = null;
			case InputConstants.KEY_BACKSPACE -> {
				if (!text.isEmpty()) typing.text(fresh || event.hasControlDown() ? "" : text.substring(0, text.offsetByCodePoints(text.length(), -1)));
				fresh = false;
			}
			default -> {
				if (event.isPaste()) add(net.minecraft.client.Minecraft.getInstance().keyboardHandler.getClipboard());
			}
		}
		return true;
	}
	boolean type(net.minecraft.client.input.CharacterEvent event) {
		if (typing == null) return false;
		if (event.isAllowedChatCharacter()) add(event.codepointAsString());
		return true;
	}
	private void add(String more) {
		String all = (fresh ? "" : typing.text()) + more.replaceAll("[\\r\\n]", " ");
		fresh = false;
		typing.text(all.length() > 250 ? all.substring(0, 250) : all);
	}
}
