package loom.client.hud;

import java.util.function.Supplier;
import loom.client.Option;
import loom.client.Options;
import loom.client.ui.Ui;
import net.minecraft.client.Minecraft;

/** One short text. Shows nothing while there is nothing to say. */
final class Value extends HudPart {
	private final Supplier<String> text;
	private final String example, unit;
	private final Option units;
	private String now = "";
	private int tick = -1;

	Value(String id, float ax, float ay, float dx, float dy, String example, String unit, Supplier<String> text) {
		super(id, ax, ay, dx, dy);
		this.text = text;
		this.example = example;
		this.unit = unit;
		units = Options.ALL.get(id + ".unit");
	}
	/** Made once a tick, not once a picture. */
	private String text(boolean sample) {
		String s = example;
		if (!sample) {
			int at = Minecraft.getInstance().gui.hud.getGuiTicks();
			if (at != tick) {
				tick = at;
				now = text.get();
			}
			s = now;
		}
		return s.isEmpty() || units == null || !units.active() ? s : s + unit;
	}
	@Override
	public float width(boolean sample) {
		String s = text(sample);
		return s.isEmpty() ? 0 : Minecraft.getInstance().font.width(s) * 3 + (back() > 0 ? 28 : 0);
	}
	@Override
	public float height(boolean sample) {
		return back() > 0 ? 42 : 24;
	}
	@Override
	protected boolean boxed() {
		return true;
	}
	@Override
	protected void draw(Ui ui, boolean sample) {
		float w = width(sample), h = height(sample);
		if (back() > 0) ui.box(0, 0, w, h, Ui.alpha(0xFF090A0C, back()));
		ui.middle(text(sample), w / 2, h / 2, 3, color());
	}
}
