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
import loom.client.Setups;
import loom.client.look.Look;
import loom.client.lyrics.Lyrics;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.PlayerFaceExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;

/** Loom's menu: categories on the left, their features on the right, and a search over everything. */
public final class MenuScreen extends Game.LoomScreen {
	private static final float W = 1400, H = 860, TOP = 116, LEFT = 360, WIDE = W - LEFT - 56, ROOM = H - TOP - 36;
	/** Between an open feature and the next one. */
	private static final float GAP = 20;
	private static final Option DIM = Options.get("menu.dim"), KEY = Options.get("menu.key"), BLUR = Options.get("menu.blur");
	/** Stays the same when the menu is opened again. */
	private static int module;
	private static Option open;

	private final Screen before;
	private final Ui ui = new Ui();
	private final Rows rows = new Rows(ui);
	private final Field search = new Field(40), name = new Field(24);
	private List<Option> found = List.of();
	private List<Option> everything;
	private Setups.Setup setup;
	private int chosen;
	/** The arrows went from the search field into the list, so left and right change the setting. */
	private boolean listed;
	private float scroll, room;
	private boolean closing, players, setups;
	private final long opened = System.nanoTime();

	public MenuScreen(Screen before) {
		super("Loom");
		this.before = before;
		Ui.forget();
		Ui.jump("menu", 0);
		Stage.round++;
		setup = Setups.now();
	}

	@Override
	protected void draw(GuiGraphicsExtractor g) {
		Look.update();
		Options.get("lyrics").note = Lyrics.status();
		// Without a world there is nothing behind the menu.
		if (minecraft.level == null) panorama(g);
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
		ui.box(x, y, W, H, 0xEE090A0C);
		// The list lies on top, so it gets the click first.
		boolean pressed = ui.pressed, over = players;
		if (over) ui.pressed = false;
		head(x, y);
		side(x, y);
		ui.fill(x + 308, y + TOP, 1, ROOM, Ui.alpha(Ui.WHITE, 0.1f));
		float page = ui.move("page", 1, 0.16f);
		ui.alpha *= page;
		if (!search.text().isBlank()) results(x + LEFT, y + TOP);
		else if (setups) setups(x + LEFT, y + TOP);
		else features(x + LEFT, y + TOP + 10 * (1 - page));
		ui.alpha = shown;
		if (over) ui.pressed = pressed;
		if (players) players(x + W - 36 - 64, y + 96);
		ui.end();
	}
	private void head(float x, float y) {
		ui.mark(x + 36, y + 44, woven());
		float right = x + W - 36;
		boolean here = settings() && !setups && search.text().isBlank();
		ui.box(right - 52, y + 32, 52, 52, Ui.alpha(Ui.WHITE, here ? 0.2f : ui.over(right - 52, y + 32, 52, 52) ? 0.14f : 0.09f));
		ui.sliders(right - 36, y + 47, Ui.WHITE);
		if (ui.hit(right - 52, y + 32, 52, 52)) page(Options.MODULES.size() - 1);
		float left = player(right - 64, y + 32) - 12;
		ui.box(left - 360, y + 32, 360, 52, Ui.alpha(Ui.WHITE, search.focused ? 0.14f : 0.09f));
		if (search.focused) ui.frame(left - 360, y + 32, 360, 52, Ui.alpha(Ui.WHITE, 0.8f));
		ui.lens(left - 342, y + 48, search.focused ? Ui.WHITE : Ui.FAINT);
		boolean clear = !search.text().isEmpty();
		if (clear) {
			ui.cross(left - 36, y + 50, ui.over(left - 46, y + 38, 40, 40) ? Ui.WHITE : Ui.FAINT);
			if (ui.hit(left - 46, y + 38, 40, 40)) type("");
		}
		search.draw(ui, left - 306, y + 58, clear ? 250 : 290, "Search", left - 360, 360);
	}
	/** The name is woven once when the menu opens. */
	private float woven() {
		return ui.still() ? 1 : Math.min(1, (System.nanoTime() - opened) / 9e8f);
	}
	private boolean settings() {
		return module == Options.MODULES.size() - 1;
	}
	private void page(int to) {
		module = to;
		setups = false;
		type("");
		search.focused = false;
		show(null);
		scroll = 0;
		Ui.jump("scroll", 0);
		Ui.jump("page", 0);
	}
	private void side(float x, float y) {
		float line = y + TOP;
		for (int i = 0; i < Options.MODULES.size() - 1; i++, line += 64) {
			var m = Options.MODULES.get(i);
			boolean on = i == module && !setups && search.text().isBlank();
			float lit = ui.move("m" + i, on ? 1 : ui.over(x + 20, line, 268, 64) ? 0.45f : 0, 0.12f);
			ui.box(x + 20, line, 268, 64, Ui.alpha(Ui.WHITE, 0.11f * lit));
			ui.text(m.option().name, x + 40, line + 32, 3, m.option().get() == 0 ? Ui.FAINT : Ui.alpha(Ui.WHITE, 0.78f + 0.22f * lit));
			if (ui.hit(x + 20, line, 268, 64)) page(i);
		}
		float low = y + H - 36;
		ui.text("Setup", x + 36, low - 136, 2, Ui.FAINT);
		float lit = ui.move("setup", setups ? 1 : ui.over(x + 36, low - 118, 236, 52) ? 0.5f : 0, 0.12f);
		ui.box(x + 36, low - 118, 236, 52, Ui.alpha(Ui.WHITE, 0.09f + 0.09f * lit));
		ui.text(ui.fit(setup == null ? "My own" : setup.name(), 160, 3), x + 54, low - 92, 3, Ui.WHITE);
		ui.chevron(x + 246, low - 92, setups, Ui.WHITE);
		if (ui.hit(x + 36, low - 118, 236, 52)) {
			boolean to = !setups;
			page(module);
			setups = to;
		}
		if (ui.button("Edit HUD", x + 36, low - 52, 236, 52, true)) minecraft.gui.setScreen(new HudScreen(this));
	}

