package local.repi;

import com.mojang.logging.LogUtils;
import net.minecraft.client.player.AbstractClientPlayer;
import net.neoforged.fml.loading.FMLPaths;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

final class RepiClipPlayer {
    private static final int MATRIX = 12;
    private static final List<String> STATES = List.of("idle", "walk", "run", "sprint", "rise", "fall", "hover", "preview");
    private static final Map<String, Clip> CLIPS = load();
    private static final Map<AbstractClientPlayer, Clock> clocks = new WeakHashMap<>();
    private record Clip(int joints, int frames, float duration, boolean loop, float[] keys) {}
    private record Clock(String state, float start) {}
    private static AbstractClientPlayer previewPlayer;
    private static float previewStart = Float.NaN;

    private static Map<String, Clip> load() {
        var result = new HashMap<String, Clip>();
        try (var resource = RepiClipPlayer.class.getResourceAsStream("/assets/repiplayer/motion-rig.txt")) {
            if (resource == null) return result;
            var rig = new String(resource.readAllBytes(), StandardCharsets.UTF_8).lines().skip(1).toList();
            var directory = FMLPaths.CONFIGDIR.get().resolve("repiplayer-motions");
            for (String state : STATES) {
                Path file = directory.resolve(state + ".rmc");
                if (!Files.isRegularFile(file)) continue;
                try {
                    var clip = read(file, rig);
                    result.put(state, clip);
                    LogUtils.getLogger().info("Repi motion {}: {} frames, {} bones, {} s", state,
                            clip.frames(), clip.joints(), clip.duration());
                } catch (IOException | RuntimeException error) {
                    LogUtils.getLogger().warn("Ignoring invalid Repi motion {}", state, error);
                }
            }
        } catch (IOException error) {
            LogUtils.getLogger().warn("Could not load the Repi motion rig", error);
        }
        return result;
    }

    private static Clip read(Path path, List<String> rig) throws IOException {
        if (Files.size(path) > 64L * 1024 * 1024) throw new IOException("File too large");
        var data = ByteBuffer.wrap(Files.readAllBytes(path)).order(ByteOrder.LITTLE_ENDIAN);
        if (data.getInt() != 0x31434D52) throw new IOException("Unsupported motion format");
        int joints = data.getInt(), frames = data.getInt();
        float duration = data.getFloat();
        boolean loop = data.get() != 0;
        if (joints != rig.size() || frames < 2 || frames > 3601
                || !Float.isFinite(duration) || duration <= 0 || duration > 120) {
            throw new IOException("Invalid motion dimensions");
        }
        for (String name : rig) {
            int length = Byte.toUnsignedInt(data.get());
            if ((length & 128) != 0) length = (length & 127) | (Byte.toUnsignedInt(data.get()) << 7);
            if (length < 1 || length > 512 || length > data.remaining()) throw new IOException("Invalid bone name");
            byte[] bytes = new byte[length];
            data.get(bytes);
            if (!name.equals(new String(bytes, StandardCharsets.UTF_8))) throw new IOException("Bone list does not match");
        }
        int size = joints * frames * MATRIX;
        if (data.remaining() != size * Float.BYTES) throw new IOException("Incomplete motion data");
        float[] keys = new float[size];
        for (int i = 0; i < size; i++) {
            keys[i] = data.getFloat();
            if (!Float.isFinite(keys[i])) throw new IOException("Non-finite bone matrix");
        }
        return new Clip(joints, frames, duration, loop, keys);
    }

    static void clearPreview() {
        previewPlayer = null;
        previewStart = Float.NaN;
    }

    static boolean togglePreview(AbstractClientPlayer player) {
        if (!CLIPS.containsKey("preview")) return false;
        previewPlayer = previewPlayer == player ? null : player;
        previewStart = Float.NaN;
        return true;
    }

    static Matrix4f[] sample(AbstractClientPlayer player, Matrix4f[] fallback, float age) {
        if (CLIPS.isEmpty()) return null;
        String state = state(player);
        if (player == previewPlayer) {
            if (!Float.isFinite(previewStart)) previewStart = age;
            Clip preview = CLIPS.get("preview");
            if (preview.loop() || age - previewStart <= preview.duration() * 20f) state = "preview";
            else previewPlayer = null;
        }
        Clock clock = clocks.get(player);
        if (clock == null || !clock.state().equals(state) || age < clock.start()) {
            clock = new Clock(state, age);
            clocks.put(player, clock);
        }
        Clip clip = CLIPS.get(state);
        if (clip == null && state.equals("sprint")) clip = CLIPS.get("run");
        if (clip == null) return null;
        float elapsed = (age - clock.start()) / 20f;
        float time = clip.loop() ? elapsed % clip.duration() : Math.min(elapsed, clip.duration());
        float index = time * (clip.frames() - 1) / clip.duration();
        int frame = Math.min((int) index, clip.frames() - 1);
        int next = Math.min(frame + 1, clip.frames() - 1);
        float overlap = index - frame;
        var result = java.util.Arrays.copyOf(fallback, fallback.length + clip.joints());
        var nextPose = new Matrix4f();
        var left = new Quaternionf();
        var right = new Quaternionf();
        var translation = new Vector3f();
        var scale = new Vector3f();
        var other = new Vector3f();
        for (int bone = 0; bone < clip.joints(); bone++) {
            var pose = matrix(clip, frame, bone, new Matrix4f());
            if (frame != next && overlap > 0.00001f) {
                matrix(clip, next, bone, nextPose);
                pose.getUnnormalizedRotation(left).normalize().slerp(nextPose.getUnnormalizedRotation(right).normalize(), overlap);
                pose.getTranslation(translation).lerp(nextPose.getTranslation(other), overlap);
                pose.getScale(scale).lerp(nextPose.getScale(other), overlap);
                pose.translationRotateScale(translation, left, scale);
            }
            result[fallback.length + bone] = pose;
        }
        return result;
    }

    private static Matrix4f matrix(Clip clip, int frame, int bone, Matrix4f into) {
        float[] a = clip.keys();
        int i = (frame * clip.joints() + bone) * MATRIX;
        return into.set(a[i], a[i+1], a[i+2], 0, a[i+3], a[i+4], a[i+5], 0,
                a[i+6], a[i+7], a[i+8], 0, a[i+9], a[i+10], a[i+11], 1);
    }

    private static String state(AbstractClientPlayer player) {
        if (player.isSleeping() || player.isPassenger() || player.isSwimming() || player.isFallFlying()) return "";
        if (player.getAbilities().flying) return "hover";
        if (!player.onGround()) return player.getDeltaMovement().y > .075 ? "rise" : "fall";
        if (player.walkAnimation.speed() < .02f) return "idle";
        if (player.isSprinting()) return "sprint";
        return player.walkAnimation.speed() > .55f ? "run" : "walk";
    }
}




