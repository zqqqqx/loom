package loom.client.hud;

import loom.client.Option;
import loom.client.Options;
import loom.client.ui.Ui;
import net.minecraft.client.Minecraft;

/** Something that stands on the screen while playing and can be moved. */
public abstract class HudPart {
	public final Option option;
	public final Option size;
	private final Option color, back;
	private final float[] usual;

	/** `ax` and `ay` say which edge it holds on to: 0 left or top, 0.5 middle, 1 right or bottom. */
	protected HudPart(String id, float ax, float ay, float dx, float dy) {
		option = Options.get(id);
		size = Options.get(id + ".size");
		color = Options.ALL.get(id + ".color");
		back = Options.ALL.get(id + ".back");
		usual = new float[] { ax, ay, dx, dy };
	}

	/** Whether it has a place on the screen right now. */
	public boolean active() {
		return option.active();
	}
	/** The player wants it on the screen. */
	public void add() {
		option.set(1);
		option.module().set(1);
	}

	/** Size at 100 %. `sample` asks for an example, for moving it while there is nothing to show. */
	public abstract float width(boolean sample);
	public abstract float height(boolean sample);
	protected abstract void draw(Ui ui, boolean sample);

	/** What the player really sees, or an example as long as there is nothing to see. */
	private boolean example(boolean sample) {
		return sample && (Minecraft.getInstance().player == null || width(false) == 0);
	}
	protected final int color() {
		return color == null ? Hud.color() : color.color(Hud.color());
	}
	/** How dark the box behind it is. */
	protected final float back() {
		return back == null ? Hud.back() : back.get() == 0 ? 0 : back.get() == 1 ? Hud.back() : 0.92f;
	}
	public float scale() {
		return size.number() / 100 * Hud.size();
	}
	public float[] place() {
		return Options.PLACES.getOrDefault(option.id, usual);
	}
	public float x(Ui ui, boolean sample) {
		float w = width(example(sample)) * scale();
		float[] p = place();
		return Math.clamp(p[0] * (ui.w - w) + p[2], 0, Math.max(0, ui.w - w));
	}
	public float y(Ui ui, boolean sample) {
		float h = height(example(sample)) * scale();
		float[] p = place();
		return Math.clamp(p[1] * (ui.h - h) + p[3], 0, Math.max(0, ui.h - h));
	}
	/** Puts it there and holds on to the nearest edges, so it stays right in every window size. */
	public void moveTo(Ui ui, float x, float y) {
		float w = wide() * scale(), h = high() * scale();
		float ax = edge(x + w / 2, ui.w), ay = edge(y + h / 2, ui.h);
		Options.PLACES.put(option.id, new float[] { ax, ay, x - ax * (ui.w - w), y - ay * (ui.h - h) });
		Options.placed();
	}
	private static float edge(float middle, float room) {
		return middle < room / 3 ? 0 : middle > room * 2 / 3 ? 1 : 0.5f;
	}

	/** Size in the editor, at 100 %. */
	public final float wide() {
		return width(example(true));
	}
	public final float high() {
		return height(example(true));
	}
	public void show(Ui ui, boolean sample) {
		boolean e = example(sample);
		if (width(e) != 0) paint(ui, x(ui, sample), y(ui, sample), scale(), e);
	}
	/** Somewhere else than on its place, for the editor and the pictures in the menu. */
	public void paint(Ui ui, float x, float y, float scale, boolean sample) {
		ui.zoom(x, y, scale);
		ui.shadow = Hud.shadow();
		float back = boxed() ? 0 : back();
		if (back > 0) ui.box(-14, -12, width(sample) + 28, height(sample) + 24, Ui.alpha(0xFF090A0C, back));
		draw(ui, sample);
		ui.shadow = false;
		ui.unzoom();
	}
	/** Whether it draws its own box. */
	protected boolean boxed() {
		return false;
	}
}
