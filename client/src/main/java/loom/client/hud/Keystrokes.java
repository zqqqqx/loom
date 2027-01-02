package loom.client.hud;

import loom.client.Keys;
import loom.client.Option;
import loom.client.Options;
import loom.client.mixin.KeyMappingAccess;
import loom.client.ui.Ui;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;

final class Keystrokes extends HudPart {
	private static final Option CPS = Options.get("keys.cps"), SPACE = Options.get("keys.space"), LOOK = Options.get("keys.look");
	private static final float KEY = 60, GAP = 6, WIDE = 3 * KEY + 2 * GAP;
	private final String[] numbers = new String[33], letters = new String[4];
	/** The keys those letters belong to. */
	private final Object[] known = new Object[4];

	Keystrokes() {
		super("keys", 0, 0, 48, 100);
		for (int i = 0; i < numbers.length; i++) numbers[i] = Integer.toString(i);
	}

	@Override
	public float width(boolean sample) {
		return WIDE;
	}
	@Override
	public float height(boolean sample) {
		return 2 * KEY + GAP + (CPS.active() ? KEY + GAP : 0) + (SPACE.active() ? 30 + GAP : 0);
	}
	@Override
	protected void draw(Ui ui, boolean sample) {
		var o = Minecraft.getInstance().options;
		key(ui, 0, o.keyUp, KEY + GAP, 0, sample);
		key(ui, 1, o.keyLeft, 0, KEY + GAP, false);
		key(ui, 2, o.keyDown, KEY + GAP, KEY + GAP, false);
		key(ui, 3, o.keyRight, 2 * (KEY + GAP), KEY + GAP, sample);
		float y = 2 * (KEY + GAP), half = (WIDE - GAP) / 2;
		if (CPS.active()) {
			cap(ui, "l", numbers[sample ? 11 : Keys.clicks(0)], 0, y, half, KEY, o.keyAttack.isDown());
			cap(ui, "r", numbers[sample ? 3 : Keys.clicks(1)], half + GAP, y, half, KEY, o.keyUse.isDown());
			y += KEY + GAP;
		}
		if (SPACE.active()) {
			float lit = cap(ui, "space", "", 0, y, WIDE, 30, o.keyJump.isDown());
			ui.fill(WIDE / 2 - 24, y + 13, 48, 4, lit > 0.5f ? Ui.DARK : color());
		}
	}
	private void key(Ui ui, int i, KeyMapping key, float x, float y, boolean sample) {
		cap(ui, key.getName(), letter(i, key), x, y, KEY, KEY, sample || key.isDown());
	}
	private String letter(int i, KeyMapping key) {
		Object bound = ((KeyMappingAccess) key).loom$key();
		if (known[i] != bound) {
			known[i] = bound;
			String s = key.getTranslatedKeyMessage().getString();
			letters[i] = s.length() > 3 ? s.substring(0, 1) : s;
		}
		return letters[i];
	}
	private float cap(Ui ui, String id, String text, float x, float y, float w, float h, boolean down) {
		float lit = ui.move(id, down ? 1 : 0, down ? 0.03f : 0.14f);
		if (LOOK.get() == 2) {
			// Only letters: what is pressed gets bright.
			ui.middle(text, x + w / 2, y + h / 2, 4, Ui.alpha(color(), 0.45f + 0.55f * lit));
			return 0;
		}
		if (LOOK.get() == 1) ui.frame(x, y, w, h, Ui.alpha(color(), 0.7f));
		else ui.box(x, y, w, h, Ui.alpha(0xFF090A0C, back() * (1 - lit)));
		if (lit > 0) ui.box(x, y, w, h, Ui.alpha(color(), lit));
		ui.middle(text, x + w / 2, y + h / 2, 3, lit > 0.5f ? Ui.DARK : color());
		return lit;
	}
}
