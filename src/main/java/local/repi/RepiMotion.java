package local.repi;

import com.mojang.logging.LogUtils;
import net.minecraft.client.player.AbstractClientPlayer;
import org.joml.Matrix4f;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

final class RepiMotion {
    private static final Map<String, Matrix4f[]> POSES = load();

    private static Map<String, Matrix4f[]> load() {
        var stream = RepiMotion.class.getResourceAsStream("/assets/repiplayer/repi-motion.tsv");
        if (stream == null) return Map.of();
        var poses = new HashMap<String, Matrix4f[]>();
        try (var reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                var fields = line.split("\t");
                int frames = Integer.parseInt(fields[1]);
                var columns = reader.readLine().split("\t");
                var matrices = new Matrix4f[6];
                for (int joint = 0; joint < matrices.length; joint++) {
                    float[] data = new float[16];
                    for (int i = 0; i < data.length; i++) {
                        data[i] = Float.parseFloat(columns[joint * 16 + i]);
                    }
                    matrices[joint] = new Matrix4f().set(data);
                }
                poses.put(fields[0], matrices);
                for (int i = 1; i < frames; i++) reader.readLine();
            }
        } catch (IOException | RuntimeException error) {
            LogUtils.getLogger().error("Could not read Repi pose data", error);
        }
        return poses;
    }

    // Authored joint angles in radians, indexed by eight equally spaced phases of a stride.
    private static final float[] WALK_LEG = {-.36f, -.23f, -.03f, .19f, .29f, .22f, .05f, -.21f};
    private static final float[] RUN_LEG = {-.64f, -.42f, -.04f, .40f, .55f, .42f, .08f, -.34f};
    private static final float[] WALK_ARM = {.19f, .17f, .06f, -.10f, -.22f, -.18f, -.05f, .12f};
    private static final float[] RUN_ARM = {.41f, .30f, .08f, -.25f, -.49f, -.33f, -.09f, .25f};

    private static float sample(float[] keys, float phase) {
        float index = (phase - (float) Math.floor(phase)) * keys.length;
        int first = (int) index;
        float t = index - first;
        t = t * t * (3 - 2 * t);
        return keys[first] + t * (keys[(first + 1) % keys.length] - keys[first]);
    }

    private static boolean aiming(AbstractClientPlayer player) {
        return !player.getMainHandItem().isEmpty() || !player.getOffhandItem().isEmpty()
                || player.swinging || player.isUsingItem();
    }

    private static Matrix4f[] stride(AbstractClientPlayer player, Matrix4f[] fallback, float distance, float amount) {
        var standing = POSES.get("repi_stand");
        if (standing == null) return fallback;
        var result = standing.clone();
        result[1] = fallback[1];
        boolean running = player.isSprinting();
        float phase = distance / (running ? 8.7f : 6.4f);
        float strength = Math.clamp(amount * 3f, 0f, 1f);
        float[] leg = running ? RUN_LEG : WALK_LEG;
        float[] arm = running ? RUN_ARM : WALK_ARM;
        float bob = (float) (0.5 + 0.5 * Math.cos(phase * Math.PI * 4)) * (running ? .048f : .023f) * strength;
        boolean held = aiming(player);
        for (int i = 0; i < 2; i++) {
            float step = phase + i * .5f;
            result[4 + i] = RepiPlayer.MESH.rotateJoint(4 + i, sample(leg, step) * strength, 0, 0)
                    .mul(standing[4 + i]);
            result[2 + i] = held ? fallback[2 + i] :
                    RepiPlayer.MESH.rotateJoint(2 + i, sample(arm, step) * strength, 0, 0).mul(standing[2 + i]);
        }
        result[0] = new Matrix4f().translation(0, -bob, 0).mul(standing[0]);
        return result;
    }

    static Matrix4f[] apply(AbstractClientPlayer player, Matrix4f[] fallback,
                            float distance, float amount, float age, float partialTick) {
        if (player.isSleeping() || player.isPassenger() || player.isSwimming()
                || player.isFallFlying()) {
            return fallback;
        }
        if (RepiPlayer.usingRepi()) {
            var imported = RepiClipPlayer.sample(player, fallback, age);
            if (imported != null) return imported;
        }
        if (RepiPlayer.MESH.gait != null) return AvatarGait.sample(RepiPlayer.MESH.gait, player, fallback, partialTick);
        if (!RepiPlayer.usingRepi()) return fallback;
        String pose;
        if (player.getAbilities().flying || !player.onGround()) {
            pose = player.getDeltaMovement().y > 0.075 ? "proxy_fall_short" : "proxy_fall_long";
        } else if (player.walkAnimation.speed() < 0.02f) {
            pose = "repi_stand";
        } else {
            return stride(player, fallback, distance, amount);
        }
        var source = POSES.get(pose);
        if (source == null) return fallback;
        var matrices = source.clone();
        matrices[1] = fallback[1];
        if (aiming(player)) {
            matrices[2] = fallback[2];
            matrices[3] = fallback[3];
        }
        if (player.getAbilities().flying) {
            float floatOffset = (float) Math.sin(age * 0.12f) * .035f;
            for (int i = 0; i < matrices.length; i++) {
                matrices[i] = new Matrix4f().translation(0, floatOffset, 0).mul(matrices[i]);
            }
        }
        return matrices;
    }
}





