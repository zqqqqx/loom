package loom.client.hud;

import loom.client.Option;
import loom.client.Options;
import loom.client.ui.Ui;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

final class Armor extends HudPart {
	private static final Option HAND = Options.get("armor.hand"), SHOW = Options.get("armor.show"), WARN = Options.get("armor.warn");
	private static final EquipmentSlot[] SLOTS = { EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET, EquipmentSlot.MAINHAND };
	private static final float LINE = 58, RED = 0.12f;
	private final String[] texts = new String[SLOTS.length];
	private final int[] known = new int[SLOTS.length];
	private ItemStack[] samples;

	Armor() {
		super("armor", 1, 0.5f, -48, 0);
	}

	private ItemStack stack(int i, boolean sample) {
		if (i == 4 && !HAND.active()) return ItemStack.EMPTY;
		if (!sample) return Minecraft.getInstance().player.getItemBySlot(SLOTS[i]);
		// Not at class loading, items are not ready that early.
		if (samples == null) samples = new ItemStack[] { new ItemStack(Items.NETHERITE_HELMET), new ItemStack(Items.NETHERITE_CHESTPLATE), new ItemStack(Items.NETHERITE_LEGGINGS), new ItemStack(Items.NETHERITE_BOOTS), new ItemStack(Items.MACE) };
		return samples[i];
	}
	private int count(boolean sample) {
		int n = 0;
		for (int i = 0; i < SLOTS.length; i++) if (shows(stack(i, sample), i)) n++;
		return n;
	}
	private static boolean shows(ItemStack s, int slot) {
		return !s.isEmpty() && (slot < 4 || s.isDamageableItem());
	}
	@Override
	public float width(boolean sample) {
		return count(sample) == 0 ? 0 : 148;
	}
	@Override
	public float height(boolean sample) {
		return count(sample) * LINE - 10;
	}
	@Override
	protected void draw(Ui ui, boolean sample) {
		float y = 0;
		for (int i = 0; i < SLOTS.length; i++) {
			ItemStack s = stack(i, sample);
			if (!shows(s, i)) continue;
			ui.gameBox(0, y, 48);
			ui.g.fakeItem(s, 0, 0);
			ui.unbox();
			if (s.isDamageableItem()) {
				int left = s.getMaxDamage() - s.getDamageValue();
				float part = (float) left / s.getMaxDamage();
				boolean low = part * 100 < WARN.number();
				int color = low ? 0xFFFF7A7A : Hud.color();
				boolean bar = SHOW.get() == 2;
				if (!bar) ui.text(text(i, SHOW.get() == 1 ? Math.round(part * 100) : left, SHOW.get() == 1), 62, y + 18, 3, color);
				ui.fill(62, y + (bar ? 22 : 36), 72, 4, Ui.alpha(Ui.WHITE, 0.3f));
				ui.fill(62, y + (bar ? 22 : 36), 72 * part, 4, color);
			}
			y += LINE;
		}
	}
	/** Makes a new text only when the number changed. */
	private String text(int slot, int number, boolean percent) {
		int key = percent ? -number - 1 : number + 1;
		if (known[slot] != key) {
			known[slot] = key;
			texts[slot] = percent ? number + "%" : Integer.toString(number);
		}
		return texts[slot];
	}
}
