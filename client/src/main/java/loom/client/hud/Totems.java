package loom.client.hud;

import loom.client.Option;
import loom.client.Options;
import loom.client.pvp.Fight;
import loom.client.ui.Ui;
import net.minecraft.client.Minecraft;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** How many totems are left and how many were used. */
final class Totems extends HudPart {
	private static final Option USED = Options.get("totems.used");
	private ItemStack icon;
	private int count, tick = -1;
	private String left = "", used = "";

	Totems() {
		super("totems", 0.5f, 1, 470, -24);
	}
	private void look(boolean sample) {
		var mc = Minecraft.getInstance();
		int now = sample ? -2 : mc.gui.hud.getGuiTicks(), pops = sample ? 2 : Fight.pops();
		if (now == tick && !sample) return;
		tick = now;
		count = sample ? 5 : mc.player.getInventory().countItem(Items.TOTEM_OF_UNDYING);
		left = Integer.toString(count);
		used = pops == 0 || !USED.active() ? "" : pops + " used";
	}
	@Override
	public float width(boolean sample) {
		look(sample);
		return count == 0 && used.isEmpty() ? 0 : used.isEmpty() ? 96 : 130;
	}
	@Override
	public float height(boolean sample) {
		return 48;
	}
	@Override
	protected void draw(Ui ui, boolean sample) {
		ui.gameBox(0, 0, 48);
		if (icon == null || icon.isEmpty()) icon = Armor.example(Items.TOTEM_OF_UNDYING, 0);
		if (!icon.isEmpty()) ui.g.fakeItem(icon, 0, 0);
		ui.unbox();
		ui.text(left, 58, used.isEmpty() ? 24 : 14, 3, count == 0 ? 0xFFFF7A7A : color());
		ui.text(used, 58, 38, 2, Ui.GREY);
	}
}