	/** Starts an area that scrolls and returns where its content begins. */
	private float area(float x, float y, float height) {
		scroll = Math.clamp(scroll, 0, Math.max(0, room - height));
		ui.clip(x - 24, y, WIDE + 48, height);
		// Hidden lines must not take a click.
		pressed = ui.pressed;
		inside = ui.over(x - 24, y, WIDE + 48, height);
		ui.pressed &= inside;
		return y - ui.move("scroll", scroll, 0.1f);
	}
	private boolean pressed, inside;
	private void leave(float x, float y, float height, float content) {
		// While something unfolds the end is further down than what is drawn yet.
		room = Math.max(content, open != null && heights.containsKey(open) && !setups && search.text().isBlank() ? Options.MODULES.get(module).options().size() * 64 + heights.get(open) : 0);
		ui.unclip();
		ui.pressed = inside ? ui.pressed : pressed;
		if (room <= height) return;
		float bar = height * height / room, at = ui.move("scroll", scroll, 0.1f) / (room - height) * (height - bar);
		ui.fill(x + WIDE + 30, y + at, 4, bar, Ui.alpha(Ui.WHITE, 0.25f));
	}

	private void features(float x, float y) {
		var m = Options.MODULES.get(module);
		if (m.option().get() == 0) {
			ui.middle(m.option().name + " is switched off", x + WIDE / 2, y + ROOM / 2 - 40, 3, Ui.GREY);
			if (ui.button("Switch on", x + WIDE / 2 - 110, y + ROOM / 2, 220, 52, true)) m.option().set(1);
			return;
		}
		float line = area(x, y, ROOM), start = line;
		// A module that is off is still there, but nothing of it runs.
		if (settings()) {
			ui.text("Modules", x, line + 20, 2, Ui.FAINT);
			line += 44;
			for (var other : Options.MODULES) {
				if (other == m) continue;
				if (rows.row(other.option(), x, line, WIDE, 72, null, false, false, false)) other.option().turn(1);
				line += 72;
			}
			ui.text("Menu and HUD", x, line + 32, 2, Ui.FAINT);
			line += 56;
		}
		for (Option o : m.options()) {
			boolean is = open == o;
			float part = ui.move("open" + o.id, is ? 1 : 0, 0.16f);
			// An open feature and its settings lie on one card, so the next feature is clearly another one.
			if (part > 0) ui.box(x - 20, line, WIDE + 40, 64 + (heights.getOrDefault(o, 300f) - GAP) * part, Ui.alpha(Ui.WHITE, 0.06f * part));
			if (line < y + ROOM && line > y - 64) {
				if (rows.row(o, x, line, WIDE, 64, null, false, Rows.opens(o), is) && Rows.opens(o)) show(is ? null : o);
			}
			line += 64;
			if (part > 0) line += unfold(o, x, line, part);
		}
		leave(x, y, ROOM, line - start);
	}
	/** Heights from the last picture, because the content is only measured while it is drawn. */
	private final java.util.Map<Option, Float> heights = new java.util.HashMap<>();
	private Option bring;
	private float unfold(Option o, float x, float y, float part) {
		float alpha = ui.alpha, full = heights.getOrDefault(o, 300f);
		ui.alpha *= part;
		// Closing lines keep their place but take no clicks.
		boolean was = ui.pressed;
		if (part < 0.9f) ui.pressed = false;
		ui.clip(x - 24, y, WIDE + 48, Math.max(1, full * part));
		heights.put(o, 14 + rows.inside(o, x + 12, y + 14 - 16 * (1 - part), WIDE - 24, 216) + GAP);
		if (bring == o) {
			// As much of it as possible comes into the picture, but never less than its name.
			float at = Options.MODULES.get(module).options().indexOf(o) * 64;
			scroll = Math.min(at, Math.max(scroll, at + 64 + heights.get(o) - ROOM));
			bring = null;
		}
		ui.unclip();
		if (part < 0.9f) ui.pressed = was;
		ui.alpha = alpha;
		return full * part;
	}
	/** For the tests. */
	public void go(int module, int line) {
		page(module);
		show(Options.MODULES.get(module).options().get(line));
	}
	public String searched() {
		return search.text();
	}
	public static boolean pictured(Option o) {
		return Preview.has(o);
	}
	private void show(Option o) {
		rows.edit(null, false);
		rows.own = rows.mixing = null;
		open = bring = o;
	}

