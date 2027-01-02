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
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.inventory.tooltip.TooltipComponent;
import net.minecraft.world.item.ItemStack;

/** Saturation as a thin line below the hunger bar, and what a food would give. */
public final class Food {
	private static final Option LINE = Options.get("food.line"), HELD = Options.get("food.held"), VALUES = Options.get("food.values");
	private static final Identifier FULL = Identifier.withDefaultNamespace("hud/food_full"), HALF = Identifier.withDefaultNamespace("hud/food_half"), EMPTY = Identifier.withDefaultNamespace("hud/food_empty");
	private static final int GOLD = 0xFFD479, WIDE = 81;

	private Food() { }

	/** Right after Minecraft drew the bar. It fills from the right. */
	public static void bar(GuiGraphicsExtractor g, Player player, int y, int right) {
		var now = player.getFoodData();
		int food = now.getFoodLevel();
		float saturation = now.getSaturationLevel();
		if (LINE.active()) line(g, right, y + 9, 0, saturation, 0xFF);
		if (!HELD.active() || food >= 20 && saturation >= 20) return;
		FoodProperties held = food(player.getMainHandItem());
		if (held == null) held = food(player.getOffhandItem());
		if (held == null || food >= 20 && !held.canAlwaysEat()) return;
		int then = Math.min(20, food + held.nutrition());
		// Breathes slowly, so it does not look like food the player already has.
		float pulse = 0.35f + 0.25f * (float) Math.sin(System.nanoTime() / 3e8);
		for (int i = food / 2; i < (then + 1) / 2; i++) Game.sprite(g, i * 2 + 1 < then ? FULL : HALF, right - i * 8 - 9, y, 9, pulse);
		if (LINE.active()) line(g, right, y + 9, saturation, Math.min(then, saturation + held.saturation()), (int) (pulse * 255));
	}
	private static void line(GuiGraphicsExtractor g, int right, int y, float from, float to, int alpha) {
		int a = Math.round(from / 20 * WIDE), b = Math.round(to / 20 * WIDE);
		if (b > a) g.fill(right - b, y, right - a, y + 1, alpha << 24 | GOLD);
	}
	private static FoodProperties food(ItemStack stack) {
		return stack.get(DataComponents.FOOD);
	}

	public static Optional<TooltipComponent> of(ItemStack stack) {
		if (!VALUES.active()) return Optional.empty();
		FoodProperties food = food(stack);
		return food == null || food.nutrition() <= 0 ? Optional.empty() : Optional.of(new Value(food.nutrition(), food.saturation()));
	}
	/** Drumsticks with the golden line, the same picture as on the hunger bar. */
	public record Value(int food, float saturation) implements TooltipComponent, ClientTooltipComponent {
		@Override
		public int getWidth(Font font) {
			return Math.min(10, (food + 1) / 2) * 8 + 1;
		}
		@Override
		public int getHeight(Font font) {
			return 13;
		}
		@Override
		public void extractImage(Font font, int x, int y, int w, int h, GuiGraphicsExtractor g) {
			int all = Math.min(10, (food + 1) / 2), wide = all * 8 + 1;
			for (int i = 0; i < all; i++) {
				int sx = x + wide - i * 8 - 9;
				Game.sprite(g, EMPTY, sx, y, 9);
				Game.sprite(g, i * 2 + 1 < food ? FULL : HALF, sx, y, 9);
			}
			int gold = Math.min(wide, Math.round(saturation / 2 * 8));
			if (gold > 0) g.fill(x + wide - gold, y + 10, x + wide, y + 11, 0xFF000000 | GOLD);
		}
	}
}
