package loom.client.ui;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import loom.client.Accounts;
import loom.client.Game;
import loom.client.Keys;
import loom.client.Option;
import loom.client.Options;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.PlayerFaceExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;

/** Loom's menu in the game: modules on the left, their settings on the right, and a search that starts by typing. */
public final class MenuScreen extends Game.LoomScreen {
	private static final float W = 1260, H = 740;
	private static final Option DIM = Options.get("menu.dim"), KEY = Options.get("menu.key"), BLUR = Options.get("menu.blur");
	/** Stays the same when the menu is opened again. */
	private static int module, group;
	private static Option open;

	private final Screen before;
	private final Ui ui = new Ui();
	private final Rows rows = new Rows(ui);
	private String search = "";
	private List<Option> found = List.of();
	private List<Option> everything;
	private int chosen;
	private float scroll, room;
	private boolean closing, players;
	private final long opened = System.nanoTime();

	public MenuScreen(Screen before) {
		super("Loom");
		this.before = before;
		Ui.forget();
		Ui.jump("menu", 0);
	}

	@Override
	protected void draw(GuiGraphicsExtractor g) {
		// Behind everything that follows. The game allows this once per picture.
		if (BLUR.active()) {
			g.nextStratum();
			g.blurBeforeThisStratum();
		}
		ui.begin(g);
		float shown = ui.move("menu", closing ? 0 : 1, 0.16f);
		if (closing && shown < 0.03f) {
			ui.end();
			minecraft.gui.setScreen(before);
			return;
		}
		ui.alpha = shown;
		ui.fill(0, 0, ui.w, ui.h, Ui.alpha(0xFF050608, DIM.number() / 100));
		float x = (ui.w - W) / 2, y = (ui.h - H) / 2 + 14 * (1 - shown);
		ui.box(x, y, W, H, Ui.PANEL);
		if (search.isEmpty()) {
			// The list lies on top, so it gets the click first.
			boolean pressed = ui.pressed, listed = players;
			if (listed) ui.pressed = false;
			menu(x, y);
			if (listed) ui.pressed = pressed;
			if (players) players(x + W - 36, y + 96);
		}
		else results(x + 48, y);
		ui.end();
	}

