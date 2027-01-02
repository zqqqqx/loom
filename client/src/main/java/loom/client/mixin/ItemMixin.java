package loom.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import java.util.Optional;
import loom.client.items.Contents;
import loom.client.items.Food;
import net.minecraft.world.inventory.tooltip.TooltipComponent;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ItemStack.class)
abstract class ItemMixin {
	@ModifyReturnValue(method = "getTooltipImage", at = @At("RETURN"))
	private Optional<TooltipComponent> loom$picture(Optional<TooltipComponent> own) {
		if (own.isPresent()) return own;
		ItemStack self = (ItemStack) (Object) this;
		return Contents.of(self).or(() -> Food.of(self));
	}
}
