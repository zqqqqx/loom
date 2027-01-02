package loom.client.mixin;

import loom.client.look.Lit;
import net.minecraft.client.renderer.entity.state.ItemEntityRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(ItemEntityRenderState.class)
abstract class LootStateMixin implements Lit {
	@Unique
	private int loom$color;

	@Override
	public int loom$light() {
		return loom$color;
	}
	@Override
	public void loom$light(int color) {
		loom$color = color;
	}
}
