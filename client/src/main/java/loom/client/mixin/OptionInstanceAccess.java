package loom.client.mixin;

import java.util.function.Function;
import net.minecraft.client.OptionInstance;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(OptionInstance.class)
public interface OptionInstanceAccess {
	@Accessor("caption")
	Component loom$caption();
	@SuppressWarnings("rawtypes")
	@Accessor("toString")
	Function loom$text();
}
