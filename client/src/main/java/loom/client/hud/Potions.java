package loom.client.hud;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import loom.client.Option;
import loom.client.Options;
import loom.client.ui.Ui;
import net.minecraft.client.Minecraft;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;

public final class Potions extends HudPart {
	private static final Option ON = Options.get("potions"), NAMES = Options.get("potions.names"), VANILLA = Options.get("potions.vanilla");
	private static final float LINE = 64;
	/** The texts are made once a tick, not once a picture. */
	private record Line(MobEffectInstance effect, String name, String time) { }
	private List<Line> lines = List.of(), samples;
	private int tick = -1;

	Potions() {
		super("potions", 1, 0, -48, 48);
	}
	/** Whether Minecraft's own icons in the corner are replaced. */
	public static boolean replaces() {
		return ON.active() && VANILLA.active();
	}

	private List<Line> lines(boolean sample) {
		if (sample) {
			if (samples == null) samples = List.of(line(new MobEffectInstance(MobEffects.STRENGTH, 20 * 83, 1)), line(new MobEffectInstance(MobEffects.SPEED, 20 * 192)));
			return samples;
		}
		var mc = Minecraft.getInstance();
		// Effects change at most once a tick, pictures come much more often.
		int now = mc.gui.hud.getGuiTicks();
		if (now != tick) {
			tick = now;
			var active = mc.player.getActiveEffects();
			if (active.isEmpty()) lines = List.of();
			else {
				lines = new ArrayList<>(active.size());
				for (var e : active) if (e.showIcon()) lines.add(line(e));
				lines.sort(Comparator.comparingInt(l -> l.effect.isInfiniteDuration() ? Integer.MAX_VALUE : -l.effect.getDuration()));
			}
		}
		return lines;
	}
	private static Line line(MobEffectInstance e) {
		String name = e.getEffect().value().getDisplayName().getString();
		return new Line(e, e.getAmplifier() > 0 && e.getAmplifier() < 10 ? name + " " + (e.getAmplifier() + 1) : name, e.isInfiniteDuration() ? "Always" : time(e.getDuration()));
	}
	static String time(int ticks) {
		int s = ticks / 20;
		return s / 60 + (s % 60 < 10 ? ":0" : ":") + s % 60;
	}

	@Override
	public float width(boolean sample) {
		return lines(sample).isEmpty() ? 0 : NAMES.active() ? 240 : 130;
	}
	@Override
	public float height(boolean sample) {
		return lines(sample).size() * LINE - 12;
	}
	@Override
	protected void draw(Ui ui, boolean sample) {
		float w = width(sample), y = 0;
		// The text stands on the side that faces the middle of the screen.
		boolean right = place()[0] > 0.5f;
		for (Line l : lines(sample)) {
			ui.sprite(net.minecraft.client.gui.Hud.getMobEffectSprite(l.effect.getEffect()), right ? w - 50 : 0, y, 50);
			boolean low = !l.effect.isInfiniteDuration() && l.effect.getDuration() < 200;
			float mid = y + 25;
			if (NAMES.active()) {
				String name = ui.fit(l.name, w - 62, 2);
				put(ui, name, right, w, mid - 13, 2, Ui.GREY);
				mid += 11;
			}
			put(ui, l.time, right, w, mid, 3, low ? 0xFFFF7A7A : Hud.color());
			y += LINE;
		}
	}
	private static void put(Ui ui, String text, boolean right, float w, float y, float size, int color) {
		if (right) ui.right(text, w - 62, y, size, color);
		else ui.text(text, 62, y, size, color);
	}
}
