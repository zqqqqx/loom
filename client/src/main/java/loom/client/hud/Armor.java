package loom.client.hud;

import loom.client.Option;
import loom.client.Options;
import loom.client.ui.Ui;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

final class Armor extends HudPart {
	private static final Option HAND = Options.get("armor.hand"), SHOW = Options.get("armor.show"), WARN = Options.get("armor.warn"), WAY = Options.get("armor.way"), BAR = Options.get("armor.bar"), LOW = Options.get("armor.low");
	private static final EquipmentSlot[] SLOTS = { EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET, EquipmentSlot.MAINHAND };
	private static final int NUMBER = 0, PERCENT = 1, ONLY_BAR = 2, NOTHING = 3;
	private final String[] texts = new String[SLOTS.length];
	private final int[] known = new int[SLOTS.length];
	private ItemStack[] samples;

	Armor() {
		super("armor", 1, 1, -48, -48);
	}
	/** Not at class loading, items are not ready that early. Without a world some never are. */
	static ItemStack example(Item item, int damage) {
		try {
			var stack = new ItemStack(item);
			stack.setDamageValue(damage);
			return stack;
		} catch (RuntimeException e) {
			return ItemStack.EMPTY;
		}
	}

	private ItemStack stack(int i, boolean sample) {
		if (i == 4 && !HAND.active()) return ItemStack.EMPTY;
		if (!sample) return Minecraft.getInstance().player.getItemBySlot(SLOTS[i]);
		if (samples == null || samples[0].isEmpty()) samples = new ItemStack[] { example(Items.NETHERITE_HELMET, 33), example(Items.NETHERITE_CHESTPLATE, 172), example(Items.NETHERITE_LEGGINGS, 89), example(Items.NETHERITE_BOOTS, 440), example(Items.MACE, 60) };
		return samples[i];
	}
	private static float part(ItemStack s) {
		return (float) (s.getMaxDamage() - s.getDamageValue()) / s.getMaxDamage();
	}
	private static boolean low(ItemStack s) {
		return s.isDamageableItem() && part(s) * 100 < WARN.number();
	}
	private boolean shows(ItemStack s, int slot) {
		return !s.isEmpty() && (slot < 4 || s.isDamageableItem()) && (!LOW.active() || low(s));
	}
	private int count(boolean sample) {
		int n = 0;
		for (int i = 0; i < SLOTS.length; i++) if (shows(stack(i, sample), i)) n++;
		return n;
	}
	/** Size of one piece with the space to the next. */
	private float cell(boolean wide) {
		boolean text = SHOW.get() <= PERCENT, row = WAY.get() == 1;
		// In a row the bar goes below the piece.
		if (wide) return row ? text ? 142 : 62 : text || SHOW.get() == ONLY_BAR ? 148 : 48;
		return 58;
	}
	@Override
	public float width(boolean sample) {
		int n = count(sample);
		return n == 0 ? 0 : WAY.get() == 1 ? n * cell(true) - 14 : cell(true);
	}
	@Override
	public float height(boolean sample) {
		return WAY.get() == 1 ? SHOW.get() == ONLY_BAR ? 58 : 48 : count(sample) * cell(false) - 10;
	}
	@Override
	protected void draw(Ui ui, boolean sample) {
		float x = 0, y = 0;
		boolean row = WAY.get() == 1;
		int show = (int) SHOW.get();
		for (int i = 0; i < SLOTS.length; i++) {
			ItemStack s = stack(i, sample);
			if (!shows(s, i)) continue;
			ui.gameBox(x, y, 48);
			ui.g.fakeItem(s, 0, 0);
			ui.unbox();
			if (s.isDamageableItem() && show != NOTHING) {
				float part = part(s);
				int color = low(s) ? 0xFFFF7A7A : color();
				boolean bar = show == ONLY_BAR || BAR.active();
				if (row && show == ONLY_BAR) bar(ui, x, y + 52, 48, part, color);
				else {
					if (show != ONLY_BAR) ui.text(text(i, show == PERCENT ? Math.round(part * 100) : s.getMaxDamage() - s.getDamageValue(), show == PERCENT), x + 58, y + (bar ? 18 : 25), 3, color);
					if (bar) bar(ui, x + 60, y + (show == ONLY_BAR ? 22 : 36), 70, part, color);
				}
			}
			if (row) x += cell(true);
			else y += cell(false);
		}
	}
	private static void bar(Ui ui, float x, float y, float w, float part, int color) {
		ui.fill(x, y, w, 4, Ui.alpha(Ui.WHITE, 0.3f));
		ui.fill(x, y, w * part, 4, color);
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
