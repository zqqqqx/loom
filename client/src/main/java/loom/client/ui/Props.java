package loom.client.ui;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import loom.client.Loom;
import loom.client.pvp.Shields;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.Sheets;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.entity.state.HumanoidRenderState;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.client.renderer.entity.state.SheepRenderState;
import net.minecraft.client.renderer.entity.state.ZombieRenderState;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.data.AtlasIds;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity.SwingDescription;
import net.minecraft.world.entity.player.PlayerSkin;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.SwingAnimation;

/** What stands in Loom's small 3D pictures: blocks, players, things and light. All of it uses the textures the player has. */
final class Props {
	private static final int LIGHT = 15728880;

	private Props() { }

	static TextureAtlasSprite block(String name) {
		return Minecraft.getInstance().getAtlasManager().getAtlasOrThrow(AtlasIds.BLOCKS).getSprite(Identifier.withDefaultNamespace("block/" + name));
	}
	/** Without a world some things are not ready. The picture then goes without them. */
	static ItemStack stack(Item item) {
		try {
			return new ItemStack(item);
		} catch (RuntimeException e) {
			return ItemStack.EMPTY;
		}
	}
	static PlayerSkin me() {
		var mc = Minecraft.getInstance();
		return mc.player == null ? skin(15) : mc.player.getSkin();
	}
	/** Minecraft's own characters by their number: 9 is Alex, 15 is Steve. */
	static PlayerSkin skin(int n) {
		return DefaultPlayerSkin.get(new UUID(0, n));
	}

	/** A few blocks as one shape. Sides nobody can see are left out. */
	static final class Blocks implements Stage.Piece {
		record Kind(String top, String side, int tint) { }
		static final Kind GRASS = new Kind("grass_block_top", "grass_block_side", 0xFF7CBD55), STONE = new Kind("stone", "stone", -1), LOG = new Kind("cherry_log_top", "cherry_log", -1), CHERRY = new Kind("cherry_leaves", "cherry_leaves", -1),
			TRUNK = new Kind("spruce_log_top", "spruce_log", -1), SPRUCE = new Kind("spruce_leaves", "spruce_leaves", 0xFF5B8F5F), PLANKS = new Kind("oak_planks", "oak_planks", -1), DEEP = new Kind("deepslate_bricks", "deepslate_bricks", -1);
		private record Side(int x, int y, int z, int way, Kind kind) { }
		/** Corners seen from outside, starting at the lower left: up, down, north, south, west, east. */
		private static final int[][] CORNERS = { { 0,1,1, 1,1,1, 1,1,0, 0,1,0 }, { 0,0,0, 1,0,0, 1,0,1, 0,0,1 }, { 1,0,0, 0,0,0, 0,1,0, 1,1,0 }, { 0,0,1, 1,0,1, 1,1,1, 0,1,1 }, { 0,0,0, 0,0,1, 0,1,1, 0,1,0 }, { 1,0,1, 1,0,0, 1,1,0, 1,1,1 } };
		private static final int[][] WAYS = { { 0, 1, 0 }, { 0, -1, 0 }, { 0, 0, -1 }, { 0, 0, 1 }, { -1, 0, 0 }, { 1, 0, 0 } };
		private static final float[] SHADE = { 1, 0.5f, 0.8f, 0.8f, 0.62f, 0.62f };
		private final Map<List<Integer>, Kind> all = new HashMap<>();
		private List<Side> sides;

