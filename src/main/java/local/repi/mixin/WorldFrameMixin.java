package local.repi.mixin;

import local.repi.RepiPlayer;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameRenderer.class)
abstract class WorldFrameMixin {
    @Inject(method = "renderLevel", at = @At("HEAD"))
    private void repi$beginWorld(DeltaTracker tracker, CallbackInfo callback) {
        RepiPlayer.beginWorld();
    }
}
