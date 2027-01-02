package loom.client.ui;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import loom.client.Game;
import loom.client.Keys;
import loom.client.Option;
import loom.client.Options;
import loom.client.hud.Hud;
import loom.client.hud.HudPart;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;

/** Arranges the parts on the screen: drag them, pull a corner for the size, click for the look, add and remove. */
public final class HudScreen extends Game.LoomScreen {
	private static final float SNAP = 9, EDGE = 48, PAD = 14, PANEL = 980;
	/** What one step back restores: all places, and the size and switch of every part. */
	private record Step(Map<String, float[]> places, Map<Option, Double> values) { }

	private final Screen before;
	private final Ui ui = new Ui();
	private final Rows rows = new Rows(ui);
	private final Field search = new Field(24);
	private final Deque<Step> undo = new ArrayDeque<>();
	/** `hot` is below the mouse. Its buttons reach a little over its edge. */
	private HudPart held, chosen, sized, hot;
	private float gx, gy, startX, startY, startSize, startWide;
	private boolean moved, adding;
	private float scroll, room, tall = 300;

	public HudScreen(Screen before) {
		super("Edit HUD");
		this.before = before;
		Ui.forget();
		Stage.round++;
	}

	private void remember() {
		Map<Option, Double> values = new LinkedHashMap<>();
		for (HudPart p : Hud.PARTS) {
			values.put(p.option, p.option.get());
			values.put(p.size, p.size.get());
		}
		undo.push(new Step(new HashMap<>(Options.PLACES), values));
	}
	private void back() {
		if (undo.isEmpty()) return;
		Step s = undo.pop();
		s.values.forEach((o, v) -> {
			if (o.get() != v) o.set(v);
		});
		Options.PLACES.clear();
		Options.PLACES.putAll(s.places);
		Options.placed();
		if (chosen != null && !chosen.option.active()) chosen = null;
	}

	@Override
	protected void draw(GuiGraphicsExtractor g) {
		if (minecraft.level == null) panorama(g);
		ui.begin(g);
		ui.fill(0, 0, ui.w, ui.h, 0x38050608);
		// What lies on top gets the click first, but is drawn last.
		boolean pressed = ui.pressed;
		float bar = 402, bx = (ui.w - bar) / 2;
		float[] at = chosen == null || adding ? null : panelPlace();
		boolean onTop = adding || ui.over(bx, 36, bar, 80) || at != null && ui.over(at[0], at[1], PANEL, tall);
		if (onTop) ui.pressed = false;
		parts();
		ui.pressed = pressed && onTop;
		if (chosen != null && held == null && sized == null && !adding) panel(panelPlace());
		// The click that opens the list is not one into it.
		boolean open = adding;
		if (open) ui.pressed = false;
		bar(bx, bar);
		ui.pressed = open && pressed;
		if (adding) add();
		ui.end();
	}
	private void bar(float x, float w) {
		ui.box(x, 36, w, 80, Ui.PANEL);
		float hover = ui.move("add", ui.over(x + 14, 50, 126, 52) ? 1 : 0, 0.12f);
		ui.box(x + 14, 50, 126, 52, Ui.alpha(Ui.WHITE, 0.1f + 0.08f * hover));
		ui.plus(x + 32, 67, Ui.WHITE);
		ui.text("Add", x + 62, 76, 3, Ui.WHITE);
		if (ui.hit(x + 14, 50, 126, 52)) {
			adding = true;
			scroll = 0;
			search.set("");
			search.focused = true;
			Ui.jump("adding", 0);
		}
		ui.alpha = undo.isEmpty() ? 0.4f : 1;
		if (ui.button("Undo", x + 152, 50, 112, 52, false)) back();
		ui.alpha = 1;
		if (ui.button("Done", x + 276, 50, 112, 52, true)) minecraft.gui.setScreen(before);
	}

