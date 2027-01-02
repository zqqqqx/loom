package loom.client.hud;

import loom.client.Option;
import loom.client.Options;
import loom.client.ui.Ui;

/** Something that stands on the screen while playing and can be moved. */
public abstract class HudPart {
	public final Option option;
	public final Option size;
	private final float[] usual;

	/** `ax` and `ay` say which edge it holds on to: 0 left or top, 0.5 middle, 1 right or bottom. */
	protected HudPart(String id, float ax, float ay, float dx, float dy) {
		option = Options.get(id);
		size = Options.get(id + ".size");
		usual = new float[] { ax, ay, dx, dy };
	}

	/** Size at 100 %. `sample` asks for an example, for moving it while there is nothing to show. */
	public abstract float width(boolean sample);
	public abstract float height(boolean sample);
	protected abstract void draw(Ui ui, boolean sample);

	public float scale() {
		return size.number() / 100 * Hud.size();
	}
	public float[] place() {
		return Options.PLACES.getOrDefault(option.id, usual);
	}
	public float x(Ui ui, boolean sample) {
		float w = width(sample) * scale();
		float[] p = place();
		return Math.clamp(p[0] * (ui.w - w) + p[2], 0, Math.max(0, ui.w - w));
	}
	public float y(Ui ui, boolean sample) {
		float h = height(sample) * scale();
		float[] p = place();
		return Math.clamp(p[1] * (ui.h - h) + p[3], 0, Math.max(0, ui.h - h));
	}
	/** Puts it there and holds on to the nearest edges, so it stays right in every window size. */
	public void moveTo(Ui ui, float x, float y) {
		float w = width(true) * scale(), h = height(true) * scale();
		float ax = edge(x + w / 2, ui.w), ay = edge(y + h / 2, ui.h);
		Options.PLACES.put(option.id, new float[] { ax, ay, x - ax * (ui.w - w), y - ay * (ui.h - h) });
		Options.placed();
	}
	private static float edge(float middle, float room) {
		return middle < room / 3 ? 0 : middle > room * 2 / 3 ? 1 : 0.5f;
	}

	public void show(Ui ui, boolean sample) {
		if (width(sample) == 0) return;
		ui.zoom(x(ui, sample), y(ui, sample), scale());
		draw(ui, sample);
		ui.unzoom();
	}
}
