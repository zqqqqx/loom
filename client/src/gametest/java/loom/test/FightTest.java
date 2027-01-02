package loom.test;

import static loom.test.Steps.check;

import com.google.gson.JsonParser;
import com.mojang.blaze3d.platform.InputConstants;
import java.util.List;
import loom.client.Options;
import loom.client.look.Look;
import loom.client.pvp.Fight;
import loom.client.pvp.Freelook;
import loom.client.pvp.Tiers;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.network.chat.Component;

/** PvP and the look of the world. */
final class FightTest {
	private final Steps s;
	private final TestSingleplayerContext world;

	FightTest(Steps s, TestSingleplayerContext world) {
		this.s = s;
		this.world = world;
	}
	private void command(String text) {
		world.getServer().runCommand(text);
	}
	private static void on(String... ids) {
		for (String id : ids) Options.get(id).set(1);
	}

	/** The window of the test is never in front, so the game would ignore a real mouse. */
	private void mouse() {
		s.run(mc -> {
			try {
				var moved = net.minecraft.client.MouseHandler.class.getDeclaredField("accumulatedDX");
				moved.setAccessible(true);
				moved.setDouble(mc.mouseHandler, 600);
				var turn = net.minecraft.client.MouseHandler.class.getDeclaredMethod("turnPlayer", double.class);
				turn.setAccessible(true);
				turn.invoke(mc.mouseHandler, 0.05);
				moved.setDouble(mc.mouseHandler, 0);
			} catch (ReflectiveOperationException e) {
				throw new AssertionError(e);
			}
		});
	}

	void fight() {
		command("gamemode survival @a");
		command("time set noon");
		s.run(mc -> {
			on("totems", "crosshair", "hit", "hitbox", "reach", "combo", "freelook");
			Options.get("hit.color").set(0xFF7FE3E0L);
			on("hitbox.on.animals", "hitbox.on.monsters", "hitbox.on.items");
		});
		command("execute as @a at @s run tp @s ~ ~ ~ 0 10");
		command("execute at @a run summon husk ~ ~ ~2.5 {NoAI:1b,Silent:1b,PersistenceRequired:1b,attributes:[{id:\"max_health\",base:200}],Health:200}");
		command("item replace entity @a weapon.offhand with totem_of_undying");
		command("give @a totem_of_undying 2");
		s.test.waitTicks(20);
		s.real("before");
		check(s.ask(mc -> {
			var husk = java.util.stream.StreamSupport.stream(mc.level.entitiesForRendering().spliterator(), false).filter(e -> e instanceof net.minecraft.world.entity.monster.Enemy).findFirst().orElseThrow();
			var box = husk.getBoundingBox();
			boolean all = Look.boxed(husk) && Look.reaches(mc.player, box) && !Look.reaches(mc.player, box.move(0, 0, 1.5));
			Options.get("hitbox.on.monsters").set(0);
			return all && !Look.boxed(husk) && Look.boxed(mc.player);
		}), "hitboxes know who is in reach and whom they are for");
		s.run(mc -> Options.get("hitbox.on.monsters").set(1));
		command("execute as @e[type=husk] at @s run tp @s ~ ~ ~2");
		s.test.waitTicks(5);
		s.real("far");
		command("execute as @e[type=husk] at @s run tp @s ~ ~ ~-2");
		s.test.waitTicks(5);
		for (int i = 0; i < 3; i++) {
			s.in.pressKey(o -> o.keyAttack);
			s.test.waitTicks(i < 2 ? 14 : 4);
		}
		check(s.ask(mc -> Fight.combo()) == 3, "three hits are a combo, not " + s.ask(mc -> Fight.combo()));
		double reach = s.ask(mc -> Fight.reach());
		check(reach > 1.5 && reach < 3.1, "the distance of the hit fits: " + reach);
		s.shot("hit");
		command("damage @p 100 minecraft:generic");
		s.test.waitTicks(6);
		check(s.ask(mc -> Fight.pops() == 1 && Fight.combo() == 0), "a used totem is counted and a hit ends the combo");
		s.test.waitTicks(40);
		s.shot("totem");

		float yaw = s.ask(mc -> mc.player.getYRot());
		s.in.holdKey(InputConstants.KEY_LALT);
		s.test.waitTicks(3);
		mouse();
		s.test.waitTicks(3);
		check(s.ask(mc -> Freelook.active() && mc.player.getYRot() == yaw && Math.abs(mc.gameRenderer.mainCamera().yRot() - yaw) > 20), "looking around does not turn the player");
		s.shot("freelook");
		s.in.releaseKey(InputConstants.KEY_LALT);
		s.test.waitTicks(3);
		check(s.ask(mc -> !Freelook.active() && mc.options.getCameraType().isFirstPerson() && mc.player.getYRot() == yaw), "and afterwards everything is as before");

		mouse();
		check(s.ask(mc -> mc.player.getYRot()) != yaw, "the mouse turns the player again");

		var ranks = JsonParser.parseString("{\"mace\":{\"tier\":2,\"pos\":1,\"retired\":true},\"sword\":{\"tier\":3,\"pos\":0,\"peak_tier\":null,\"retired\":false}}").getAsJsonObject();
		check(Tiers.tag(ranks, "", false).getString().equals("HT3") && Tiers.tag(ranks, "", true).getString().equals("RLT2") && Tiers.tag(ranks, "axe", true) == null, "ranks are read right");
		var odd = JsonParser.parseString("{\"mace\":{\"tier\":null,\"pos\":1},\"axe\":5,\"sword\":{\"tier\":1,\"pos\":0,\"retired\":null}}").getAsJsonObject();
		check(Tiers.tag(Tiers.clean(odd), "", true).getString().equals("HT1"), "a strange answer does no harm");
		check(Tiers.name(new java.util.UUID(0, 0), Component.literal("x")).getString().equals("x"), "server characters are not looked up");
		command("kill @e[type=husk]");
	}