	private void parts() {
		HudPart under = null;
		for (HudPart p : Hud.PARTS) {
			if (!p.option.active()) continue;
			float s = p.scale(), w = p.wide() * s, h = p.high() * s;
			// Parts glide to where they belong, also when they snap or come back.
			float x = ui.move("x" + p.option.id, p.x(ui, true), held == p ? 0.05f : 0.14f), y = ui.move("y" + p.option.id, p.y(ui, true), held == p ? 0.05f : 0.14f);
			boolean live = minecraft.player != null && p.width(false) != 0;
			p.paint(ui, x, y, s, !live);
			float reach = hot == p || chosen == p ? PAD + 16 : PAD;
			boolean over = held == null && sized == null && ui.over(x - reach, y - reach, w + 2 * reach, h + 2 * reach);
			if (over) under = p;
			boolean strong = held == p || chosen == p || sized == p;
			float lit = ui.move("f" + p.option.id, strong ? 1 : over ? 0.7f : 0.25f, 0.1f), e = PAD;
			ui.frame(x - e, y - e, w + 2 * e, h + 2 * e, Ui.alpha(Ui.WHITE, lit));
			if (strong) ui.frame(x - e - 1, y - e - 1, w + 2 * e + 2, h + 2 * e + 2, Ui.WHITE);
			if ((strong || over) && held == null) corners(p, x - e, y - e, w + 2 * e, h + 2 * e, w);
		}
		hot = under;
		if (sized != null) {
			if (!ui.down) sized = null;
			else {
				double to = startSize * Math.max(0.1, (startWide + side(sized) * (ui.mx - startX)) / startWide);
				// The far corner stays where it is, because the part holds on to an edge of the screen.
				if (Math.abs(sized.size.get() - to) >= sized.size.step / 2) sized.size.set(to);
			}
			return;
		}
		if (ui.pressed) {
			ui.pressed = false;
			held = under;
			if (under == null) chosen = null;
			else {
				startX = ui.mx;
				startY = ui.my;
				gx = ui.mx - under.x(ui, true);
				gy = ui.my - under.y(ui, true);
				moved = false;
			}
		}
		if (held == null) return;
		if (!ui.down) {
			if (!moved) chosen = chosen == held ? null : held;
			held = null;
			return;
		}
		if (!moved && Math.hypot(ui.mx - startX, ui.my - startY) < 5) return;
		if (!moved) {
			remember();
			moved = true;
		}
		drag(held);
	}
	/** Which way the mouse goes to make a part bigger: it grows away from the edge it holds on to. */
	private static int side(HudPart p) {
		return p.place()[0] > 0.5f ? -1 : 1;
	}
	private void corners(HudPart p, float x, float y, float w, float h, float wide) {
		float s = 32;
		// Away from the edge of the screen, so both are always reachable.
		float cx = side(p) < 0 ? x : x + w, cy = p.place()[1] > 0.5f ? y : y + h, ox = side(p) < 0 ? x + w : x, oy = p.place()[1] > 0.5f ? y + h : y;
		float rx = cx, ry = cy == y ? y + h : y;
		if (h < 60) {
			rx = ox;
			ry = cy;
		}
		ui.box(rx - s / 2, ry - s / 2, s, s, ui.over(rx - s / 2, ry - s / 2, s, s) ? 0xFFFF7A7A : Ui.WHITE);
		ui.cross(rx - 8, ry - 8, Ui.DARK);
		ui.box(cx - s / 2, cy - s / 2, s, s, Ui.WHITE);
		boolean down = (cx == x) != (cy == y);
		for (int i = 0; i < 6; i++) ui.fill(cx - 9 + 3 * i, down ? cy + 6 - 3 * i : cy - 9 + 3 * i, 4, 4, Ui.DARK);
		if (ui.hit(rx - s / 2, ry - s / 2, s, s)) {
			remember();
			p.option.set(0);
			if (chosen == p) chosen = null;
		} else if (ui.hit(cx - s / 2, cy - s / 2, s, s)) {
			remember();
			sized = p;
			chosen = p;
			startX = ui.mx;
			startSize = p.size.number();
			startWide = Math.max(20, wide);
		}
	}
	private void drag(HudPart p) {
		float w = p.wide() * p.scale(), h = p.high() * p.scale();
		float x = ui.mx - gx, y = ui.my - gy;
		float[] bx = { Float.NaN, SNAP }, by = { Float.NaN, SNAP };
		float lx = Float.NaN, ly = Float.NaN;
		// Each try: where the part would stand, and where the line is drawn.
		float[][] tx = { { EDGE, EDGE }, { ui.w - EDGE - w, ui.w - EDGE }, { (ui.w - w) / 2, ui.w / 2 } };
		float[][] ty = { { EDGE, EDGE }, { ui.h - EDGE - h, ui.h - EDGE }, { (ui.h - h) / 2, ui.h / 2 } };
		// With Shift it goes exactly where the mouse is.
		boolean free = Keys.down(InputConstants.KEY_LSHIFT);
		if (!free) {
			for (float[] t : tx) lx = snap(bx, x, t, lx);
			for (float[] t : ty) ly = snap(by, y, t, ly);
			for (HudPart o : Hud.PARTS) {
				if (o == p || !o.option.active()) continue;
				float ox = o.x(ui, true), oy = o.y(ui, true), ow = o.wide() * o.scale(), oh = o.high() * o.scale();
				lx = snap(bx, x, new float[] { ox, ox }, lx);
				lx = snap(bx, x, new float[] { ox + ow - w, ox + ow }, lx);
				lx = snap(bx, x, new float[] { ox + (ow - w) / 2, ox + ow / 2 }, lx);
				ly = snap(by, y, new float[] { oy, oy }, ly);
				ly = snap(by, y, new float[] { oy + oh - h, oy + oh }, ly);
				ly = snap(by, y, new float[] { oy + (oh - h) / 2, oy + oh / 2 }, ly);
			}
		}
		if (!Float.isNaN(lx)) ui.fill(lx - 1, 0, 2, ui.h, 0xB0FFFFFF);
		if (!Float.isNaN(ly)) ui.fill(0, ly - 1, ui.w, 2, 0xB0FFFFFF);
		x = Float.isNaN(lx) ? x : bx[0];
		y = Float.isNaN(ly) ? y : by[0];
		p.moveTo(ui, Math.clamp(x, 0, Math.max(0, ui.w - w)), Math.clamp(y, 0, Math.max(0, ui.h - h)));
	}
	private static float snap(float[] best, float now, float[] to, float line) {
		float d = Math.abs(now - to[0]);
		if (d >= best[1]) return line;
		best[0] = to[0];
		best[1] = d;
		return to[1];
	}

