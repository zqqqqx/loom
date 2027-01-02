package loom.client.mixin;

import java.util.List;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.multiplayer.chat.GuiMessage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(ChatComponent.class)
public interface ChatAccess {
	@Accessor("trimmedMessages")
	List<GuiMessage.Line> loom$lines();
	@Accessor("chatScrollbarPos")
	int loom$scroll();
	@Invoker("getLineHeight")
	int loom$lineHeight();
	@Invoker("getScale")
	double loom$scale();
	@Invoker("getWidth")
	int loom$width();
	@Invoker("refreshTrimmedMessages")
	void loom$refresh();
}
