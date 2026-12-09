package local.repi.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;
import local.repi.RepiPlayer;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.ItemRenderer;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TieredItem;
import net.minecraft.world.level.Level;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ItemInHandRenderer.class)
abstract class HeldItemMixin {
    @WrapOperation(method = "renderItem", at = @At(value = "INVOKE", target =
            "Lnet/minecraft/client/renderer/entity/ItemRenderer;renderStatic(Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemDisplayContext;ZLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;Lnet/minecraft/world/level/Level;III)V"))
    private void repi$drawGrip(ItemRenderer renderer, LivingEntity entity, ItemStack item, ItemDisplayContext context,
                               boolean leftHand, PoseStack pose, MultiBufferSource buffers, Level level, int light,
                               int overlay, int seed, Operation<Void> original) {
        if (entity instanceof AbstractClientPlayer player && RepiPlayer.usesAvatarHands(player)
                && (context == ItemDisplayContext.FIRST_PERSON_LEFT_HAND || context == ItemDisplayContext.FIRST_PERSON_RIGHT_HAND)) {
            var arm = leftHand ? HumanoidArm.LEFT : HumanoidArm.RIGHT;
            var model = renderer.getModel(item, level, entity, seed);
            var itemPose = new PoseStack();
            model.getTransforms().getTransform(context).apply(leftHand, itemPose);
            // The handle of a conventional tool sits in the lower inside corner of its sprite.
            var grip = item.getItem() instanceof TieredItem ? new Vector3f(-.34f, -.34f, 0) : new Vector3f();
            itemPose.last().pose().transformPosition(grip);
            pose.pushPose();
            try {
                pose.translate(leftHand ? .13f : -.13f, .13f, -.06f);
                RepiPlayer.firstPersonArm(player, pose, arm, light);
                pose.scale(.78f, .78f, .78f);
                pose.translate(-grip.x, -grip.y, -grip.z);
                original.call(renderer, entity, item, context, leftHand, pose, buffers, level, light, overlay, seed);
            } finally {
                pose.popPose();
            }
            return;
        }
        original.call(renderer, entity, item, context, leftHand, pose, buffers, level, light, overlay, seed);
    }
}