	private void setups(float x, float y) {
		float line = area(x, y, ROOM) + 4, start = line, w = (WIDE - 32) / 2, h = w * 0.54f;
		int i = 0;
		for (var s : Setups.ready()) {
			tile(s, x + i % 2 * (w + 32), line + i / 2 * (h + 50), w, h);
			i++;
		}
		line += (i + 1) / 2 * (h + 50) + 8;
		float at = x;
		for (var s : List.copyOf(Setups.own())) {
			float wide = ui.width(s.name(), 3) + 72;
			if (at + wide > x + WIDE) {
				at = x;
				line += 64;
			}
			boolean on = s == setup;
			ui.box(at, line, wide, 52, Ui.alpha(Ui.WHITE, on ? 1 : ui.over(at, line, wide, 52) ? 0.16f : 0.1f));
			ui.text(s.name(), at + 20, line + 26, 3, on ? Ui.DARK : Ui.WHITE);
			ui.cross(at + wide - 32, line + 18, on ? Ui.DARK : ui.over(at + wide - 42, line, 42, 52) ? Ui.WHITE : Ui.FAINT);
			if (ui.hit(at + wide - 42, line, 42, 52)) {
				Setups.remove(s);
				setup = Setups.now();
			} else if (ui.hit(at, line, wide, 52)) use(s);
			at += wide + 12;
		}
		if (at + 540 > x + WIDE) {
			at = x;
			line += 64;
		}
		ui.box(at, line, 400, 52, Ui.alpha(Ui.WHITE, name.focused ? 0.14f : 0.07f));
		name.draw(ui, at + 18, line + 26, 364, "Save this as", at, 400);
		ui.alpha *= name.text().isBlank() ? 0.4f : 1;
		if (ui.button("Save", at + 412, line, 110, 52, false)) keep();
		leave(x, y, ROOM, line + 60 - start);
	}
	private void tile(Setups.Setup s, float x, float y, float w, float h) {
		var places = new java.util.LinkedHashMap<>(Options.PLACES);
		Options.PLACES.clear();
		Options.PLACES.putAll(s.places());
		try {
			Options.as(s.all(), () -> Preview.setup(ui, "setup" + s.name(), x, y, w, h));
		} finally {
			Options.PLACES.clear();
			Options.PLACES.putAll(places);
		}
		float lit = ui.move("s" + s.name(), s == setup ? 1 : ui.over(x, y, w, h + 48) ? 0.45f : 0, 0.12f);
		for (int i = 2; i < 5 && lit > 0; i++) ui.frame(x - i, y - i, w + 2 * i, h + 2 * i, Ui.alpha(Ui.WHITE, lit));
		ui.text(s.name(), x, y + h + 24, 3, Ui.WHITE);
		ui.right(s.text(), x + w, y + h + 24, 2, Ui.FAINT);
		if (ui.hit(x, y, w, h + 48)) use(s);
	}
	private void use(Setups.Setup s) {
		if (s == setup) return;
		s.use();
		setup = s;
		Options.save();
	}
	private void keep() {
		if (name.text().isBlank()) return;
		Setups.save(name.text().strip());
		name.set("");
		name.focused = false;
		setup = Setups.now();
	}