	/** Below or above the part, or beside it if it is too tall for that. */
	private float[] panelPlace() {
		float x = chosen.x(ui, true), y = chosen.y(ui, true), w = chosen.wide() * chosen.scale(), h = chosen.high() * chosen.scale();
		float left = Math.clamp(x + w / 2 - PANEL / 2, 24, Math.max(24, ui.w - PANEL - 24)), high = Math.min(tall, ui.h - 160);
		if (y + h + 40 + high < ui.h - 16) return new float[] { left, y + h + 40, high };
		if (y - 40 - high > 130) return new float[] { left, y - 40 - high, high };
		left = x + w / 2 < ui.w / 2 ? x + w + 48 : x - 48 - PANEL;
		return new float[] { Math.clamp(left, 24, Math.max(24, ui.w - PANEL - 24)), Math.clamp(y + h / 2 - high / 2, 132, Math.max(132, ui.h - high - 16)), high };
	}
	private void panel(float[] at) {
		float x = at[0], y = at[1];
		ui.alpha = ui.move("panel" + chosen.option.id, 1, 0.14f);
		ui.box(x, y, PANEL, at[2], 0xF0090A0C);
		ui.text(chosen.option.name, x + 32, y + 42, 4, Ui.WHITE);
		ui.clip(x, y + 76, PANEL, at[2] - 84);
		scroll = Math.clamp(scroll, 0, Math.max(0, tall - at[2]));
		tall = 96 + rows.inside(chosen.option, x + 32, y + 80 - scroll, PANEL - 64, 0);
		ui.unclip();
		// Everything else in the window belongs to it, too.
		if (ui.over(x, y, PANEL, at[2])) ui.pressed = false;
		ui.alpha = 1;
	}