	/** Another player whose shield comes one tick after the news that it is used, as it happens on servers. */
	void shield() {
		s.run(mc -> mc.options.setCameraType(net.minecraft.client.CameraType.FIRST_PERSON));
		command("gamemode creative @a");
		command("time set noon");
		command("execute as @a at @s run tp @s ~ ~ ~ 0 5");
		s.test.waitTicks(5);
		for (boolean on : new boolean[] { false, true }) {
			s.run(mc -> {
				Options.get("shieldfix").set(on ? 1 : 0);
				other = new net.minecraft.client.player.RemotePlayer(mc.level, new com.mojang.authlib.GameProfile(new java.util.UUID(7, on ? 1 : 2), "Other"));
				other.setId(on ? 900001 : 900002);
				other.snapTo(mc.player.getX(), mc.player.getY(), mc.player.getZ() + 3, 180, 0);
				other.setYHeadRot(180);
				other.setYBodyRot(180);
				other.setItemSlot(net.minecraft.world.entity.EquipmentSlot.OFFHAND, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.GOLDEN_APPLE));
				mc.level.addEntity(other);
				use(3);
			});
			s.test.waitTicks(1);
			s.run(mc -> hold(0));
			s.test.waitTicks(2);
			check(s.ask(mc -> other.isUsingItem() && !other.isBlocking()), "a raised shield does not block at once");
			s.test.waitTicks(8);
			check(s.ask(mc -> other.isBlocking()) == on, on ? "the shield that came late is up" : "Minecraft alone loses it");
			check(s.ask(mc -> pose() == net.minecraft.client.model.HumanoidModel.ArmPose.BLOCK) == on, "and its arm is seen like that");
			s.shot("shield-" + (on ? "fixed" : "minecraft"));
			if (!on) s.run(mc -> mc.level.removeEntity(other.getId(), net.minecraft.world.entity.Entity.RemovalReason.DISCARDED));
		}
		// A hit: the server sends the same shield with less durability. Seen before the next tick.
		check(s.ask(mc -> {
			hold(20);
			return loom.client.pvp.Shields.shown(other) && pose() == net.minecraft.client.model.HumanoidModel.ArmPose.BLOCK && up(other.getOffhandItem());
		}), "it stays up when it is hit");
		s.run(mc -> {
			var bow = new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.CROSSBOW);
			bow.set(net.minecraft.core.component.DataComponents.CHARGED_PROJECTILES, net.minecraft.world.item.component.ChargedProjectiles.ofNonEmpty(List.of(new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.ARROW))));
			other.setItemSlot(net.minecraft.world.entity.EquipmentSlot.MAINHAND, bow);
		});
		s.test.waitTicks(3);
		check(s.ask(mc -> pose() == net.minecraft.client.model.HumanoidModel.ArmPose.BLOCK), "a loaded crossbow does not push it down");
		s.shot("shield-crossbow");
		s.run(mc -> {
			use(0);
			check(!loom.client.pvp.Shields.shown(other), "a lowered shield is down at once");
			Options.get("shieldfix.wait").set(1);
		});
		s.test.waitTicks(3);
		s.run(mc -> use(3));
		s.test.waitTicks(2);
		check(s.ask(mc -> !loom.client.pvp.Shields.shown(other)), "with the wait it is not up yet");
		s.test.waitTicks(6);
		check(s.ask(mc -> loom.client.pvp.Shields.shown(other)), "and then it is");
		s.run(mc -> {
			Options.get("shieldfix.wait").set(0);
			mc.level.removeEntity(other.getId(), net.minecraft.world.entity.Entity.RemovalReason.DISCARDED);
		});
	}
	private net.minecraft.client.player.RemotePlayer other;
	private void hold(int damage) {
		var shield = new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.SHIELD);
		shield.setDamageValue(damage);
		other.setItemSlot(net.minecraft.world.entity.EquipmentSlot.OFFHAND, shield);
	}
	/** What the server sends: 1 means that a hand is used, 2 that it is the left one. */
	@SuppressWarnings("unchecked")
	private void use(int flags) {
		try {
			var data = net.minecraft.world.entity.LivingEntity.class.getDeclaredField("DATA_LIVING_ENTITY_FLAGS");
			data.setAccessible(true);
			other.getEntityData().set((net.minecraft.network.syncher.EntityDataAccessor<Byte>) data.get(null), (byte) flags);
		} catch (ReflectiveOperationException e) {
			throw new AssertionError(e);
		}
	}
	private net.minecraft.client.model.HumanoidModel.ArmPose pose() {
		return ((net.minecraft.client.renderer.entity.state.AvatarRenderState) net.minecraft.client.Minecraft.getInstance().getEntityRenderDispatcher().extractEntity(other, 1)).leftArmPose;
	}
	private boolean up(net.minecraft.world.item.ItemStack stack) {
		return new net.minecraft.client.renderer.item.properties.conditional.IsUsingItem().get(stack, null, other, 0, net.minecraft.world.item.ItemDisplayContext.THIRD_PERSON_LEFT_HAND);
	}

	void cape() {
		s.run(mc -> {
			on("cape");
			// A cape with a line every four pixels, to see whether the strips fit together.
			var picture = new com.mojang.blaze3d.platform.NativeImage(64, 32, false);
			for (int x = 0; x < 64; x++) for (int y = 0; y < 32; y++) picture.setPixel(x, y, y % 4 == 1 ? 0xFFFFD479 : x % 5 == 1 ? 0xFF7FE3E0 : 0xFF3C4450);
			var id = net.minecraft.resources.Identifier.fromNamespaceAndPath("loom", "test_cape");
			loom.client.Game.picture(id, picture);
			try {
				var info = mc.getConnection().getPlayerInfo(mc.player.getUUID());
				var skin = info.getSkin();
				var look = net.minecraft.client.multiplayer.PlayerInfo.class.getDeclaredField("skinLookup");
				look.setAccessible(true);
				var mine = net.minecraft.world.entity.player.PlayerSkin.insecure(skin.body(), new net.minecraft.core.ClientAsset.DownloadedTexture(id, ""), null, skin.model());
				look.set(info, (java.util.function.Supplier<net.minecraft.world.entity.player.PlayerSkin>) () -> mine);
			} catch (ReflectiveOperationException e) {
				throw new AssertionError(e);
			}
			Options.get("time").set(0);
			mc.options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_BACK);
		});
		command("time set noon");
		command("execute as @a at @s run tp @s ~ ~ ~ 0 0");
		s.test.waitTicks(30);
		s.shot("cape");
		s.in.holdKey(o -> o.keyUp);
		s.in.holdKey(o -> o.keySprint);
		s.test.waitTicks(25);
		s.shot("cape-run");
		s.test.waitTicks(4);
		s.shot("cape-run2");
		s.run(mc -> mc.options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_BACK));
		s.in.releaseKey(o -> o.keyUp);
		s.in.releaseKey(o -> o.keySprint);
		s.test.waitTicks(3);
		s.run(mc -> mc.options.setCameraType(net.minecraft.client.CameraType.FIRST_PERSON));
	}

	void look() {
		command("gamemode creative @a");
		s.run(mc -> {
			on("outline", "loot", "time", "clear");
			Options.get("outline.color").set(0xFFFFD479L);
			Options.get("outline.fill").set(20);
			Options.get("time.hour").set(21);
		});
		command("weather thunder");
		command("execute as @a at @s run tp @s ~ ~ ~ 0 25");
		command("execute at @a run setblock ~ ~ ~3 minecraft:oak_stairs");
		int i = 0;
		for (String item : List.of("dirt", "experience_bottle", "golden_apple", "elytra")) command("execute at @a run summon item ~" + (i++ * 1.5 - 2.5) + " ~ ~5 {Item:{id:\"minecraft:" + item + "\",count:1},PickupDelay:32767,NoGravity:1b}");
		s.test.waitTicks(130);
		check(s.ask(mc -> mc.level.getRainLevel(1) == 0 && mc.level.isRaining()), "the rain is not seen, but the game still knows about it");
		check(s.ask(mc -> Look.time(24000 * 3 + 5)) == 24000 * 3 + 15000, "the hour is set and the day stays");
		s.real("look");
		// The player's own things glow in their own color, also with "Only my items".
		s.run(mc -> {
			var dirt = new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.DIRT);
			var elytra = new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.ELYTRA);
			check(Look.loot(dirt) == 0 && Look.loot(elytra) == 0xFFFF9AD5, "only rare things glow at first");
			mc.gui.setScreen(new loom.client.ui.ItemsScreen(null, Options.get("loot.list")));
		});
		s.test.waitTicks(10);
		s.in.typeChars("minecraft:dirt");
		s.test.waitTicks(5);
		s.click(1920 / 2 - 13 * 38 + 38, 540 - 380 + 108 + 38);
		s.test.waitTicks(5);
		s.shot("items");
		s.test.setScreen(() -> null);
		s.run(mc -> {
			var dirt = new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.DIRT);
			var elytra = new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.ELYTRA);
			check(Options.get("loot.list").parts().contains("minecraft:dirt") && Look.loot(dirt) == 0xFF8FE08A, "an item is found, added and glows: " + Options.get("loot.list").text());
			Options.get("loot.from").set(3);
			check(Look.loot(dirt) != 0 && Look.loot(elytra) == 0, "only the player's own items");
			Options.get("loot.from").set(0);
			Options.get("loot.look").set(1);
			Options.get("loot.width").set(20);
			Options.get("loot.height").set(5);
		});
		s.test.waitTicks(5);
		s.real("look-light");
		try {
			var title = net.minecraft.client.Minecraft.class.getDeclaredMethod("createTitle");
			title.setAccessible(true);
			String name = s.ask(mc -> {
				try {
					return (String) title.invoke(mc);
				} catch (ReflectiveOperationException e) {
					throw new AssertionError(e);
				}
			});
			check(name.startsWith("Minecraft") && name.endsWith(" (Loom)"), "the window says Loom: " + name);
		} catch (NoSuchMethodException e) {
			throw new AssertionError(e);
		}
		command("weather clear");
		s.run(mc -> mc.gui.setScreen(new loom.client.ui.MenuScreen(null)));
		s.test.waitTicks(5);
		s.in.typeChars("crosshair");
		s.test.waitTicks(5);
		s.shot("found");
		s.in.pressKey(InputConstants.KEY_ESCAPE);

	}
}
