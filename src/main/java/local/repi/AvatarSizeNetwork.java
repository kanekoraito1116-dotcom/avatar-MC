package local.repi;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

final class AvatarSizeNetwork {
    static final float MIN = .65f;
    static final float MAX = 1.50f;
    private static final ResourceLocation MODIFIER = ResourceLocation.fromNamespaceAndPath("repiplayer", "height");

    record Resize(float scale) implements CustomPacketPayload {
        static final Type<Resize> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("repiplayer", "resize"));
        static final StreamCodec<RegistryFriendlyByteBuf, Resize> CODEC = StreamCodec.composite(
                ByteBufCodecs.FLOAT, Resize::scale, Resize::new);

        @Override public Type<Resize> type() { return TYPE; }
    }

    static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("1").optional().playToServer(Resize.TYPE, Resize.CODEC, (payload, context) -> {
            if (context.player() instanceof ServerPlayer player) setScale(player, payload.scale());
        });
    }

    private static void setScale(ServerPlayer player, float scale) {
        if (!Float.isFinite(scale) || scale < MIN || scale > MAX) return;
        var attribute = player.getAttribute(Attributes.SCALE);
        if (attribute == null) return;
        var previous = attribute.getModifier(MODIFIER);
        double previousMultiplier = previous == null ? 1 : 1 + previous.amount();
        float ratio = (float) (scale / previousMultiplier);
        if (ratio > 1) {
            var box = player.getBoundingBox();
            double half = box.getXsize() * ratio * .5;
            var resized = new AABB(player.getX() - half, box.minY, player.getZ() - half,
                    player.getX() + half, box.minY + box.getYsize() * ratio, player.getZ() + half);
            if (!player.level().noCollision(player, resized)) {
                player.displayClientMessage(net.minecraft.network.chat.Component.translatable("message.repiplayer.height_blocked"), true);
                return;
            }
        }
        if (scale == 1) attribute.removeModifier(MODIFIER);
        else attribute.addOrUpdateTransientModifier(new AttributeModifier(MODIFIER, scale - 1,
                AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
        player.refreshDimensions();
    }
}

