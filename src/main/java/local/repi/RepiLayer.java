package local.repi;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.layers.RenderLayer;


final class RepiLayer extends RenderLayer<AbstractClientPlayer, PlayerModel<AbstractClientPlayer>> {
    RepiLayer(RenderLayerParent<AbstractClientPlayer, PlayerModel<AbstractClientPlayer>> parent) {
        super(parent);
    }

    @Override
    public void render(PoseStack stack, MultiBufferSource buffers, int light, AbstractClientPlayer player,
                       float limbSwing, float limbSwingAmount, float partialTick, float ageInTicks,
                       float netHeadYaw, float headPitch) {
        if (player.isInvisible() || !RepiPlayer.replaces(player)) {
            return;
        }
        var mesh = RepiPlayer.MESH;
        var bones = RepiMotion.apply(player, mesh.transforms(getParentModel(), player.isCrouching()),
                limbSwing, limbSwingAmount, ageInTicks, partialTick);
        stack.pushPose();
        try {
            RepiPlayer.fitAvatar(stack);
            if (RepiFrame.shadowPass()) {
                mesh.castShadow(stack.last(), buffers, bones,
                        RepiPlayer.wardrobe(player), RepiPlayer.expression(player), light);
            } else {
                RepiFrame.queue(stack.last().pose(), bones, player, light);
            }
        } finally {
            stack.popPose();
        }
    }
}




