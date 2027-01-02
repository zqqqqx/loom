package loom.client.items;

import com.google.gson.JsonArray;
import java.util.BitSet;
import loom.client.Keys;
import loom.client.Option;
import loom.client.Options;
import loom.client.WorldData;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

/** Slots the player locked, and dropping whole stacks. */
public final class Slots {
	private static final Option LOCK = Options.get("lock"), LOCK_KEY = Options.get("lock.key"), DROPS = Options.get("lock.drop"), MOVES = Options.get("lock.move");
	private static final Option STACK = Options.get("drop"), STACK_KEY = Options.get("drop.key");
	private static BitSet locked = new BitSet();
	private static int version = -1;

	private Slots() { }

	private static BitSet locked() {
		var data = WorldData.now();
		if (version != WorldData.version) {
			version = WorldData.version;
			locked = new BitSet();
			if (data.has("locked")) data.getAsJsonArray("locked").forEach(e -> locked.set(Math.clamp(e.getAsInt(), 0, 99)));
		}
		return locked;
	}
	public static boolean locked(int slot) {
		return LOCK.active() && slot >= 0 && locked().get(slot);
	}
	public static void toggle(int slot) {
		locked().flip(slot);
		var list = new JsonArray();
		locked.stream().forEach(list::add);
		WorldData.now().add("locked", list);
		WorldData.save();
	}

	/** A key or button while the mouse is over this slot. Returns true if it was for Loom. */
	public static boolean press(AbstractContainerMenu menu, Slot slot, int code) {
		if (slot == null || code == Keys.NONE) return false;
		if (LOCK.active() && code == (int) LOCK_KEY.get() && slot.container instanceof Inventory) {
			toggle(slot.getContainerSlot());
			return true;
		}
		if (STACK.active() && code == (int) STACK_KEY.get() && slot.hasItem() && menu.getCarried().isEmpty()) {
			var mc = Minecraft.getInstance();
			mc.gameMode.handleContainerInput(menu.containerId, slot.index, 1, ContainerInput.THROW, mc.player);
			return true;
		}
		return false;
	}
	/** The same key while playing throws what is in the hand. */
	public static boolean press(int code) {
		var mc = Minecraft.getInstance();
		if (!STACK.active() || code != (int) STACK_KEY.get() || mc.player == null || mc.player.isSpectator()) return false;
		mc.gameMode.dropItem(mc.player, true);
		return true;
	}

	/** Whether this click has to be stopped. */
	public static boolean stops(AbstractContainerMenu menu, int slot, int button, ContainerInput input) {
		if (!LOCK.active() || slot < 0 || slot >= menu.slots.size()) return false;
		Slot s = menu.slots.get(slot);
		boolean here = s.container instanceof Inventory && locked(s.getContainerSlot());
		// Number keys take from the hotbar, which can be another slot than the one under the mouse.
		if (input == ContainerInput.SWAP) here |= locked(button);
		boolean stop = here && (input == ContainerInput.THROW ? DROPS.active() : MOVES.active() && input != ContainerInput.CLONE);
		// A double click collects from everywhere.
		if (input == ContainerInput.PICKUP_ALL && MOVES.active()) {
			var held = menu.getCarried();
			stop = menu.slots.stream().anyMatch(o -> o.container instanceof Inventory && locked(o.getContainerSlot()) && ItemStack.isSameItemSameComponents(o.getItem(), held));
		}
		if (stop) tell();
		return stop;
	}
	public static boolean stopsDrop(Inventory inventory) {
		boolean stop = DROPS.active() && locked(inventory.getSelectedSlot()) && !inventory.getSelectedItem().isEmpty();
		if (stop) tell();
		return stop;
	}
	/** The key that swaps both hands. */
	public static boolean stopsSwap(Inventory inventory) {
		boolean stop = MOVES.active() && (locked(inventory.getSelectedSlot()) || locked(Inventory.SLOT_OFFHAND));
		if (stop) tell();
		return stop;
	}
	/** Picking a block can fetch it from the inventory and put something else there. */
	public static boolean stopsPick(Inventory inventory, ItemStack wanted) {
		if (!MOVES.active() || !LOCK.active() || wanted.isEmpty()) return false;
		int from = inventory.findSlotMatchingItem(wanted);
		boolean stop = from >= Inventory.getSelectionSize() && (locked(from) || locked(inventory.getSuitableHotbarSlot()));
		if (stop) tell();
		return stop;
	}
	private static void tell() {
		Minecraft.getInstance().gui.hud.setOverlayMessage(Component.literal("This slot is locked"), false);
	}

	public static void draw(GuiGraphicsExtractor g, AbstractContainerMenu menu, int left, int top) {
		if (!LOCK.active() || locked().isEmpty()) return;
		for (Slot s : menu.slots) {
			if (!(s.container instanceof Inventory) || !s.isActive() || !locked.get(s.getContainerSlot())) continue;
			int x = left + s.x + 10, y = top + s.y - 1;
			g.fill(x, y, x + 7, y + 8, 0xC0090A0C);
			g.fill(x + 2, y + 1, x + 5, y + 2, 0xFFFFFFFF);
			g.fill(x + 2, y + 2, x + 3, y + 4, 0xFFFFFFFF);
			g.fill(x + 4, y + 2, x + 5, y + 4, 0xFFFFFFFF);
			g.fill(x + 1, y + 4, x + 6, y + 7, 0xFFFFFFFF);
		}
	}
}
