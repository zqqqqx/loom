package loom.client.ui;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.util.StringUtil;

/** One line to type in, with everything a keyboard usually does: cursor, selection, copy and paste. */
final class Field {
	private final int most;
	private String text = "";
	/** The selection goes from `mark` to `at`, the cursor stands at `at`. */
	private int at, mark;
	/** First letter that is seen, when the text is longer than the field. */
	private int from;
	private boolean dragging;
	boolean focused;

	Field(int most) {
		this.most = most;
	}
	String text() {
		return text;
	}
	void set(String to) {
		text = to;
		at = mark = to.length();
		from = 0;
	}
	void all() {
		mark = 0;
		at = text.length();
	}
	private String selected() {
		return text.substring(Math.min(at, mark), Math.max(at, mark));
	}
	private void put(String s) {
		int a = Math.min(at, mark), b = Math.max(at, mark);
		String clean = StringUtil.filterText(s);
		int room = most - text.length() + b - a;
		if (clean.length() > room) clean = clean.substring(0, Math.max(0, clean.offsetByCodePoints(0, clean.codePointCount(0, Math.max(0, room)))));
		text = text.substring(0, a) + clean + text.substring(b);
		at = mark = a + clean.length();
	}
	/** One letter or one word to the left or right of the cursor. */
	private int step(int by, boolean word) {
		if (!word) return by < 0 ? at == 0 ? 0 : text.offsetByCodePoints(at, -1) : at == text.length() ? at : text.offsetByCodePoints(at, 1);
		int i = at;
		if (by < 0) {
			while (i > 0 && text.charAt(i - 1) == ' ') i--;
			while (i > 0 && text.charAt(i - 1) != ' ') i--;
		} else {
			while (i < text.length() && text.charAt(i) != ' ') i++;
			while (i < text.length() && text.charAt(i) == ' ') i++;
		}
		return i;
	}
	private void go(int to, boolean keep) {
		at = to;
		if (!keep) mark = to;
	}

	/** Returns true if the key was for the field. */
	boolean key(KeyEvent e) {
		if (!focused) return false;
		var board = Minecraft.getInstance().keyboardHandler;
		if (e.isSelectAll()) all();
		else if (e.isCopy()) {
			if (at != mark) board.setClipboard(selected());
		} else if (e.isCut()) {
			if (at != mark) {
				board.setClipboard(selected());
				put("");
			}
		} else if (e.isPaste()) put(board.getClipboard().replaceAll("[\\r\\n]+", " "));
		else switch (e.key()) {
			case InputConstants.KEY_LEFT -> go(at != mark && !e.hasShiftDown() ? Math.min(at, mark) : step(-1, e.hasControlDown()), e.hasShiftDown());
			case InputConstants.KEY_RIGHT -> go(at != mark && !e.hasShiftDown() ? Math.max(at, mark) : step(1, e.hasControlDown()), e.hasShiftDown());
			case InputConstants.KEY_HOME -> go(0, e.hasShiftDown());
			case InputConstants.KEY_END -> go(text.length(), e.hasShiftDown());
			case InputConstants.KEY_BACKSPACE, InputConstants.KEY_DELETE -> {
				if (at == mark) mark = step(e.key() == InputConstants.KEY_BACKSPACE ? -1 : 1, e.hasControlDown());
				put("");
			}
			default -> {
				return false;
			}
		}
		return true;
	}
	boolean type(CharacterEvent e) {
		if (!focused || !e.isAllowedChatCharacter()) return false;
		put(e.codepointAsString());
		return true;
	}

	/** Draws the text between `x` and `x + w` and takes the mouse. Returns true if it was clicked. */
	boolean draw(Ui ui, float x, float mid, float w, String hint, float bx, float bw) {
		boolean clicked = ui.over(bx, mid - 26, bw, 52) && ui.pressed;
		if (clicked) {
			ui.pressed = false;
			focused = dragging = true;
			go(near(ui, ui.mx - x), false);
		} else if (ui.pressed) focused = false;
		if (!ui.down) dragging = false;
		if (dragging) at = near(ui, ui.mx - x);
		at = Math.clamp(at, 0, text.length());
		mark = Math.clamp(mark, 0, text.length());
		// The cursor is always seen.
		from = Math.clamp(from, 0, at);
		while (from < at && ui.width(text.substring(from, at), 3) > w - 6) from++;
		while (!focused && from > 0) from = 0;
		int to = text.length();
		while (to > from && ui.width(text.substring(from, to), 3) > w) to--;
		String seen = text.substring(from, to);
		if (text.isEmpty()) ui.text(ui.fit(hint, w, 3), x, mid, 3, Ui.alpha(Ui.WHITE, focused ? 0.3f : 0.52f));
		int a = Math.clamp(Math.min(at, mark), from, to) - from, b = Math.clamp(Math.max(at, mark), from, to) - from;
		float xa = x + ui.width(seen.substring(0, a), 3), xb = x + ui.width(seen.substring(0, b), 3);
		ui.text(seen.substring(0, a), x, mid, 3, Ui.WHITE);
		if (focused && a < b) ui.fill(xa - 3, mid - 17, xb - xa + 3, 34, Ui.WHITE);
		ui.text(seen.substring(a, b), xa, mid, 3, focused ? Ui.DARK : Ui.WHITE);
		ui.text(seen.substring(b), xb, mid, 3, Ui.WHITE);
		if (focused && a == b && System.nanoTime() / 530_000_000 % 2 == 0) ui.fill(xa - 2, mid - 14, 3, 28, Ui.WHITE);
		return clicked;
	}
	private int near(Ui ui, float x) {
		for (int i = from; i < text.length(); i++) if (ui.width(text.substring(from, i), 3) + ui.width(text.substring(i, i + 1), 3) / 2 > x) return i;
		return text.length();
	}
}
