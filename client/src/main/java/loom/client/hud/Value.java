package loom.client.hud;

import java.util.function.Supplier;
import loom.client.ui.Ui;

/** One short text in a small box. Shows nothing while there is nothing to say. */
final class Value extends HudPart {
	private final Supplier<String> text;
	private final String example;

	Value(String id, float dy, String example, Supplier<String> text) {
		super(id, 0.5f, 0.5f, 0, dy);
		this.text = text;
		this.example = example;
	}
	@Override
	public float width(boolean sample) {
		String s = sample ? example : text.get();
		return s.isEmpty() ? 0 : net.minecraft.client.Minecraft.getInstance().font.width(s) * 3 + 28;
	}
	@Override
	public float height(boolean sample) {
		return 42;
	}
	@Override
	protected void draw(Ui ui, boolean sample) {
		float w = width(sample);
		ui.box(0, 0, w, 42, Ui.alpha(0xFF090A0C, Hud.back()));
		ui.middle(sample ? example : text.get(), w / 2, 21, 3, Hud.color());
	}
}