	private void menu(float x, float y) {
		ui.text("LOOM", x + 36, y + 60, 4, Ui.WHITE);
		float left0 = player(x + W - 36, y + 36) - 16;
		ui.box(left0 - 340, y + 36, 340, 52, Ui.alpha(Ui.WHITE, 0.07f));
		ui.lens(left0 - 322, y + 53, Ui.FAINT);
		ui.text("Type to search", left0 - 284, y + 62, 3, Ui.FAINT);

		float line = y + 128;
		for (int i = 0; i < Options.MODULES.size(); i++, line += 72) {
			var m = Options.MODULES.get(i);
			boolean on = i == module;
			float lit = ui.move("m" + i, on ? 1 : ui.over(x + 24, line, 400, 72) ? 0.5f : 0, 0.12f);
			ui.box(x + 24, line, 400, 72, Ui.alpha(Ui.WHITE, 0.11f * lit));
			ui.text(m.option().name, x + 44, line + 36, 3, m.option().get() != 0 ? Ui.WHITE : Ui.FAINT);
			if (!m.option().id.equals("menu")) {
				ui.toggle("t" + m.option().id, x + 360, line + 24, m.option().get() != 0);
				if (ui.hit(x + 348, line + 12, 68, 48)) m.option().turn(1);
			}
			if (ui.hit(x + 24, line, 400, 72) && !on) {
				module = i;
				group = 0;
				show(null);
				Ui.jump("page", 0);
			}
		}
		if (ui.button("Move HUD", x + 36, y + H - 92, 220, 56, true)) minecraft.gui.setScreen(new HudScreen(this));
		ui.right(Keys.name((int) KEY.get()) + " closes", x + W - 36, y + H - 64, 2, Ui.FAINT);

		var m = Options.MODULES.get(module);
		float left = x + 476, width = W - 476 - 44, top = y + 128;
		float tab = left;
		for (int i = 0; i < m.groups().size(); i++) {
			String name = m.groups().get(i).name();
			float w = ui.width(name, 3);
			ui.text(name, tab, top + 30, 3, i == group ? Ui.WHITE : ui.over(tab - 12, top, w + 24, 60) ? Ui.GREY : Ui.FAINT);
			if (ui.hit(tab - 12, top, w + 24, 60) && i != group) {
				group = i;
				show(null);
				Ui.jump("page", 0);
			}
			tab += w + 36;
		}
		ui.fill(left, top + 60, width, 2, Ui.alpha(Ui.WHITE, 0.1f));

		float from = top + 72, height = H - 128 - 72 - 108;
		float page = ui.move("page", 1, 0.16f), alpha = ui.alpha;
		ui.alpha *= page * (m.option().get() != 0 ? 1 : 0.4f);
		ui.clip(left - 24, from, width + 48, height);
		// Hidden lines must not take a click.
		boolean inside = ui.over(left - 24, from, width + 48, height), pressed = ui.pressed;
		ui.pressed &= inside;
		float line2 = from - scroll(height) + 10 * (1 - page);
		float start = line2;
		for (Option o : List.copyOf(m.groups().get(group).options())) {
			boolean is = open == o;
			if (rows.row(o, left, line2, width, 64, null, false, Rows.opens(o), is)) show(is ? null : o);
			line2 += 64;
			float part = ui.move("open" + o.id, is ? 1 : 0, 0.16f);
			if (part > 0) line2 += inner(o, left + 28, line2, width - 28, part);
		}
		room = line2 - start;
		ui.unclip();
		ui.pressed = inside ? ui.pressed : pressed;
		ui.alpha = alpha;
	}
	/** The settings of one feature, unfolding. Returns their height. */
	private float inner(Option o, float x, float y, float w, float part) {
		// Changes to the crosshair are seen right here.
		float preview = o.id.equals("crosshair") ? 132 : 0, full = 8 + preview;
		for (Option c : o.options) full += 64 + Rows.below(c);
		float alpha = ui.alpha;
		ui.alpha *= part * (o.type != Option.Type.TOGGLE || o.get() != 0 ? 1 : 0.5f);
		float line = y - 12 * (1 - part);
		if (preview > 0) {
			ui.box(x, line, w, 116, Ui.alpha(0xFF6F8F5A, 0.5f));
			ui.crosshair(x + w / 2, line + 58);
			line += preview;
		}
		for (Option c : o.options) {
			if (line - y < full * part) {
				rows.row(c, x, line, w, 64, null, false, false, false);
				rows.drawBelow(c, x, line + 64, w);
			}
			line += 64 + Rows.below(c);
		}
		ui.alpha = alpha;
		return full * part;
	}
	private void show(Option o) {
		rows.typing = null;
		open = o;
	}
	private float scroll(float height) {
		scroll = Math.clamp(scroll, 0, Math.max(0, room - height));
		return ui.move("scroll", scroll, 0.1f);
	}

	/** Returns its left edge. */
	private float player(float right, float y) {
		var user = minecraft.getUser();
		String name = ui.fit(user.getName(), 120, 3);
		float w = ui.width(name, 3) + 64;
		ui.box(right - w, y, w, 52, Ui.alpha(Ui.WHITE, 0.1f));
		var info = minecraft.getConnection() == null ? null : minecraft.getConnection().getPlayerInfo(user.getProfileId());
		if (info != null) {
			ui.gameBox(right - w + 10, y + 10, 32);
			PlayerFaceExtractor.extractRenderState(ui.g, info.getSkin(), 0, 0, 16);
			ui.unbox();
		}
		ui.text(name, right - w + (info == null ? 32 : 52), y + 26, 3, Ui.WHITE);
		if (!Accounts.list.isEmpty() && ui.hit(right - w, y, w, 52)) players = true;
		return right - w;
	}

