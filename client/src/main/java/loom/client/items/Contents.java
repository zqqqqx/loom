package loom.client.items;

import java.util.List;
import java.util.Optional;
import loom.client.Keys;
import loom.client.Option;
import loom.client.Options;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.inventory.tooltip.TooltipComponent;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.block.ShulkerBoxBlock;

/** What is in a shulker box, drawn below its name. */
public final class Contents implements TooltipComponent, ClientTooltipComponent {
	private static final Option ON = Options.get("shulker"), SHIFT = Options.get("shulker.show"), COLOR = Options.get("shulker.color"), ENDER = Options.get("shulker.ender");
	/** The dyes in their usual order, darkened a little. */
	private static final int[] DYES = { 0xE4E6E7, 0xE07717, 0xB341A9, 0x3595C2, 0xDBB433, 0x6DAC1D, 0xCB7691, 0x45494D, 0x8F8F89, 0x188684, 0x7A2FA2, 0x3540A0, 0x71482C, 0x54691B, 0x9C2B25, 0x1E1E22 };
	private static final int PLAIN = 0x8A648A, TEAL = 0x1F4A48;
	/** The last one is asked for in every picture. */
	private static Object last;
	private static Contents made;
	/** The ender chest as it was when it was last open. Only the server knows what is in it. */
	private static List<ItemStack> ender = List.of();

	private final List<ItemStack> items;
	private final int rows, color;

	private Contents(List<ItemStack> items, int color) {
		this.items = items;
		this.color = COLOR.active() ? color : 0x5A5A60;
		rows = Math.max(1, (items.size() + 8) / 9);
	}

	public static boolean shown() {
		return ON.active() && (SHIFT.get() == 0 || Keys.down(InputConstants.KEY_LSHIFT) || Keys.down(InputConstants.KEY_RSHIFT));
	}
	public static void openedEnder(List<ItemStack> items) {
		if (!ON.active() && !items.isEmpty()) return;
		ender = items.stream().map(ItemStack::copy).toList();
		last = null;
	}
	public static Optional<TooltipComponent> of(ItemStack stack) {
		if (!shown()) return Optional.empty();
		if (stack.is(Items.ENDER_CHEST)) return ENDER.active() && ender.stream().anyMatch(s -> !s.isEmpty()) ? made(ender, () -> new Contents(ender, TEAL)) : Optional.empty();
		ItemContainerContents in = stack.get(DataComponents.CONTAINER);
		if (in == null || in.nonEmptyItemCopyStream().findAny().isEmpty()) return Optional.empty();
		return made(in, () -> {
			var box = stack.getItem() instanceof BlockItem b && b.getBlock() instanceof ShulkerBoxBlock s ? s : null;
			var list = new java.util.ArrayList<>(in.itemCopies().toList());
			while (list.size() < (box != null ? 27 : 9)) list.add(ItemStack.EMPTY);
			return new Contents(list, box == null || box.getColor() == null ? PLAIN : DYES[box.getColor().getId()]);
		});
	}
	private static Optional<TooltipComponent> made(Object of, java.util.function.Supplier<Contents> how) {
		if (last != of) {
			made = how.get();
			last = of;
		}
		return Optional.of(made);
	}

	@Override
	public int getWidth(Font font) {
		return 9 * 18 + 4;
	}
	@Override
	public int getHeight(Font font) {
		return rows * 18 + 8;
	}
	@Override
	public void extractImage(Font font, int x, int y, int w, int h, GuiGraphicsExtractor g) {
		int y0 = y + 2;
		g.fill(x, y0, x + 9 * 18 + 4, y0 + rows * 18 + 4, 0xFF000000 | color);
		for (int i = 0; i < rows * 9; i++) {
			int sx = x + 2 + i % 9 * 18, sy = y0 + 2 + i / 9 * 18;
			g.fill(sx + 1, sy + 1, sx + 17, sy + 17, 0x66000000);
			if (i >= items.size() || items.get(i).isEmpty()) continue;
			g.fakeItem(items.get(i), sx + 1, sy + 1);
			g.itemDecorations(font, items.get(i), sx + 1, sy + 1);
		}
	}
}
