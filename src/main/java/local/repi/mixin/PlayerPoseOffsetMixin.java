package local.repi.mixin;

import local.repi.RepiPlayer;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(PlayerRenderer.class)
abstract class PlayerPoseOffsetMixin {
    @Inject(method = "getRenderOffset(Lnet/minecraft/client/player/AbstractClientPlayer;F)Lnet/minecraft/world/phys/Vec3;",
            at = @At("HEAD"), cancellable = true)
    private void repi$keepTheAvatarUpright(AbstractClientPlayer player, float partial, CallbackInfoReturnable<Vec3> result) {
        if (player.isCrouching() && RepiPlayer.replaces(player)) result.setReturnValue(Vec3.ZERO);
    }
}
