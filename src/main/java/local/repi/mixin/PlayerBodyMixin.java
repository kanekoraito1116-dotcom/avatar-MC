package local.repi.mixin;

import local.repi.RepiPlayer;

import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(LivingEntityRenderer.class)
abstract class PlayerBodyMixin {
    @Inject(method = "getRenderType", at = @At("HEAD"), cancellable = true)
    private void repi$hideVanillaBody(LivingEntity entity, boolean bodyVisible, boolean translucent,
                                     boolean glowing, CallbackInfoReturnable<RenderType> result) {
        if (entity instanceof AbstractClientPlayer player && RepiPlayer.replaces(player)) {
            result.setReturnValue(null);
        }
    }
}