	private void add() {
		ui.alpha = ui.move("adding", 1, 0.14f);
		ui.fill(0, 0, ui.w, ui.h, 0x90050608);
		float w = 1160, h = 860, x = (ui.w - w) / 2, y = (ui.h - h) / 2;
		ui.box(x, y, w, h, 0xF4090A0C);
		ui.text("Add to your screen", x + 40, y + 62, 4, Ui.WHITE);
		float sx = x + w - 440;
		ui.box(sx, y + 36, 400, 52, Ui.alpha(Ui.WHITE, search.focused ? 0.14f : 0.09f));
		if (search.focused) ui.frame(sx, y + 36, 400, 52, Ui.alpha(Ui.WHITE, 0.8f));
		ui.lens(sx + 18, y + 52, search.focused ? Ui.WHITE : Ui.FAINT);
		search.draw(ui, sx + 54, y + 62, 330, "Search", sx, 400);
		float cell = 252, gap = 24, tall = 122, top = y + 120, height = h - 120 - 16;
		List<HudPart> shown = shown();
		room = (shown.size() + 3) / 4 * (tall + 56);
		scroll = Math.clamp(scroll, 0, Math.max(0, room - height));
		ui.clip(x, top - 6, w, height);
		boolean inside = ui.over(x, top, w, height), pressed = ui.pressed;
		ui.pressed &= inside;
		float from = top - ui.move("addscroll", scroll, 0.1f);
		for (int i = 0; i < shown.size(); i++) {
			HudPart p = shown.get(i);
			float tx = x + 40 + i % 4 * (cell + gap), ty = from + i / 4 * (tall + 56);
			boolean has = p.option.active();
			float alpha = ui.alpha;
			if (has) ui.alpha *= 0.45f;
			Preview.draw(ui, p.option, "add" + p.option.id, tx, ty, cell, tall, true);
			ui.alpha = alpha;
			boolean over = ui.over(tx, ty, cell, tall + 42);
			float lit = ui.move("a" + p.option.id, over ? 1 : 0, 0.1f);
			if (lit > 0) ui.frame(tx - 3, ty - 3, cell + 6, tall + 6, Ui.alpha(Ui.WHITE, lit));
			ui.text(ui.fit(p.option.name, has ? cell - 62 : cell - 30, 3), tx, ty + tall + 23, 3, has ? Ui.FAINT : Ui.WHITE);
			if (has) ui.right("Added", tx + cell, ty + tall + 23, 2, Ui.FAINT);
			else ui.plus(tx + cell - 18, ty + tall + 15, Ui.WHITE);
			if (ui.hit(tx, ty, cell, tall + 42)) take(p);
		}
		if (shown.isEmpty()) ui.text("Nothing found", x + 40, top + 20, 3, Ui.FAINT);
		ui.unclip();
		ui.pressed = inside ? ui.pressed : pressed;
		if (ui.pressed && !ui.over(x, y, w, h)) adding = false;
		ui.pressed = false;
		ui.alpha = 1;
	}
	private List<HudPart> shown() {
		List<Option> hits = search.text().isBlank() ? null : MenuScreen.find(Hud.PARTS.stream().map(p -> p.option).toList(), search.text());
		if (hits == null) return Hud.PARTS;
		return hits.stream().map(o -> Hud.PARTS.stream().filter(p -> p.option == o).findFirst().orElseThrow()).toList();
	}
	/** Adds a part, or goes to the one that is there. */
	private void take(HudPart p) {
		adding = false;
		chosen = p;
		scroll = 0;
		if (p.option.active()) return;
		remember();
		p.option.set(1);
		Options.Module hud = Options.MODULES.stream().filter(m -> m.option().id.equals("hud")).findFirst().orElseThrow();
		if (hud.option().get() == 0) hud.option().set(1);
		// On its usual place if nothing stands there, else in the middle of the screen.
		float x = p.x(ui, true), y = p.y(ui, true), w = p.wide() * p.scale(), h = p.high() * p.scale();
		for (HudPart o : Hud.PARTS) {
			if (o == p || !o.option.active()) continue;
			float ox = o.x(ui, true), oy = o.y(ui, true);
			if (x < ox + o.wide() * o.scale() + PAD && ox < x + w + PAD && y < oy + o.high() * o.scale() + PAD && oy < y + h + PAD) {
				p.moveTo(ui, (ui.w - w) / 2, ui.h * 0.35f - h / 2);
				break;
			}
		}
		Ui.jump("x" + p.option.id, p.x(ui, true));
		Ui.jump("y" + p.option.id, p.y(ui, true) - 24);
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		if (rows.bind(event.key()) || rows.type(event)) return true;
		if (adding) {
			if (event.key() == InputConstants.KEY_ESCAPE) adding = false;
			else if (event.key() == InputConstants.KEY_RETURN) {
				var shown = shown();
				if (!shown.isEmpty()) take(shown.getFirst());
			} else {
				search.focused = true;
				if (search.key(event)) scroll = 0;
			}
			return true;
		}
		if (event.hasControlDown() && event.shortcutKey() == 'z') {
			back();
			return true;
		}
		int step = event.hasShiftDown() ? 10 : 1;
		switch (event.key()) {
			case InputConstants.KEY_ESCAPE -> {
				if (chosen != null) chosen = null;
				else minecraft.gui.setScreen(before);
			}
			case InputConstants.KEY_DELETE -> {
				if (chosen == null) return true;
				remember();
				chosen.option.set(0);
				chosen = null;
			}
			case InputConstants.KEY_LEFT -> nudge(-step, 0);
			case InputConstants.KEY_RIGHT -> nudge(step, 0);
			case InputConstants.KEY_UP -> nudge(0, -step);
			case InputConstants.KEY_DOWN -> nudge(0, step);
			default -> {
				return false;
			}
		}
		return true;
	}
	private void nudge(float dx, float dy) {
		if (chosen == null) return;
		remember();
		float w = chosen.wide() * chosen.scale(), h = chosen.high() * chosen.scale();
		chosen.moveTo(ui, Math.clamp(chosen.x(ui, true) + dx, 0, Math.max(0, ui.w - w)), Math.clamp(chosen.y(ui, true) + dy, 0, Math.max(0, ui.h - h)));
	}
	@Override
	public boolean charTyped(CharacterEvent event) {
		if (!adding) return rows.type(event);
		search.focused = true;
		scroll = 0;
		return search.type(event);
	}
	@Override
	public void added() {
		super.added();
		minecraft.textInputManager().startTextInput(this);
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
	public void removed() {
		minecraft.textInputManager().stopTextInput(this);
		Options.save();
		super.removed();
	}
	@Override
	public boolean isPauseScreen() {
		return false;
	}
}
