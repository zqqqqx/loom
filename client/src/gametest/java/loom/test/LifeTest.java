package loom.test;

import static loom.test.Steps.check;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.List;
import loom.client.Options;
import loom.client.chat.Chat;
import loom.client.items.Slots;
import loom.client.play.Points;
import loom.client.mixin.ChatAccess;
import loom.client.mixin.ScreenAccess;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;

/** Quality of life, in the world the first test left open. */
final class LifeTest {
	private final Steps s;
	private final TestSingleplayerContext world;

	LifeTest(Steps s, TestSingleplayerContext world) {
		this.s = s;
		this.world = world;
	}

	private void tell(String text) {
		world.getServer().runCommand("tellraw @a \"" + text + "\"");
		s.test.waitTicks(2);
	}
	/** The chat as it is shown, newest first. */
	private List<String> lines() {
		return s.ask(mc -> ((ChatAccess) mc.gui.hud.getChat()).loom$lines().stream().map(l -> l.parent().content().getString()).toList());
	}

	void chat() {
		String me = s.ask(mc -> mc.getUser().getName());
		s.run(mc -> {
			mc.gui.hud.getChat().clearMessages(true);
			Options.get("words").set(1);
			Options.get("words.list").text("mace, trade");
			Options.get("hide").set(1);
			Options.get("hide.list").text("buy now");
			Options.get("times").set(1);
		});
		tell("Mira: hey " + me + ", are you there?");
		check(lines().getFirst().endsWith("Mira: hey @" + me + ", are you there?"), "my name becomes a mention");
		tell("Tom: selling a Mace, trade for it");
		tell("BUY NOW at our shop");
		check(lines().size() == 2, "unwanted messages do not show");
		tell("Server restarts soon");
		tell("Server restarts soon");
		tell("Server restarts soon");
		check(lines().size() == 3 && lines().getFirst().endsWith("Server restarts soon (3)"), "repetitions are counted");
		tell("BUY NOW again");
		tell("Server restarts soon");
		check(lines().size() == 3 && lines().getFirst().endsWith("Server restarts soon (4)"), "also around a hidden message: " + lines());
		world.getServer().runCommand("execute as @a run say hello from me");
		s.test.waitTicks(3);
		s.in.pressKey(o -> o.keyChat);
		s.test.waitTicks(5);
		s.shot("chat");
		s.in.holdControl();
		s.in.pressKey(InputConstants.KEY_F);
		s.in.releaseControl();
		System.out.println("LOOM ctrl+f " + loom.client.chat.ChatBar.searching());
		if (!loom.client.chat.ChatBar.searching()) s.click(30, 746);
		s.in.typeChars("mace");
		s.test.waitTicks(4);
		s.shot("chat-search");
		check(lines().size() == 1, "the search leaves one message, not " + lines());
		s.shot("chat-search");
		s.in.pressKey(InputConstants.KEY_ESCAPE);
		check(lines().size() == 4, "and brings the others back");
		s.run(mc -> {
			Chat.tab = Chat.Tab.HIDDEN;
			mc.gui.hud.getChat().rescaleChat();
		});
		check(lines().size() == 2 && lines().getFirst().contains("BUY NOW"), "hidden messages can be found");
		s.in.pressKey(InputConstants.KEY_ESCAPE);
		s.test.waitTicks(3);
		check(lines().size() == 4, "the closed chat shows everything again");
		for (int i = 0; i < 130; i++) world.getServer().runCommand("tellraw @a \"line " + i + "\"");
		s.test.waitTicks(10);
		check(lines().size() > 130, "the history is longer than a hundred lines");
	}

	private void command(String text) {
		world.getServer().runCommand(text);
	}
	/** Puts the mouse on a slot of the open screen, by its number in the menu. */
	private void hover(int index) {
		double[] at = s.ask(mc -> {
			var screen = (AbstractContainerScreen<?>) mc.gui.screen();
			var access = (ScreenAccess) screen;
			var slot = screen.getMenu().slots.get(index);
			double scale = mc.getWindow().getGuiScale();
			return new double[] { (access.leftPos() + slot.x + 8) * scale, (access.topPos() + slot.y + 8) * scale };
		});
		s.in.setCursorPos(at[0], at[1]);
		s.test.waitTicks(3);
	}
	private int count(int slot) {
		return s.ask(mc -> mc.player.getInventory().getItem(slot).getCount());
	}

