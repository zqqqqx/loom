package loom.client.ui;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import loom.client.Game;
import loom.client.Option;
import loom.client.play.Points;
import loom.client.play.Points.Point;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;

/** All waypoints of this world: rename, color, hide, delete. */
public final class PointsScreen extends Game.LoomScreen {
	private static final float W = 1060, H = 700, LINE = 76;
	private final Screen before;
	private final Ui ui = new Ui();
	private final Rows rows = new Rows(ui);
	/** The name fields, as settings that are not saved. */
	private final Map<Point, Option> names = new HashMap<>();
	private Point deleted;
	private int deletedAt;
	private float scroll, room;
	private final long opened = System.nanoTime();

	public PointsScreen(Screen before, Point fresh) {
		super("Waypoints");
		this.before = before;
		Ui.jump("points", 0);
		if (fresh != null) rename(fresh);
	}
	private void rename(Point p) {
		rows.edit(name(p), true);
	}
	private Option name(Point p) {
		return names.computeIfAbsent(p, q -> {
			var o = new Option("point" + System.identityHashCode(q), "", "", "", Option.Type.TEXT);
			o.text(q.name);
			return o;
		});
	}

	@Override
	protected void draw(GuiGraphicsExtractor g) {
		ui.begin(g);
		float shown = ui.move("points", 1, 0.16f);
		ui.alpha = shown;
		ui.fill(0, 0, ui.w, ui.h, 0x80050608);
		float x = (ui.w - W) / 2, y = (ui.h - H) / 2 + 14 * (1 - shown);
		ui.box(x, y, W, H, Ui.PANEL);
		ui.text("Waypoints", x + 36, y + 56, 4, Ui.WHITE);
		if (minecraft.player != null && ui.button("New point", x + W - 36 - 190, y + 30, 190, 52, true)) rename(Points.add("New point", Rows.COLORS[6]));
		List<Point> all = new ArrayList<>(Points.all());
		// This world first, and there the nearest.
		all.sort(java.util.Comparator.comparing((Point p) -> !p.here()).thenComparing(p -> p.world).thenComparing(Point::distance));
		float top = y + 108, height = H - 108 - 96;
		ui.clip(x + 12, top, W - 24, height);
		boolean inside = ui.over(x + 12, top, W - 24, height), pressed = ui.pressed;
		ui.pressed &= inside;
		room = all.size() * LINE;
		scroll = Math.clamp(scroll, 0, Math.max(0, room - height));
		float line = top - ui.move("pointscroll", scroll, 0.1f);
		for (Point p : all) {
			row(p, x + 36, line, W - 72);
			line += LINE;
		}
		if (all.isEmpty()) ui.middle(minecraft.player == null ? "Join a world first" : "No points yet", x + W / 2, top + height / 2, 3, Ui.FAINT);
		ui.unclip();
		ui.pressed = inside ? ui.pressed : pressed;
		if (deleted != null) {
			ui.text(ui.fit("Deleted " + deleted.name, 500, 3), x + 36, y + H - 48, 3, Ui.GREY);
			if (ui.button("Undo", x + 560, y + H - 74, 120, 52, false)) {
				Points.all().add(Math.min(deletedAt, Points.all().size()), deleted);
				Points.save();
				deleted = null;
			}
		}
		if (ui.button("Done", x + W - 36 - 150, y + H - 74, 150, 52, false)) onClose();
		ui.end();
	}
	private void row(Point p, float x, float y, float w) {
		float mid = y + LINE / 2;
		float alpha = ui.alpha;
		if (!p.shown) ui.alpha *= 0.5f;
		ui.fill(x, mid - 14, 28, 28, p.color);
		if (ui.hit(x - 8, mid - 24, 44, 48)) {
			int i = 0;
			while (i < Rows.COLORS.length && Rows.COLORS[i] != p.color) i++;
			p.color = Rows.COLORS[(i + 1) % Rows.COLORS.length];
			Points.save();
		}
		Option name = name(p);
		rows.field(name, x + 48, mid - 26, 420);
		if (!name.text().equals(p.name)) {
			p.name = name.text();
			Points.save();
		}
		ui.text(p.x + "  " + p.y + "  " + p.z, x + 492, mid - 11, 3, Ui.WHITE);
		ui.text(p.here() ? p.far() : p.world.substring(p.world.indexOf(':') + 1).replace('_', ' '), x + 492, mid + 15, 2, Ui.FAINT);
		ui.alpha = alpha;
		ui.toggle("shown" + System.identityHashCode(p), x + w - 120, mid - 12, p.shown);
		if (ui.hit(x + w - 132, mid - 24, 68, 48)) {
			p.shown = !p.shown;
			Points.save();
		}
		float cx = x + w - 22;
		int tone = ui.over(x + w - 44, mid - 22, 44, 44) ? Ui.WHITE : Ui.FAINT;
		for (int i = 0; i < 5; i++) {
			ui.fill(cx - 8 + 3 * i, mid - 8 + 3 * i, 4, 4, tone);
			ui.fill(cx + 4 - 3 * i, mid - 8 + 3 * i, 4, 4, tone);
		}
		if (ui.hit(x + w - 44, mid - 22, 44, 44)) {
			deletedAt = Points.all().indexOf(p);
			deleted = p;
			Points.all().remove(p);
			Points.save();
		}
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean twice) {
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
		scroll -= (float) dy * LINE;
		return true;
	}
	@Override
	public boolean keyPressed(KeyEvent event) {
		// Enter on a fresh point is all there is to do.
		boolean typed = rows.editing();
		if (rows.type(event)) {
			if (typed && !rows.editing() && before == null && event.key() == InputConstants.KEY_RETURN) onClose();
			return true;
		}
		return super.keyPressed(event);
	}
	@Override
	public boolean charTyped(CharacterEvent event) {
		// The letter that opened this also arrives as text.
		return System.nanoTime() - opened > 60_000_000 && rows.type(event);
	}
	@Override
	public void added() {
		super.added();
		minecraft.textInputManager().startTextInput(this);
	}
	@Override
	public void removed() {
		minecraft.textInputManager().stopTextInput(this);
		super.removed();
	}
	@Override
	public boolean isPauseScreen() {
		return false;
	}
	@Override
	public void onClose() {
		minecraft.gui.setScreen(before);
	}
}
