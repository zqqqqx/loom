package loom.client.pvp;

import loom.client.Option;
import loom.client.Options;
import net.minecraft.client.Minecraft;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;

/**
 * Shows the shields of others as the server says they are. The game loses track when the news that somebody uses a hand
 * arrives before the shield in it, lowers it for a moment after every hit, and keeps the arm down next to a loaded crossbow.
 */
public final class Shields {
	private static final Option ON = Options.get("shieldfix"), WAIT = Options.get("shieldfix.wait");
	/** A shield in one of Loom's pictures is held up. Nobody carries it there. */
	public static boolean picture;

	private Shields() { }

	public static boolean active() {
		return ON.active();
	}
	public static boolean blocks(ItemStack stack) {
		return stack.has(DataComponents.BLOCKS_ATTACKS);
	}
	/** Whether the server says that this shield is held up. */
	public static boolean raised(LivingEntity who, InteractionHand hand) {
		return who.isUsingItem() && who.getUsedItemHand() == hand && blocks(who.getItemInHand(hand));
	}
	public static boolean raised(LivingEntity who) {
		return raised(who, who.getUsedItemHand());
	}
	/** Whether it is seen held up. Shields need a quarter of a second until they block, some players want to see that. */
	public static boolean shown(LivingEntity who) {
		return raised(who) && (!WAIT.active() || who == Minecraft.getInstance().player || who.isBlocking());
	}
}