	/** Returns its left edge. */
	private float player(float right, float y) {
		var user = minecraft.getUser();
		String name = ui.fit(user.getName(), 150, 3);
		float w = ui.width(name, 3) + 104;
		ui.box(right - w, y, w, 52, Ui.alpha(Ui.WHITE, players ? 0.18f : ui.over(right - w, y, w, 52) ? 0.14f : 0.09f));
		ui.gameBox(right - w + 12, y + 10, 32);
		PlayerFaceExtractor.extractRenderState(ui.g, Props.me(), 0, 0, 16);
		ui.unbox();
		ui.text(name, right - w + 56, y + 26, 3, Ui.WHITE);
		ui.chevron(right - 24, y + 26, players, Ui.WHITE);
		if (ui.hit(right - w, y, w, 52)) {
			players = true;
			Accounts.problem = null;
		}
		return right - w;
	}

	private void players(float right, float y) {
		var list = Accounts.list;
		String me = minecraft.getUser().getProfileId().toString().replace("-", "");
		// Says why there is nothing to choose instead of doing nothing.
		String note = Accounts.problem != null ? Accounts.problem : !Accounts.linked() ? "Start the game with Loom to switch" : list.isEmpty() ? "Allow switching in Loom's settings" : list.size() < 2 ? "Add another account in Loom" : minecraft.getCurrentServer() != null ? "You join the same server again" : "";
		float w = 460, h = 16 + 64 * list.size() + (note.isEmpty() ? 0 : 48), x = right - w;
		ui.box(x, y, w, h, 0xFF17181B);
		float line = y + 8;
		for (var a : list) {
			boolean now = a.uuid().equals(me), able = !now && !a.expired() && Accounts.waiting == null;
			float lit = ui.move("p" + a.uuid(), now ? 0.8f : able && ui.over(x + 8, line, w - 16, 64) ? 1 : 0, 0.1f);
			ui.box(x + 8, line, w - 16, 64, Ui.alpha(Ui.WHITE, 0.1f * lit));
			ui.text(ui.fit(a.name(), 260, 3), x + 28, line + 32, 3, now || able ? Ui.WHITE : Ui.FAINT);
			ui.right(now ? "Playing" : a.uuid().equals(Accounts.waiting) ? "Switching" : a.expired() ? "Sign in again in Loom" : "Switch", x + w - 28, line + 32, 2, Ui.FAINT);
			if (able && ui.hit(x + 8, line, w - 16, 64)) Accounts.ask(a);
			line += 64;
		}
		if (!note.isEmpty()) ui.text(ui.fit(note, w - 56, 2), x + 28, line + 24, 2, Ui.GREY);
		if (ui.pressed && !ui.over(x, y, w, h)) players = false;
		ui.pressed = false;
	}

	private static final float HIT = 80;
	private void results(float x, float y) {
		ui.text(found.isEmpty() ? "Nothing found" : found.size() == 1 ? "1 setting" : found.size() + " settings", x, y + 16, 2, Ui.FAINT);
		float from = y + 40, height = ROOM - 40, line = area(x, from, height), start = line;
		String text = search.text().trim().toLowerCase(Locale.ROOT);
		for (int i = 0; i < found.size(); i++) {
			Option o = found.get(i);
			if (line > from - HIT && line < from + height && rows.row(o, x, line, WIDE, HIT, text, i == chosen, false, false)) {
				chosen = i;
				listed = true;
				if (o.type == Option.Type.TOGGLE && !Rows.opens(o)) o.turn(1);
				else if (!o.where.startsWith("Minecraft")) {
					reveal(o);
					break;
				}
			}
			line += HIT;
			if (o.type == Option.Type.COLOR) {
				rows.drawBelow(o, x, line, WIDE);
				line += rows.below(o);
			}
		}
		leave(x, from, height, line - start);
	}
	/** Jumps to the place of a setting in the menu. */
	private void reveal(Option o) {
		if (Options.MODULES.stream().anyMatch(m -> m.option() == o)) {
			page(Options.MODULES.size() - 1);
			return;
		}
		for (int m = 0; m < Options.MODULES.size(); m++) for (Option top : Options.MODULES.get(m).options()) if (top == o || within(top, o)) {
			page(m);
			if (Rows.opens(top)) show(top);
			if (top != o) rows.own = top;
			scroll = Math.max(0, Options.MODULES.get(m).options().indexOf(top) * 64 - 64);
			return;
		}
	}
	private static boolean within(Option top, Option o) {
		return top.options.contains(o) || top.options.stream().anyMatch(c -> within(c, o));
	}

