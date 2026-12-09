package local.repi;

import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

import java.util.WeakHashMap;

final class AvatarLighting {
    record Color(float r, float g, float b) {
        static final Color WHITE = new Color(1, 1, 1);
        Color mix(Color other, float amount) {
            return new Color(r + (other.r - r) * amount, g + (other.g - g) * amount, b + (other.b - b) * amount);
        }
        Color scale(float amount) { return new Color(r * amount, g * amount, b * amount); }
    }

    record Volume(Color lower, Color upper) {
        static Volume uniform(Color light) { return new Volume(light, light); }
    }

    private record Probe(int tick, BlockPos origin, Color glow) {}
    private static final WeakHashMap<AbstractClientPlayer, Probe[]> local = new WeakHashMap<>();
    private static final java.nio.ByteBuffer pixel = BufferUtils.createByteBuffer(4);
    private static Color shaderSky = Color.WHITE;
    private static float shaderGain = 1;
    private static net.minecraft.client.multiplayer.ClientLevel observedLevel;
    private static long sampledAt = Long.MIN_VALUE;

    static Color sample(AbstractClientPlayer player, int packed, boolean worldView, boolean shader) {
        var origin = BlockPos.containing(player.getX(), player.getY() + player.getEyeHeight() * .84, player.getZ());
        return at(player, origin, packed, worldView, shader, 1);
    }

    static Volume volume(AbstractClientPlayer player, int packed, boolean worldView, boolean shader) {
        if (!worldView) return Volume.uniform(Color.WHITE);
        var level = player.level();
        var lo = BlockPos.containing(player.getX(), player.getY() + player.getBbHeight() * .18, player.getZ());
        int lowerPacked = LightTexture.pack(level.getBrightness(net.minecraft.world.level.LightLayer.BLOCK, lo),
                level.getBrightness(net.minecraft.world.level.LightLayer.SKY, lo));
        Color lower = at(player, lo, lowerPacked, true, shader, 0);
        Color upper = sample(player, packed, true, shader);
        // Soften the gradient so light at one end of a small avatar still fills the other end.
        return new Volume(lower.mix(upper, .20f), upper.mix(lower, .20f));
    }

    private static Color at(AbstractClientPlayer player, BlockPos origin, int packed,
                            boolean worldView, boolean shader, int slot) {
        var level = Minecraft.getInstance().level;
        if (!worldView || level == null) return Color.WHITE;
        float day = (float) Math.cos(level.getTimeOfDay(1) * Math.PI * 2);
        float sun = Math.clamp((day + .14f) * 1.33f, 0, 1);
        float weather = 1 - .42f * level.getRainLevel(1) - .12f * level.getThunderLevel(1);
        float sky = level.dimensionType().hasSkyLight()
                ? LightTexture.sky(packed) / 15f * (.12f + .88f * sun) * weather : 0;
        float block = (float) Math.pow(LightTexture.block(packed) / 15f, 1.24);
        Vec3 skyColor = level.getSkyColor(player.position(), 1);
        Color skyTint = new Color(.80f, .91f, 1.22f)
                .mix(normalize((float) skyColor.x, (float) skyColor.y, (float) skyColor.z), sun);
        if (shader && level == observedLevel) skyTint = skyTint.mix(shaderSky, .35f * sun);
        float localWeight = block / Math.max(.05f, sky + block);
        Color tint = Color.WHITE.mix(skyTint, .33f * (1 - localWeight))
                .mix(blockColor(player, origin, block, slot), .70f * localWeight * (float) Math.sqrt(block));
        float brightness = .15f + .84f * Math.max(sky, block);
        if (shader && level == observedLevel) brightness *= 1 + (shaderGain - 1) * sky;
        return tint.scale(brightness);
    }

