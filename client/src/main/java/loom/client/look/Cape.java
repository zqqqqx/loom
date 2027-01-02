package loom.client.look;

import loom.client.Option;
import loom.client.Options;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.model.player.PlayerCapeModel;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;

/** A cape made of eight strips that hang on each other, so it can wave. */
public final class Cape extends PlayerCapeModel {
	private static final Option ON = Options.get("cape"), STRENGTH = Options.get("cape.strength");
	private static final int STRIPS = 8;
	/** One for all players, it is posed again for each. */
	private static Cape model;
	private final ModelPart[] strips = new ModelPart[STRIPS];

	private Cape(ModelPart root) {
		super(root);
		ModelPart part = body.getChild("cape");
		for (int i = 0; i < STRIPS; i++) {
			strips[i] = part;
			if (i + 1 < STRIPS) part = part.getChild("strip");
		}
	}
	/** Loom's cape, or null while it is off. */
	public static Cape model() {
		if (!ON.active()) return null;
		if (model == null) model = new Cape(layer().bakeRoot());
		return model;
	}
	private static LayerDefinition layer() {
		MeshDefinition mesh = PlayerModel.createMesh(CubeDeformation.NONE, false);
		var part = mesh.getRoot().clearRecursively().getChild("body");
		for (int i = 0; i < STRIPS; i++) {
			// Each strip shows its own two lines of the picture. They hang on the outer side, so no gaps are seen from behind.
			var box = CubeListBuilder.create().texOffs(0, i * 2).addBox(-5, 0, i == 0 ? -1 : 0, 10, 2, 1, CubeDeformation.NONE, 1, 0.5f);
			part = part.addOrReplaceChild(i == 0 ? "cape" : "strip", box, i == 0 ? PartPose.offsetAndRotation(0, 0, 2, 0, (float) Math.PI, 0) : PartPose.offset(0, 2, i == 1 ? -1 : 0));
		}
		return LayerDefinition.create(mesh, 64, 64);
	}

	@Override
	public void setupAnim(AvatarRenderState state) {
		super.setupAnim(state);
		float speed = Math.min(1, state.walkAnimationSpeed), strength = STRENGTH.number() / 100;
		// Standing still only a breath of wind, running a real wave that travels down.
		float wave = (1.2f + 4.5f * speed) * strength, time = state.ageInTicks * (0.09f + 0.35f * speed);
		// The faster, the more the lower end hangs behind the upper one.
		float hang = Math.min(state.capeLean, 90) * 0.06f * strength;
		for (int i = 1; i < STRIPS; i++) {
			float low = (float) i / STRIPS;
			strips[i].xRot = (float) Math.toRadians(hang * low + wave * low * Math.sin(time - i * 0.75f));
		}
	}
}
