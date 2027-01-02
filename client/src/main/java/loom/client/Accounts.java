package loom.client;

import com.mojang.authlib.minecraft.UserApiService;
import com.mojang.authlib.services.FriendsService;
import com.mojang.realmsclient.client.RealmsClient;
import com.mojang.realmsclient.gui.RealmsDataFetcher;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import loom.client.mixin.MinecraftAccess;
import loom.client.mixin.RealmsClientAccess;
import net.minecraft.client.Minecraft;
import net.minecraft.client.User;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.social.PlayerSocialManager;
import net.minecraft.client.gui.screens.social.RemoteFriendListUpdateHandler;
import net.minecraft.client.multiplayer.ProfileKeyPairManager;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.chat.report.ReportEnvironment;
import net.minecraft.client.multiplayer.chat.report.ReportingContext;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.util.Util;

/** Changes the player without closing the game. The launcher hands out the accounts, the sign-in itself never comes here. */
public final class Accounts {
	public record Account(String name, String uuid, boolean expired) { }

	/** What the launcher offers. Empty without a launcher. */
	public static volatile List<Account> list = List.of();
	/** The account that was asked for and is not here yet, and what went wrong last. */
	public static volatile String waiting, problem;

	private Accounts() { }

	/** Whether the launcher that started the game is still there. */
	public static boolean linked() {
		return Bridge.open();
	}
	public static void ask(Account a) {
		waiting = a.uuid;
		problem = null;
		if (!Bridge.send("switch", a.uuid)) {
			waiting = null;
			problem = "Loom is closed";
		}
	}

	/** Takes over a fresh session. Everything slow happens beside the game. */
	static void arrived(String name, String uuid, String token) {
		var mc = Minecraft.getInstance();
		var user = new User(name, UUID.fromString(uuid.replaceFirst("^(.{8})(.{4})(.{4})(.{4})(.{12})$", "$1-$2-$3-$4-$5")), token, Optional.empty(), Optional.empty());
		CompletableFuture.supplyAsync(() -> {
			try {
				var services = Game.services(((MinecraftAccess) mc).loom$proxy());
				return new Services(services.createUserApiService(token), services.createFriendsService(token));
			} catch (RuntimeException e) {
				throw new IllegalStateException("No player services (" + e.getClass().getSimpleName() + ")");
			}
		}, Util.nonCriticalIoPool()).thenAcceptAsync(services -> use(mc, user, services), mc).exceptionally(e -> {
			Loom.LOG.error("Could not switch the account: {}", e.toString());
			failed("That did not work");
			return null;
		});
	}
	private record Services(UserApiService api, FriendsService friends) { }
	private static void failed(String why) {
		problem = why;
		waiting = null;
	}

	private static void use(Minecraft mc, User user, Services services) {
		// The game asks for the player several times while it joins, so the player must not change in between.
		boolean joining = mc.level == null && (mc.gui.screen() instanceof ConnectScreen || mc.getConnection() != null || mc.getSingleplayerServer() != null);
		if (joining) {
			failed("Wait until you have joined");
			return;
		}
		var api = services.api;
		// A world of its own keeps the player it was opened with, so it closes first. A server is joined again.
		ServerData server = mc.getCurrentServer();
		if (mc.level != null) mc.disconnectFromWorld(net.minecraft.network.chat.Component.literal("Switching account"));
		var access = (MinecraftAccess) mc;
		access.loom$user(user);
		access.loom$api(api);
		access.loom$profile(CompletableFuture.supplyAsync(() -> mc.services().sessionService().fetchProfile(user.getProfileId(), true), Util.nonCriticalIoPool()).exceptionally(e -> null));
		access.loom$properties(CompletableFuture.supplyAsync(() -> {
			try {
				return api.fetchProperties();
			} catch (Exception e) {
				return UserApiService.OFFLINE_PROPERTIES;
			}
		}, Util.nonCriticalIoPool()));
		access.loom$keys(ProfileKeyPairManager.create(api, user, mc.gameDirectory.toPath()));
		access.loom$reporting(ReportingContext.create(ReportEnvironment.local(), api));
		access.loom$friends().close();
		access.loom$friends(new RemoteFriendListUpdateHandler(services.friends, mc));
		access.loom$social(new PlayerSocialManager(mc, api, services.friends, access.loom$friends()));
		if (mc.getPlayerSocialManager().isFriendListEnabled()) access.loom$friends().start();
		Game.closeSignals(mc);
		RealmsClientAccess.loom$set(null);
		access.loom$realms(new RealmsDataFetcher(RealmsClient.getOrCreate(mc)));
		waiting = null;
		Bridge.send("playing", user.getProfileId().toString().replace("-", ""));
		if (server != null) ConnectScreen.startConnecting(new TitleScreen(), mc, ServerAddress.parseString(server.ip), server, false, null);
		else if (mc.gui.screen() == null) mc.gui.setScreen(new TitleScreen());
	}
}
