package loom.client.mixin;

import com.mojang.authlib.minecraft.UserApiService;
import com.mojang.authlib.services.ProfileResult;
import com.mojang.realmsclient.gui.RealmsDataFetcher;
import java.net.Proxy;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.Minecraft;
import net.minecraft.client.User;
import net.minecraft.client.gui.screens.social.PlayerSocialManager;
import net.minecraft.client.gui.screens.social.RemoteFriendListUpdateHandler;
import net.minecraft.client.multiplayer.ProfileKeyPairManager;
import net.minecraft.client.multiplayer.chat.report.ReportingContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Everything in the game that belongs to the signed-in player. */
@Mixin(Minecraft.class)
public interface MinecraftAccess {
	@Accessor("proxy")
	Proxy loom$proxy();
	@Mutable
	@Accessor("user")
	void loom$user(User user);
	@Mutable
	@Accessor("userApiService")
	void loom$api(UserApiService api);
	@Mutable
	@Accessor("profileFuture")
	void loom$profile(CompletableFuture<ProfileResult> profile);
	@Mutable
	@Accessor("userPropertiesFuture")
	void loom$properties(CompletableFuture<UserApiService.UserProperties> properties);
	@Mutable
	@Accessor("profileKeyPairManager")
	void loom$keys(ProfileKeyPairManager keys);
	@Accessor("remoteFriendListUpdateHandler")
	RemoteFriendListUpdateHandler loom$friends();
	@Mutable
	@Accessor("remoteFriendListUpdateHandler")
	void loom$friends(RemoteFriendListUpdateHandler friends);
	@Mutable
	@Accessor("playerSocialManager")
	void loom$social(PlayerSocialManager social);
	@Mutable
	@Accessor("realmsDataFetcher")
	void loom$realms(RealmsDataFetcher realms);
	@Invoker("updateMaxMipLevel")
	void loom$mipmaps(int levels);
	@Accessor("reportingContext")
	void loom$reporting(ReportingContext reporting);
}
