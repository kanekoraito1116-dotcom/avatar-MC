package local.repi.mixin;

import local.repi.RepiPlayer;
import net.minecraft.client.Camera;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Camera.class)
abstract class CameraMixin {
    @Shadow protected abstract void setPosition(Vec3 position);
    @Shadow public abstract Vec3 getPosition();

    @Inject(method = "setup", at = @At("TAIL"))
    private void repi$viewOrigin(BlockGetter level, Entity entity, boolean detached, boolean reverse,
                                 float partialTick, CallbackInfo callback) {
        if (!detached && entity instanceof AbstractClientPlayer player && RepiPlayer.usesAvatarHands(player)
                && !player.isSleeping()) {
            float yaw = Mth.rotLerp(partialTick, player.yBodyRotO, player.yBodyRot) * Mth.DEG_TO_RAD;
            float forward = RepiPlayer.avatarViewOffset() * player.getScale();
            setPosition(getPosition().add(-Mth.sin(yaw) * forward, 0, Mth.cos(yaw) * forward));
        }
    }
}