    static void sampleShaderSky(Camera camera, boolean active) {
        var game = Minecraft.getInstance();
        var level = game.level;
        if (level != observedLevel || !active) {
            observedLevel = level;
            shaderSky = Color.WHITE;
            shaderGain = 1;
            sampledAt = Long.MIN_VALUE;
        }
        if (!active || level == null || game.player == null || camera.getXRot() > 17) return;
        long tick = level.getGameTime();
        if (sampledAt != Long.MIN_VALUE && tick >= sampledAt && tick - sampledAt < 12) return;
        sampledAt = tick;
        Vec3 cameraPos = camera.getPosition();
        var ray = new Vec3(camera.getLookVector()).add(new Vec3(camera.getUpVector()).scale(.45)).normalize();
        if (!level.dimensionType().hasSkyLight() || ray.y < .15 || level.clip(new ClipContext(cameraPos,
                cameraPos.add(ray.scale(96)), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, game.player)).getType()
                != HitResult.Type.MISS) return;

        var target = game.getMainRenderTarget();
        if (target.frameBufferId <= 0 || target.viewWidth < 4 || target.viewHeight < 4) return;
        int previous = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        try {
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, target.frameBufferId);
            pixel.clear();
            GL11.glReadPixels(target.viewWidth / 2, target.viewHeight * 4 / 5, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixel);
        } finally {
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, previous);
        }
        float r = Byte.toUnsignedInt(pixel.get(0)) / 255f;
        float g = Byte.toUnsignedInt(pixel.get(1)) / 255f;
        float b = Byte.toUnsignedInt(pixel.get(2)) / 255f;
        float mean = (r + g + b) / 3;
        if (mean > .12f && mean < .992f) {
            shaderSky = shaderSky.mix(normalize(r, g, b), .24f);
            shaderGain += (Math.clamp(.81f + mean * .22f, .85f, 1.03f) - shaderGain) * .24f;
        }
    }

    private static Color blockColor(AbstractClientPlayer player, BlockPos origin, float light, int slot) {
        if (light <= .04f) return Color.WHITE;
        var level = player.level();
        var probes = local.computeIfAbsent(player, unused -> new Probe[2]);
        Probe cached = probes[slot];
        if (cached != null && origin.equals(cached.origin()) && player.tickCount - cached.tick() < 8) return cached.glow();
        var pos = new BlockPos.MutableBlockPos();
        float r = 0, g = 0, b = 0, total = 0;
        for (int x = -5; x <= 5; x++) for (int y = -4; y <= 4; y++) for (int z = -5; z <= 5; z++) {
            int distance2 = x * x + y * y + z * z;
            if (distance2 > 30) continue;
            pos.setWithOffset(origin, x, y, z);
            var state = level.getBlockState(pos);
            int emission = state.getLightEmission(level, pos);
            if (emission <= 0) continue;
            String name = BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
            Color color = emitter(name, state.getMapColor(level, pos).col);
            float weight = emission / (1f + distance2);
            r += color.r * weight;
            g += color.g * weight;
            b += color.b * weight;
            total += weight;
        }
        Color glow = total > 0 ? new Color(r / total, g / total, b / total) : Color.WHITE;
        probes[slot] = new Probe(player.tickCount, origin, glow);
        return glow;
    }

    private static Color emitter(String name, int mapColor) {
        if (name.contains("soul")) return new Color(.58f, .99f, 1.45f);
        if (name.contains("redstone")) return new Color(1.38f, .65f, .58f);
        if (name.contains("torch") || name.contains("lantern") || name.contains("fire") || name.contains("lava")
                || name.contains("glowstone") || name.contains("shroomlight")) return new Color(1.32f, .94f, .61f);
        if (mapColor == 0) return Color.WHITE;
        return normalize((mapColor >> 16 & 255) / 255f, (mapColor >> 8 & 255) / 255f, (mapColor & 255) / 255f);
    }

    private static Color normalize(float r, float g, float b) {
        float mean = (r + g + b) / 3;
        if (mean < .05f) return Color.WHITE;
        return new Color(Math.clamp(r / mean, .55f, 1.42f), Math.clamp(g / mean, .55f, 1.42f),
                Math.clamp(b / mean, .55f, 1.42f));
    }
}