		Blocks put(int x, int y, int z, Kind kind) {
			all.putIfAbsent(List.of(x, y, z), kind);
			sides = null;
			return this;
		}
		private void build() {
			sides = new ArrayList<>();
			all.forEach((at, kind) -> {
				for (int i = 0; i < 6; i++) {
					int[] w = WAYS[i];
					// Nobody looks from below or from behind.
					if (i == 1 || i == 3 || all.containsKey(List.of(at.get(0) + w[0], at.get(1) + w[1], at.get(2) + w[2]))) continue;
					sides.add(new Side(at.get(0), at.get(1), at.get(2), i, kind));
				}
			});
		}
		@Override
		public void submit(PoseStack pose, net.minecraft.client.renderer.SubmitNodeCollector nodes, net.minecraft.client.renderer.state.level.CameraRenderState camera) {
			if (sides == null) build();
			Map<String, TextureAtlasSprite> sprites = new HashMap<>();
			nodes.submitCustomGeometry(pose, Sheets.cutoutBlockItemSheet(), (p, out) -> {
				for (Side s : sides) {
					var sprite = sprites.computeIfAbsent(s.way < 2 ? s.kind.top : s.kind.side, Props::block);
					int[] c = CORNERS[s.way], w = WAYS[s.way];
					// The green of the grass is only painted on its top, the texture of the sides brings its own.
					int tint = s.kind == GRASS && s.way > 1 ? -1 : s.kind.tint;
					float shade = SHADE[s.way];
					int color = 0xFF000000 | (int) ((tint >> 16 & 255) * shade) << 16 | (int) ((tint >> 8 & 255) * shade) << 8 | (int) ((tint & 255) * shade);
					for (int i = 0; i < 4; i++) {
						out.addVertex(p, s.x + c[i * 3], s.y + c[i * 3 + 1], s.z + c[i * 3 + 2]).setColor(color).setUv(i == 0 || i == 3 ? sprite.getU0() : sprite.getU1(), i < 2 ? sprite.getV1() : sprite.getV0()).setOverlay(OverlayTexture.NO_OVERLAY).setLight(LIGHT).setNormal(p, 0, 1, 0);
					}
				}
			});
		}
	}

	/** A box of plain color, also see-through. */
	static Stage.Piece box(double x0, double y0, double z0, double x1, double y1, double z1, int color) {
		return boxes(List.of(new double[] { x0, y0, z0, x1, y1, z1 }), color, color);
	}
	/** Boxes that lose their color towards the top. */
	static Stage.Piece boxes(List<double[]> boxes, int color, int top) {
		return (pose, nodes, camera) -> nodes.submitCustomGeometry(pose, RenderTypes.debugQuads(), (p, out) -> {
			for (double[] b : boxes) for (int[] c : Blocks.CORNERS) for (int i = 0; i < 4; i++) vertex(p, out, b, c, i, color, top);
		});
	}
	private static void vertex(PoseStack.Pose p, VertexConsumer out, double[] b, int[] c, int i, int color, int top) {
		out.addVertex(p, (float) b[c[i * 3] * 3], (float) b[c[i * 3 + 1] * 3 + 1], (float) b[c[i * 3 + 2] * 3 + 2]).setColor(c[i * 3 + 1] == 1 ? top : color);
	}
	/** The edges of a box as thin bars. With `corners`, only the ends of each edge. */
	static Stage.Piece edges(double x0, double y0, double z0, double x1, double y1, double z1, double thick, boolean corners, int color) {
		double[] lo = { x0, y0, z0 }, hi = { x1, y1, z1 };
		List<double[]> all = new ArrayList<>();
		for (int along = 0; along < 3; along++) for (int i = 0; i < 4; i++) {
			double[] a = new double[3], b = new double[3];
			int u = (along + 1) % 3, v = (along + 2) % 3;
			a[u] = b[u] = (i & 1) == 0 ? lo[u] : hi[u];
			a[v] = b[v] = (i & 2) == 0 ? lo[v] : hi[v];
			double length = hi[along] - lo[along], part = corners ? Math.min(0.2, length * 0.3) : length;
			for (int end = 0; end < (corners ? 2 : 1); end++) {
				a[along] = end == 0 ? lo[along] : hi[along] - part;
				b[along] = a[along] + part;
				all.add(new double[] { a[0] - thick, a[1] - thick, a[2] - thick, b[0] + thick, b[1] + thick, b[2] + thick });
			}
		}
		return boxes(all, color, color);
	}