	private void type(String text) {
		search.set(text);
		typed();
	}
	private void typed() {
		String text = search.text();
		chosen = 0;
		listed = false;
		scroll = 0;
		if (text.isBlank()) {
			found = List.of();
			return;
		}
		if (everything == null) {
			everything = new ArrayList<>(Options.ALL.values());
			everything.remove(Options.MODULES.getLast().option());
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

	/** The menu key was pressed while the menu is open. It closes, except while it could be meant as a letter. */
	public void keyAgain() {
		if (rows.binding == null && (!typing() || KEY.get() >= 224)) closing = true;
	}
	private boolean typing() {
		return rows.editing() || search.focused || name.focused;
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		if (rows.bind(event.key()) || rows.type(event)) return true;
		if (name.focused) {
			if (event.key() == InputConstants.KEY_RETURN) keep();
			else if (event.key() == InputConstants.KEY_ESCAPE) name.focused = false;
			else name.key(event);
			return true;
		}
		Option now = chosen < found.size() ? found.get(chosen) : null;
		switch (event.key()) {
			case InputConstants.KEY_ESCAPE -> {
				if (players) players = false;
				else if (!search.text().isEmpty()) type("");
				else if (setups) page(module);
				else closing = true;
				search.focused = false;
			}
			case InputConstants.KEY_DOWN, InputConstants.KEY_UP -> choose(event.key() == InputConstants.KEY_DOWN ? 1 : -1);
			case InputConstants.KEY_RETURN -> {
				if (now == null) return true;
				if (now.type == Option.Type.KEY) rows.binding = now;
				else if (now.type == Option.Type.TOGGLE || now.type == Option.Type.CHOICE) now.turn(1);
				else if (!now.where.startsWith("Minecraft")) reveal(now);
			}
			default -> {
				if (listed && now != null && (event.key() == InputConstants.KEY_LEFT || event.key() == InputConstants.KEY_RIGHT)) {
					now.turn(event.key() == InputConstants.KEY_LEFT ? -1 : 1);
					return true;
				}
				// Ctrl+F goes to the search from everywhere, and the other shortcuts work there without a click.
				if (event.hasControlDown() && event.shortcutKey() == 'f') search.focused = true;
				boolean was = search.focused;
				search.focused |= !search.text().isEmpty() || event.isPaste();
				String before = search.text();
				boolean used = search.key(event);
				if (!used) search.focused = was;
				if (!before.equals(search.text())) typed();
				return used;
			}
		}
		return true;
	}
	private void choose(int by) {
		if (found.isEmpty()) return;
		// The first arrow only goes into the list.
		if (listed) chosen = Math.clamp(chosen + by, 0, found.size() - 1);
		listed = true;
		scroll = Math.clamp(scroll, chosen * HIT + HIT - ROOM + 40, chosen * HIT);
	}
	@Override
	public boolean charTyped(CharacterEvent event) {
		// The letter that opened the menu also arrives as text.
		if (System.nanoTime() - opened < 60_000_000) return false;
		if (rows.type(event) || name.type(event)) return true;
		if (rows.binding != null || closing || !event.isAllowedChatCharacter() || search.text().isEmpty() && event.codepoint() == ' ') return false;
		// Typing anywhere starts the search.
		search.focused = true;
		search.type(event);
		typed();
		return true;
	}
	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean twice) {
		if (rows.bind(Keys.MOUSE + event.button())) return true;
		if (event.button() == InputConstants.MOUSE_BUTTON_LEFT) ui.pressed = ui.down = true;
		listed = false;
		return true;
	}
	@Override
	public boolean mouseReleased(MouseButtonEvent event) {
		ui.down = false;
		// A slider or a switch may have made a setup into something of its own.
		setup = Setups.now();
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