	private void players(float right, float y) {
		var list = Accounts.list;
		String me = minecraft.getUser().getProfileId().toString().replace("-", "");
		String problem = Accounts.problem;
		float w = 420, h = 16 + 60 * list.size() + (problem == null ? 0 : 48), x = right - w;
		ui.box(x, y, w, h, 0xFF17181B);
		float line = y + 8;
		for (var a : list) {
			boolean now = a.uuid().equals(me), able = !now && !a.expired() && Accounts.waiting == null;
			float lit = ui.move("p" + a.uuid(), able && ui.over(x + 8, line, w - 16, 60) ? 1 : 0, 0.1f);
			ui.box(x + 8, line, w - 16, 60, Ui.alpha(Ui.WHITE, 0.1f * lit));
			ui.text(ui.fit(a.name(), 220, 3), x + 28, line + 30, 3, now || able ? Ui.WHITE : Ui.FAINT);
			ui.right(now ? "Playing" : a.uuid().equals(Accounts.waiting) ? "Switching" : a.expired() ? "Signed out" : "", x + w - 28, line + 30, 2, Ui.FAINT);
			if (able && ui.hit(x + 8, line, w - 16, 60)) Accounts.ask(a);
			line += 60;
		}
		if (problem != null) ui.text(ui.fit(problem, w - 56, 2), x + 28, line + 20, 2, Ui.GREY);
		if (ui.pressed && !ui.over(x, y, w, h)) players = false;
		ui.pressed = false;
	}

	private void results(float x, float y) {
		float w = W - 96;
		ui.text(search, x, y + 68, 6, Ui.WHITE);
		if (System.nanoTime() / 530_000_000 % 2 == 0) ui.fill(x + ui.width(search, 6) + 4, y + 45, 5, 46, Ui.WHITE);
		ui.right(found.size() == 1 ? "1 setting" : found.size() + " settings", x + w, y + 68, 2, Ui.FAINT);
		ui.fill(x, y + 124, w, 2, Ui.alpha(Ui.WHITE, 0.1f));
		float from = y + 138, height = H - 138 - 76;
		ui.clip(x - 24, from, w + 48, height);
		boolean inside = ui.over(x - 24, from, w + 48, height), pressed = ui.pressed;
		ui.pressed &= inside;
		float line = from - scroll(height);
		String text = search.trim().toLowerCase(Locale.ROOT);
		for (int i = 0; i < found.size(); i++, line += 84) {
			Option o = found.get(i);
			if (line < from - 84 || line > from + height) continue;
			if (rows.row(o, x, line, w, 84, text, i == chosen, false, false)) {
				chosen = i;
				if (Rows.below(o) > 0) reveal(o);
				else if (o.type == Option.Type.TOGGLE) o.turn(1);
			}
		}
		room = 84 * found.size();
		ui.unclip();
		ui.pressed = inside ? ui.pressed : pressed;
		if (found.isEmpty()) ui.text("Nothing found", x, from + 42, 3, Ui.FAINT);
		ui.text("Arrows and Enter change it", x, y + H - 38, 2, Ui.FAINT);
		ui.right("Esc goes back", x + w, y + H - 38, 2, Ui.FAINT);
	}
	/** Jumps to the place of a setting in the menu. */
	private void reveal(Option o) {
		for (int m = 0; m < Options.MODULES.size(); m++) {
			var groups = Options.MODULES.get(m).groups();
			for (int i = 0; i < groups.size(); i++) for (Option top : groups.get(i).options()) if (top == o || top.options.contains(o)) {
				module = m;
				group = i;
				show(top);
				type("");
				return;
			}
		}
	}

