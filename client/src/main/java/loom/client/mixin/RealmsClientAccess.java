package loom.client.mixin;

import com.mojang.realmsclient.client.RealmsClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(RealmsClient.class)
public interface RealmsClientAccess {
	@Accessor("realmsClientInstance")
	static void loom$set(RealmsClient client) {
		throw new AssertionError();
	}
}
