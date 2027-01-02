package loom.client.ui;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import loom.client.Game;
import loom.client.Keys;
import loom.client.Option;
import loom.client.Options;
import loom.client.hud.Hud;
import loom.client.hud.HudPart;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;

/** Moves the parts on the screen. Dragging snaps to edges, the middle and other parts. A click opens the settings. */
public final class HudScreen extends Game.LoomScreen {
	private static final float SNAP = 8, EDGE = 48;
	private final Screen before;
	private final Ui ui = new Ui();
	private final Rows rows = new Rows(ui);
	private final Deque<Map<String, float[]>> undo = new ArrayDeque<>();
	private HudPart held, chosen;
	private float gx, gy, startX, startY;
	private boolean moved;

	public HudScreen(Screen before) {
		super("Move HUD");
		this.before = before;
	}

	@Override
	protected void draw(GuiGraphicsExtractor g) {
		ui.begin(g);
		ui.fill(0, 0, ui.w, ui.h, 0x48050608);
		// The bar and the small window lie on top, so they get the click first, but are drawn last.
		boolean pressed = ui.pressed;
		float bx = ui.w / 2 - 350, panel = chosen == null ? 0 : panelHeight();
		float[] at = chosen == null ? null : panelPlace(panel);
		boolean onTop = ui.over(bx, 36, 700, 84) || at != null && ui.over(at[0], at[1], 720, panel);
		if (onTop) ui.pressed = false;
		parts();
		ui.pressed = pressed && onTop;
		if (chosen != null) {
			// The click may just have chosen another part.
			panel = panelHeight();
			at = panelPlace(panel);
			panel(at[0], at[1], panel);
		}
		ui.box(bx, 36, 700, 84, Ui.PANEL);
		ui.text("Drag to move, click to change", bx + 24, 78, 2, Ui.GREY);
		ui.alpha = undo.isEmpty() ? 0.4f : 1;
		if (ui.button("Undo", bx + 432, 52, 110, 52, false) && !undo.isEmpty()) {
			Options.PLACES.clear();
			Options.PLACES.putAll(undo.pop());
			Options.placed();
		}
		ui.alpha = 1;
		if (ui.button("Done", bx + 558, 52, 122, 52, true)) minecraft.gui.setScreen(before);
		ui.end();
	}

	private void parts() {
		HudPart under = null;
		for (HudPart p : Hud.PARTS) {
			if (!p.option.active()) continue;
			float x = p.x(ui, true), y = p.y(ui, true), w = p.width(true) * p.scale(), h = p.height(true) * p.scale();
			p.show(ui, true);
			boolean over = held == null && ui.over(x - 12, y - 12, w + 24, h + 24);
			if (over) under = p;
			boolean strong = held == p || chosen == p;
			ui.frame(x - 12, y - 12, w + 24, h + 24, strong ? Ui.WHITE : Ui.alpha(Ui.WHITE, over ? 0.7f : 0.3f));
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
			undo.push(new HashMap<>(Options.PLACES));
			moved = true;
			chosen = null;
		}
		drag(held);
	}
	private void drag(HudPart p) {
		float w = p.width(true) * p.scale(), h = p.height(true) * p.scale();
		float x = ui.mx - gx, y = ui.my - gy;
		float[] bx = { Float.NaN, SNAP }, by = { Float.NaN, SNAP };
		float lx = Float.NaN, ly = Float.NaN;
		// Each try: where the part would stand, and where the line is drawn.
		float[][] tx = { { EDGE, EDGE }, { ui.w - EDGE - w, ui.w - EDGE }, { (ui.w - w) / 2, ui.w / 2 } };
		float[][] ty = { { EDGE, EDGE }, { ui.h - EDGE - h, ui.h - EDGE }, { (ui.h - h) / 2, ui.h / 2 } };
		for (float[] t : tx) lx = snap(bx, x, t, lx);
		for (float[] t : ty) ly = snap(by, y, t, ly);
		for (HudPart o : Hud.PARTS) {
			if (o == p || !o.option.active()) continue;
			float ox = o.x(ui, true), oy = o.y(ui, true), ow = o.width(true) * o.scale(), oh = o.height(true) * o.scale();
			lx = snap(bx, x, new float[] { ox, ox }, lx);
			lx = snap(bx, x, new float[] { ox + ow - w, ox + ow }, lx);
			ly = snap(by, y, new float[] { oy, oy }, ly);
			ly = snap(by, y, new float[] { oy + oh - h, oy + oh }, ly);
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

	private float panelHeight() {
		float h = 100;
		for (Option o : chosen.option.options) h += 64 + Rows.below(o);
		return h;
	}
	/** Beside the part, on the side with more room. */
	private float[] panelPlace(float h) {
		float x = chosen.x(ui, true), w = chosen.width(true) * chosen.scale();
		float left = x + w / 2 < ui.w / 2 ? x + w + 36 : x - 36 - 720;
		return new float[] { Math.clamp(left, 12, Math.max(12, ui.w - 732)), Math.clamp(chosen.y(ui, true) - 12, 132, Math.max(132, ui.h - h - 12)) };
	}
	private void panel(float x, float y, float h) {
		ui.box(x, y, 720, h, Ui.PANEL);
		ui.text(chosen.option.name, x + 36, y + 44, 4, Ui.WHITE);
		ui.fill(x + 36, y + 78, 648, 2, Ui.alpha(Ui.WHITE, 0.1f));
		float line = y + 88;
		for (Option o : chosen.option.options) {
			rows.row(o, x + 36, line, 648, 64, null, false, false, false);
			rows.drawBelow(o, x + 36, line + 64, 648);
			line += 64 + Rows.below(o);
		}
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		if (rows.bind(event.key()) || rows.type(event)) return true;
		if (event.key() != InputConstants.KEY_ESCAPE) return false;
		if (chosen != null) chosen = null;
		else minecraft.gui.setScreen(before);
		return true;
	}
	@Override
	public boolean charTyped(net.minecraft.client.input.CharacterEvent event) {
		return rows.type(event);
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