	private void type(String text) {
		search = text;
		if (text.isBlank()) {
			found = List.of();
			scroll = 0;
			return;
		}
		chosen = 0;
		scroll = 0;
		if (everything == null) {
			everything = new ArrayList<>(Options.ALL.values());
			everything.removeIf(o -> o.id.equals("menu"));
			everything.addAll(Vanilla.all());
		}
		found = find(everything, text);
	}
	/** Every word has to match somewhere. Names that start with the text come first. */
	static List<Option> find(List<Option> all, String text) {
		String[] words = text.trim().toLowerCase(Locale.ROOT).split("\\s+");
		record Hit(Option option, int rank) { }
		List<Hit> hits = new ArrayList<>();
		for (Option o : all) {
			String name = o.name.toLowerCase(Locale.ROOT), more = (o.words + " " + o.where).toLowerCase(Locale.ROOT);
			int rank = 0;
			for (String w : words) {
				int at = name.indexOf(w);
				if (at == 0) continue;
				if (at > 0) rank += name.charAt(at - 1) == ' ' ? 1 : 3;
				else if ((" " + more).contains(" " + w)) rank += 4;
				else if (w.length() > 2 && more.contains(w)) rank += 6;
				else rank += 1000;
			}
			if (rank < 1000) hits.add(new Hit(o, rank * 2 + (o.where.startsWith("Minecraft") ? 1 : 0)));
		}
		return hits.stream().sorted(Comparator.comparingInt(Hit::rank)).map(Hit::option).toList();
	}

	/** The menu key was pressed while the menu is open. It closes, except while it is being chosen. */
	public void keyAgain() {
		if (rows.binding == null && rows.typing == null && (search.isEmpty() || KEY.get() >= 224)) closing = true;
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		if (rows.bind(event.key()) || rows.type(event)) return true;
		Option now = chosen < found.size() ? found.get(chosen) : null;
		switch (event.key()) {
			case InputConstants.KEY_ESCAPE -> {
				if (players) players = false;
				else if (search.isEmpty()) closing = true;
				else type("");
			}
			case InputConstants.KEY_BACKSPACE -> {
				if (!search.isEmpty()) type(event.hasControlDown() ? "" : search.substring(0, search.offsetByCodePoints(search.length(), -1)));
			}
			case InputConstants.KEY_DOWN -> choose(1);
			case InputConstants.KEY_UP -> choose(-1);
			case InputConstants.KEY_LEFT -> {
				if (now != null) now.turn(-1);
			}
			case InputConstants.KEY_RIGHT -> {
				if (now != null) now.turn(1);
			}
			case InputConstants.KEY_RETURN -> {
				if (now == null) return true;
				if (now.type == Option.Type.KEY) rows.binding = now;
				else if (Rows.below(now) > 0) reveal(now);
				else if (now.type != Option.Type.NUMBER) now.turn(1);
			}
			default -> {
				return false;
			}
		}
		return true;
	}
	private void choose(int by) {
		if (found.isEmpty()) return;
		chosen = Math.clamp(chosen + by, 0, found.size() - 1);
		float height = H - 138 - 76;
		scroll = Math.clamp(scroll, chosen * 84 + 84 - height, chosen * 84);
	}
	@Override
	public boolean charTyped(CharacterEvent event) {
		// The letter that opened the menu also arrives as text.
		if (System.nanoTime() - opened < 60_000_000) return false;
		if (rows.type(event)) return true;
		if (rows.binding != null || closing || !event.isAllowedChatCharacter() || search.isEmpty() && event.codepoint() == ' ') return false;
		if (search.length() < 30) type(search + event.codepointAsString());
		return true;
	}
	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean twice) {
		if (rows.bind(Keys.MOUSE + event.button())) return true;
		if (event.button() == InputConstants.MOUSE_BUTTON_LEFT) ui.pressed = ui.down = true;
		return true;
	}
	@Override
	public boolean mouseReleased(MouseButtonEvent event) {
		ui.down = false;
		return true;
	}
	@Override
	public boolean mouseScrolled(double x, double y, double dx, double dy) {
		scroll -= (float) dy * 84;
		return true;
	}

	@Override
	public void added() {
		super.added();
		minecraft.textInputManager().startTextInput(this);
	}
	@Override
	public void removed() {
		minecraft.textInputManager().stopTextInput(this);
		Options.save();
		Vanilla.save();
		super.removed();
	}
	@Override
	public boolean isPauseScreen() {
		return false;
	}
}
