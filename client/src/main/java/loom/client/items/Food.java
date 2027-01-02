package loom.client.items;

import java.util.Optional;
import loom.client.Game;
import loom.client.Option;
import loom.client.Options;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.inventory.tooltip.TooltipComponent;
import net.minecraft.world.item.ItemStack;

/** Saturation at the hunger bar, and what a food would give. */
public final class Food {
	private static final Option LINE = Options.get("food.line"), HELD = Options.get("food.held"), VALUES = Options.get("food.values"), LOOK = Options.get("food.look");
	private static final Identifier FULL = Identifier.withDefaultNamespace("hud/food_full"), HALF = Identifier.withDefaultNamespace("hud/food_half"), EMPTY = Identifier.withDefaultNamespace("hud/food_empty");
	private static final int GOLD = 0xFFD479, WIDE = 81;

	private Food() { }

	/** Right after Minecraft drew the bar. It fills from the right. */
	public static void bar(GuiGraphicsExtractor g, Player player, int y, int right) {
		if (!LINE.active() && !HELD.active()) return;
		var now = player.getFoodData();
		FoodProperties held = food(player.getMainHandItem());
		if (held == null) held = food(player.getOffhandItem());
		if (held != null && now.getFoodLevel() >= 20 && !held.canAlwaysEat()) held = null;
		// The bubbles are where the extra row would be.
		boolean air = player.getAirSupply() < player.getMaxAirSupply() || player.isEyeInFluid(FluidTags.WATER);
		draw(g, y, right, air ? 20 : 10, now.getFoodLevel(), now.getSaturationLevel(), held == null ? 0 : held.nutrition(), held == null ? 0 : held.saturation());
	}
	/** Saturation, and what something to eat would add. `up` is how far above the bar an extra row stands. */
	public static void draw(GuiGraphicsExtractor g, int y, int right, int up, int food, float saturation, int more, float moreSaturation) {
		if (LINE.active()) saturation(g, y, right, up, 0, saturation, 1);
		if (!HELD.active() || more == 0 || food >= 20 && saturation >= 20) return;
		int then = Math.min(20, food + more);
		// Breathes slowly, so it does not look like food the player already has.
		float pulse = 0.35f + 0.25f * (float) Math.sin(System.nanoTime() / 3e8);
		for (int i = food / 2; i < (then + 1) / 2; i++) Game.sprite(g, i * 2 + 1 < then ? FULL : HALF, right - i * 8 - 9, y, 9, pulse);
		if (LINE.active()) saturation(g, y, right, up, saturation, Math.min(then, saturation + moreSaturation), pulse);
	}
	private static void saturation(GuiGraphicsExtractor g, int y, int right, int up, float from, float to, float alpha) {
		int look = (int) LOOK.get();
		if (look == 0) {
			int a = Math.round(from / 20 * WIDE), b = Math.round(to / 20 * WIDE);
			if (b > a) g.fill(right - b, y + 9, right - a, y + 10, Math.round(alpha * 255) << 24 | GOLD);
			return;
		}
		for (int i = (int) (from / 2); i * 2 < to; i++) golden(g, right - i * 8 - 9, look == 2 ? y - up : y, to - i * 2 <= 1, look == 2, alpha);
	}
	/** The edge of a drumstick, as columns from and to for every line. */
	private static final int[][] EDGE = { { 2, 4 }, { 1, 2, 4, 5 }, { 0, 1, 5, 6 }, { 0, 1, 6, 7 }, { 1, 2, 6, 7 }, { 2, 3, 6, 7 }, { 3, 6, 7, 9 }, { 6, 7, 8, 9 }, { 6, 8 } };
	private static void golden(GuiGraphicsExtractor g, int x, int y, boolean half, boolean filled, float alpha) {
		if (filled) Game.sprite(g, half ? HALF : FULL, x, y, 9, alpha);
		int color = Math.round(alpha * 255) << 24 | GOLD;
		for (int line = 0; line < EDGE.length; line++) for (int i = 0; i < EDGE[line].length; i += 2) {
			int a = half ? Math.max(3, EDGE[line][i]) : EDGE[line][i], b = EDGE[line][i + 1];
			if (a < b) g.fill(x + a, y + line, x + b, y + line + 1, color);
		}
	}
	private static FoodProperties food(ItemStack stack) {
		return stack.get(DataComponents.FOOD);
	}

	public static Optional<TooltipComponent> of(ItemStack stack) {
		if (!VALUES.active()) return Optional.empty();
		FoodProperties food = food(stack);
		return food == null || food.nutrition() <= 0 ? Optional.empty() : Optional.of(new Value(food.nutrition(), food.saturation()));
	}
	/** The same picture as on the hunger bar, with golden drumsticks in their own row. */
	public record Value(int food, float saturation) implements TooltipComponent, ClientTooltipComponent {
		private static int icons(float points) {
			return Math.min(10, (int) Math.ceil(points / 2));
		}
		private static boolean rows() {
			return LINE.active() && LOOK.get() != 0;
		}
		@Override
		public int getWidth(Font font) {
			return Math.max(icons(food), rows() ? icons(saturation) : 0) * 8 + 1;
		}
		@Override
		public int getHeight(Font font) {
			return rows() ? 22 : 13;
		}
		@Override
		public void extractImage(Font font, int x, int y, int w, int h, GuiGraphicsExtractor g) {
			int all = icons(food), wide = getWidth(font);
			for (int i = 0; i < all; i++) {
				int sx = x + wide - i * 8 - 9;
				Game.sprite(g, EMPTY, sx, y, 9);
				Game.sprite(g, i * 2 + 1 < food ? FULL : HALF, sx, y, 9);
			}
			if (rows()) {
				for (int i = 0; i < icons(saturation); i++) golden(g, x + wide - i * 8 - 9, y + 10, saturation - i * 2 <= 1, true, 1);
				return;
			}
			int gold = Math.min(wide, Math.round(saturation / 2 * 8));
			if (gold > 0) g.fill(x + wide - gold, y + 10, x + wide, y + 11, 0xFF000000 | GOLD);
		}
	}
}