	void items() {
		command("gamemode survival @a");
		command("clear @a");
		s.run(mc -> {
			for (String id : List.of("shield", "lock", "drop", "tag")) Options.get(id).set(1);
			Options.get("drop.key").set(InputConstants.KEY_F9);
			mc.player.getInventory().setSelectedSlot(0);
		});
		command("item replace entity @a hotbar.0 with minecraft:cooked_beef 32");
		command("item replace entity @a weapon.offhand with minecraft:shield");
		command("item replace entity @a hotbar.1 with minecraft:red_shulker_box[minecraft:container=[{slot:0,item:{id:\"minecraft:mace\"}},{slot:4,item:{id:\"minecraft:golden_apple\",count:12}},{slot:26,item:{id:\"minecraft:ender_pearl\",count:16}}]]");
		command("item replace entity @a hotbar.2 with minecraft:dirt 64");
		command("scoreboard objectives add kills dummy {text:\"Loom Arena\",color:gold}");
		command("scoreboard objectives setdisplay sidebar kills");
		command("scoreboard players set Alex kills 12");
		command("scoreboard players set Mira kills 7");
		command("effect give @a minecraft:hunger 4 250 true");
		s.test.waitTicks(100);
		check(s.ask(mc -> mc.player.getFoodData().getFoodLevel()) < 20, "the player is hungry");
		s.shot("hud");

		// Locking with the key, and the lock holds in the inventory and outside.
		s.in.pressKey(o -> o.keyInventory);
		s.test.waitTicks(5);
		hover(37);
		s.shot("shulker");
		check(s.ask(mc -> mc.player.getInventory().getItem(1).getTooltipImage().isPresent()) != Options.get("shulker").note.contains("does this"), "a shulker box shows what is in it");
		hover(36);
		s.shot("food");
		for (int look : new int[] { 2, 0 }) {
			s.run(mc -> Options.get("food.look").set(look));
			s.test.waitTicks(3);
			s.shot("food-" + look);
		}
		s.run(mc -> Options.get("food.look").set(1));
		s.in.pressKey(InputConstants.KEY_L);
		s.test.waitTicks(2);
		check(s.ask(mc -> Slots.locked(0)), "the key locks a slot");
		s.in.pressKey(o -> o.keyDrop);
		s.test.waitTicks(3);
		check(count(0) == 32, "nothing falls out of a locked slot");
		s.shot("locked");
		hover(38);
		s.in.pressKey(InputConstants.KEY_F9);
		s.test.waitTicks(3);
		check(count(2) == 0, "the key drops the whole stack");
		s.in.pressKey(InputConstants.KEY_ESCAPE);
		s.test.waitTicks(3);
		s.in.pressKey(o -> o.keyDrop);
		s.in.pressKey(InputConstants.KEY_F9);
		s.test.waitTicks(3);
		check(count(0) == 32, "and not while playing either");
		command("item replace entity @a hotbar.0 with minecraft:cooked_beef 20");
		s.test.waitTicks(3);
		check(count(0) == 20, "the server can still change it");
		s.run(mc -> Options.get("lock.move").set(1));
		s.in.pressKey(o -> o.keySwapOffhand);
		s.test.waitTicks(5);
		check(count(0) == 20, "a locked slot does not change hands");
		s.run(mc -> {
			var menu = mc.player.inventoryMenu;
			menu.setCarried(mc.player.getInventory().getItem(0).copyWithCount(1));
			check(Slots.stops(menu, 20, 0, net.minecraft.world.inventory.ContainerInput.PICKUP_ALL), "collecting with a double click leaves it alone");
			menu.setCarried(net.minecraft.world.item.ItemStack.EMPTY);
			Options.get("lock.move").set(0);
			Options.get("lock").set(0);
		});
		s.in.pressKey(InputConstants.KEY_F9);
		s.test.waitTicks(3);
		check(count(0) == 0, "without the lock the stack goes, not " + count(0) + " " + s.ask(mc -> mc.gui.screen() + " " + Options.get("drop").active() + " " + Slots.locked(0) + " " + mc.player.getInventory().getSelectedSlot()));

		s.run(mc -> mc.options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_FRONT));
		s.test.waitTicks(5);
		s.shot("name");
		s.run(mc -> mc.options.setCameraType(net.minecraft.client.CameraType.FIRST_PERSON));
		command("gamemode creative @a");
	}

	void play() {
		s.run(mc -> {
			Options.get("points").set(1);
			Options.get("texts").set(1);
			Options.get("texts.1").set(InputConstants.KEY_F7);
			Options.get("texts.1").text("on my way");
			mc.gui.hud.getChat().clearMessages(true);
		});
		// A new point gets its name right away.
		s.in.pressKey(InputConstants.KEY_B);
		s.test.waitTicks(5);
		s.in.typeChars("Base");
		s.test.waitTicks(3);
		s.in.pressKey(InputConstants.KEY_RETURN);
		s.test.waitTicks(3);
		check(s.ask(mc -> mc.gui.screen() == null && Points.all().size() == 1 && Points.all().getFirst().name.equals("Base")), "a key marks this place and asks for its name, not " + s.ask(mc -> Points.all().stream().map(p -> p.name).toList()));
		command("execute as @a at @s run tp @s ~ ~ ~-20 0 0");
		s.test.waitTicks(10);
		s.shot("point");
		command("execute as @a at @s run tp @s ~ ~ ~ 25 0");
		s.test.waitTicks(5);
		s.shot("point-aside");
		command("kill @a");
		s.test.waitTicks(10);
		s.run(mc -> mc.player.respawn());
		s.test.waitTicks(20);
		check(s.ask(mc -> Points.all().size() == 2 && Points.all().getLast().name.equals(Points.DEATH)), "a death is marked");
		s.run(mc -> mc.gui.setScreen(new loom.client.ui.PointsScreen(null, null)));
		s.test.waitTicks(10);
		s.shot("points");
		s.in.pressKey(InputConstants.KEY_ESCAPE);
		s.test.waitTicks(3);

		s.in.pressKey(InputConstants.KEY_F7);
		s.test.waitTicks(5);
		check(lines().getFirst().endsWith("on my way"), "a key sends a text");

		s.in.pressKey(o -> o.keyScreenshot);
		s.test.waitTicks(25);
		s.shot("preview");
		check(lines().stream().noneMatch(l -> l.contains("screenshot")), "the picture comes instead of a message");
	}
}