	private static Stage.Piece entity(EntityRenderState state, double x, double z, float yaw) {
		if (state instanceof LivingEntityRenderState living) living.bodyRot = yaw;
		var shade = boxes(List.of(new double[] { x - 0.36, 0.004, z - 0.36, x + 0.36, 0.008, z + 0.36 }, new double[] { x - 0.46, 0.004, z - 0.26, x + 0.46, 0.008, z + 0.26 }), 0x30000000, 0x30000000);
		return (pose, nodes, camera) -> {
			shade.submit(pose, nodes, camera);
			pose.translate(x, 0, z);
			Minecraft.getInstance().getEntityRenderDispatcher().submit(state, camera, 0, 0, 0, pose, nodes);
		};
	}
	/** How a person stands. `swing` is how far the blow is, 0 for none. */
	record Pose(float age, float walk, float speed, float swing) {
		static final Pose STILL = new Pose(0, 0.6f, 0.35f, 0);
	}
	static Stage.Piece person(PlayerSkin skin, double x, double z, float yaw, Pose how, Item hand, boolean netherite, boolean armor, boolean hurt) {
		var s = new AvatarRenderState();
		s.entityType = EntityTypes.PLAYER;
		s.skin = skin;
		pose(s, how);
		s.hasRedOverlay = hurt;
		// A cape is only seen where the picture is about it.
		s.showCape = !armor;
		s.capeLean = 10 + 50 * how.speed;
		if (armor) {
			s.headEquipment = stack(netherite ? Items.NETHERITE_HELMET : Items.DIAMOND_HELMET);
			s.chestEquipment = stack(netherite ? Items.NETHERITE_CHESTPLATE : Items.DIAMOND_CHESTPLATE);
			s.legsEquipment = stack(netherite ? Items.NETHERITE_LEGGINGS : Items.DIAMOND_LEGGINGS);
			s.feetEquipment = stack(netherite ? Items.NETHERITE_BOOTS : Items.DIAMOND_BOOTS);
		}
		if (hand != null) {
			s.rightHandItemStack = stack(hand);
			model(s.rightHandItemState, s.rightHandItemStack, ItemDisplayContext.THIRD_PERSON_RIGHT_HAND);
			if (!s.rightHandItemState.isEmpty()) s.rightArmPose = net.minecraft.client.model.HumanoidModel.ArmPose.ITEM;
		}
		return entity(s, x, z, yaw);
	}
	/** Somebody with a sword and a shield, held up or not. */
	static Stage.Piece guard(PlayerSkin skin, double x, double z, float yaw, Pose how, boolean up) {
		var s = new AvatarRenderState();
		s.entityType = EntityTypes.PLAYER;
		s.skin = skin;
		pose(s, how);
		s.rightHandItemStack = stack(Items.DIAMOND_SWORD);
		model(s.rightHandItemState, s.rightHandItemStack, ItemDisplayContext.THIRD_PERSON_RIGHT_HAND);
		s.rightArmPose = net.minecraft.client.model.HumanoidModel.ArmPose.ITEM;
		s.leftHandItemStack = stack(Items.SHIELD);
		Shields.picture = up;
		model(s.leftHandItemState, s.leftHandItemStack, ItemDisplayContext.THIRD_PERSON_LEFT_HAND);
		Shields.picture = false;
		s.leftArmPose = up ? net.minecraft.client.model.HumanoidModel.ArmPose.BLOCK : net.minecraft.client.model.HumanoidModel.ArmPose.ITEM;
		return entity(s, x, z, yaw);
	}
	private static void pose(HumanoidRenderState s, Pose how) {
		s.ageInTicks = how.age;
		s.walkAnimationPos = how.walk;
		s.walkAnimationSpeed = how.speed;
		s.swingAnimation = how.swing;
		if (how.swing > 0) s.currentSwing = new SwingDescription(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, 6);
	}
	static Stage.Piece sheep(double x, double z, float yaw) {
		var s = new SheepRenderState();
		s.entityType = EntityTypes.SHEEP;
		return entity(s, x, z, yaw);
	}
	static Stage.Piece zombie(double x, double z, float yaw, Pose how) {
		var s = new ZombieRenderState();
		s.entityType = EntityTypes.ZOMBIE;
		pose(s, how);
		return entity(s, x, z, yaw);
	}
	private static void model(ItemStackRenderState to, ItemStack stack, ItemDisplayContext how) {
		try {
			Minecraft.getInstance().getItemModelResolver().updateForTopItem(to, stack, how, Minecraft.getInstance().level, null, 0);
		} catch (RuntimeException e) {
			Loom.LOG.debug("No picture of {}", stack, e);
			to.clear();
		}
	}
	/** A thing on the ground that slowly turns. */
	static Stage.Piece thing(ItemStack stack, double x, double y, double z, float turn, float size) {
		return thing(stack, ItemDisplayContext.GROUND, x, y, z, turn, size);
	}
	static Stage.Piece thing(ItemStack stack, ItemDisplayContext how, double x, double y, double z, float turn, float size) {
		var s = new ItemStackRenderState();
		model(s, stack, how);
		return (pose, nodes, camera) -> {
			pose.translate(x, y, z);
			Stage.turn(pose, turn);
			pose.scale(size, size, size);
			s.submit(pose, nodes, LIGHT, OverlayTexture.NO_OVERLAY, 0);
		};
	}

