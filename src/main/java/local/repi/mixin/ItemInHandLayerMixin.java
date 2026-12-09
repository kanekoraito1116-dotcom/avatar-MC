package local.repi.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import local.repi.RepiPlayer;
import net.minecraft.client.model.ArmedModel;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.layers.ItemInHandLayer;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(ItemInHandLayer.class)
abstract class ItemInHandLayerMixin {
    @Redirect(method = "renderArmWithItem", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/model/ArmedModel;translateToHand(Lnet/minecraft/world/entity/HumanoidArm;Lcom/mojang/blaze3d/vertex/PoseStack;)V"))
    private void repi$holdAtGrip(ArmedModel model, HumanoidArm side, PoseStack pose,
                                LivingEntity entity, ItemStack item, ItemDisplayContext context, HumanoidArm arm,
                                PoseStack originalPose, MultiBufferSource buffers, int light) {
        if (entity instanceof AbstractClientPlayer player && model instanceof PlayerModel<?> playerModel
                && RepiPlayer.usesAvatarHands(player)) {
            RepiPlayer.anchor(playerModel, arm, pose);
        } else {
            model.translateToHand(side, pose);
        }
    }
}

