package local.repi.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import local.repi.RepiPlayer;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.LevelReader;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(EntityRenderDispatcher.class)
abstract class VanillaShadowMixin {
    @Inject(method = "renderShadow", at = @At("HEAD"), cancellable = true)
    private static void repi$hideShadow(PoseStack pose, MultiBufferSource buffers, Entity entity,
                                        float opacity, float partialTick, LevelReader level, float size,
                                        CallbackInfo callback) {
        if (entity instanceof AbstractClientPlayer player && RepiPlayer.replaces(player)) {
            callback.cancel();
        }
    }
}