	private static Blocks meadow;
	/** A meadow with cherry trees in front of hills. The camera stands at negative z and looks to positive z. */
	static Stage.Piece meadow() {
		return meadow(0xFFBFD6EC);
	}
	/** What is far away takes on the color of the air. */
	static Stage.Piece meadow(int air) {
		Blocks land = land();
		List<Stage.Piece> haze = new ArrayList<>();
		for (int z = 27; z >= 12; z -= 3) haze.add(box(-60, -3, z, 60, 30, z + 0.01, Ui.alpha(air, 0.1f)));
		return (pose, nodes, camera) -> {
			land.submit(pose, nodes, camera);
			for (var h : haze) h.submit(pose, nodes, camera);
		};
	}
	private static Blocks land() {
		if (meadow != null) return meadow;
		var b = new Blocks();
		for (int x = -26; x < 26; x++) for (int z = -6; z < 30; z++) {
			int h = height(x, z);
			b.put(x, h - 1, z, h > 7 ? Blocks.STONE : Blocks.GRASS);
			for (int y = h - 2; y > height(x, z - 1) - 2 && y > h - 4; y--) b.put(x, y, z, Blocks.STONE);
		}
		for (int[] t : new int[][] { { -7, 13, 3 }, { 8, 12, 4 }, { -15, 16, 4 }, { 2, 18, 3 }, { 16, 17, 4 } }) cherry(b, t[0], height(t[0], t[1]), t[1], t[2]);
		for (int[] t : new int[][] { { -3, 22, 7 }, { 12, 21, 8 }, { -11, 23, 8 }, { 20, 22, 7 }, { -21, 21, 9 }, { 6, 25, 7 } }) spruce(b, t[0], height(t[0], t[1]), t[1], t[2]);
		return meadow = b;
	}
	private static int height(int x, int z) {
		// A flat place in front, two soft hills behind it and a gap between them where the sky comes down.
		double far = Math.max(0, z - 11 + 2 * Math.sin(x * 0.45)), gap = 1 - Math.exp(-Math.pow((x - 2) / 7.0, 2)), sides = Math.max(0, Math.abs(x) - 17);
		return (int) Math.round(far * gap * (0.3 + 0.13 * Math.sin(x * 0.31 + 1)) + sides * 0.22 + 0.5 * Math.sin(x * 0.7 + z * 0.4) * Math.min(1, far * 0.3));
	}
	private static void cherry(Blocks b, int x, int y, int z, int t) {
		for (int i = 0; i < t; i++) b.put(x, y + i, z, Blocks.LOG);
		for (int a = -3; a <= 3; a++) for (int c = -2; c <= 2; c++) for (int i = 0; i < 4; i++) {
			double r = a * a / 9.5 + c * c / 6.5 + (i - 1) * (i - 1) / 4.0;
			if (r + 0.25 * Math.sin(a * 2.3 + c * 1.7 + i) < 1) b.put(x + a, y + t - 1 + i, z + c, Blocks.CHERRY);
		}
	}
	private static void spruce(Blocks b, int x, int y, int z, int t) {
		for (int i = 0; i < t; i++) b.put(x, y + i, z, Blocks.TRUNK);
		for (int i = 2; i < t + 2; i++) {
			int r = Math.max(i <= t ? 1 : 0, Math.round((t + 1 - i) * 0.45f) - i % 2);
			for (int a = -r; a <= r; a++) for (int c = -r; c <= r; c++) if (Math.abs(a) + Math.abs(c) <= r + (r > 1 ? 1 : 0)) b.put(x + a, y + i, z + c, Blocks.SPRUCE);
		}
	}
}
