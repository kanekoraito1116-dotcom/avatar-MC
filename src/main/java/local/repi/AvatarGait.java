package local.repi;

import com.mojang.logging.LogUtils;
import net.minecraft.client.player.AbstractClientPlayer;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.io.DataInputStream;
import java.io.IOException;
import java.util.WeakHashMap;

final class AvatarGait {
    private static final int HIPS = 0, CHEST = 1, HEAD = 2;
    private static final int LEFT_ARM = 3, LEFT_LEG = 9, ROLE_COUNT = 15;
    private static final float STANCE = .60f;
    private static final float RENDER_SCALE = .9375f;
    private static final float TAU = (float) (2 * Math.PI);
    private static final WeakHashMap<AbstractClientPlayer, Motion> clocks = new WeakHashMap<>();

    record Rig(Vector3f[] point, byte[] role, float legLength, boolean imported) {
        static Rig load(String prefix) {
            var source = AvatarGait.class.getResourceAsStream("/assets/repiplayer/" + prefix + "gait-rig.bin");
            if (source == null) return null;
            try (source) {
                Rig rig = read(source, false);
                LogUtils.getLogger().info("Avatar gait {} uses {} skin joints, leg length {}",
                        prefix.isEmpty() ? "repi" : prefix, rig.role().length, rig.legLength());
                return rig;
            } catch (IOException error) {
                LogUtils.getLogger().warn("Could not load avatar gait rig {}", prefix, error);
                return null;
            }
        }

        static Rig read(java.io.InputStream source, boolean imported) throws IOException {
            var input = new DataInputStream(source);
            if (input.readInt() != 0x47415431) throw new IOException("Invalid gait rig format");
            int count = input.readInt();
            if (count < 1 || count > 4096) throw new IOException("Invalid rig size");
            var point = new Vector3f[ROLE_COUNT];
            for (int i = 0; i < point.length; i++) {
                point[i] = new Vector3f(input.readFloat(), input.readFloat(), input.readFloat());
                if (!point[i].isFinite() || point[i].length() > 64) throw new IOException("Invalid joint position");
            }
            byte[] role = input.readNBytes(count);
            if (role.length != count || input.read() != -1) throw new IOException("Incomplete gait rig");
            for (byte value : role) {
                if (value < 0 || value >= ROLE_COUNT) throw new IOException("Unknown gait joint role");
            }
            for (int joint : new int[]{3, 4, 6, 7, 9, 10, 12, 13}) {
                if (point[joint].distance(point[joint + 1]) < .005f) throw new IOException("Degenerate limb");
            }
            float length = (point[9].distance(point[10]) + point[10].distance(point[11])
                    + point[12].distance(point[13]) + point[13].distance(point[14])) * .5f;
            if (length < .05f || length > 12) throw new IOException("Invalid leg length");
            return new Rig(point, role, length, imported);
        }

        Quaternionf armToHorizontal(int side) {
            int shoulder = LEFT_ARM + side * 3;
            return new Quaternionf().rotationTo(new Vector3f(point[shoulder + 1]).sub(point[shoulder]),
                    new Vector3f(side == 0 ? 1 : -1, 0, 0));
        }
    }

    private static final class Motion {
        Rig rig;
        int tick = -1;
        double x;
        double z;
        float phase;
        float phaseAdvance;
        float stride;
        float strength;
        float run;
        float air;
        float lift;
        float landing;
        float localX;
        float localZ = -1;
        boolean grounded = true;
    }

    private record Foot(Vector3f ankle, float toe, boolean planted) {}

    static void tick(Rig rig, AbstractClientPlayer player) {
        update(clocks.computeIfAbsent(player, ignored -> new Motion()), rig, player);
    }

    static Matrix4f[] sample(Rig rig, AbstractClientPlayer player, Matrix4f[] vanilla, float partialTick) {
        var motion = clocks.get(player);
        if (motion == null || motion.rig != rig) return vanilla;
        var point = rig.point();
        var role = new Matrix4f[ROLE_COUNT];
        float phase = (motion.phase + 1 - motion.phaseAdvance * (1 - Math.clamp(partialTick, 0, 1))) % 1;
        float cycle = phase * TAU;
        float counter = (float) Math.sin(cycle);
        float impact = motion.landing * .042f;
        float beat = .5f - .5f * (float) Math.cos(cycle * 2);
        float hipDrop = (.008f + motion.strength * (.017f + .024f * motion.run) * beat + impact)
                * rig.legLength();
        float lean = (.07f + motion.run * .16f) * motion.strength * -motion.localZ;
        var leftFoot = footTarget(rig, motion, phase, 0);
        var rightFoot = footTarget(rig, motion, phase, 1);
        role[HIPS] = new Matrix4f().translation(-motion.localX * motion.strength * .022f, hipDrop, 0)
                .mul(turn(point[HIPS], lean * .48f, counter * .055f * motion.strength, 0));
        float contactDrop = Math.max(plantDrop(role[HIPS], point, LEFT_LEG, leftFoot),
                plantDrop(role[HIPS], point, LEFT_LEG + 3, rightFoot));
        role[HIPS].m31(role[HIPS].m31() + Math.min(contactDrop, rig.legLength() * .14f) * (1 - motion.air));
        role[CHEST] = new Matrix4f(role[HIPS]).mul(turn(point[CHEST], lean * .52f,
                -counter * .105f * motion.strength, motion.localX * motion.strength * .055f));
        role[HEAD] = new Matrix4f(role[HIPS]).mul(vanilla[1]);
        solveLeg(role, point, LEFT_LEG, leftFoot.ankle(), leftFoot.toe());
        solveLeg(role, point, LEFT_LEG + 3, rightFoot.ankle(), rightFoot.toe());

        for (int side = 0; side < 2; side++) {
            int arm = LEFT_ARM + side * 3;
            float sign = side == 0 ? 1 : -1;
            float step = phase + side * .5f;
            float swingArm = (float) Math.cos(step * TAU) * motion.strength * (.29f + .48f * motion.run)
                    * (.40f + .60f * Math.abs(motion.localZ));
            float flare = .085f + .12f * motion.air + .16f * Math.abs(motion.localX) * motion.strength;
            float pitch = swingArm * (1 - motion.air) - .16f * motion.air * motion.lift;
            var item = side == (player.getMainArm() == net.minecraft.world.entity.HumanoidArm.LEFT ? 0 : 1)
                    ? player.getMainHandItem() : player.getOffhandItem();
            if (!item.isEmpty()) {
                role[arm] = role[arm + 1] = role[arm + 2] = vanilla[2 + side];
                continue;
            }
            role[arm] = new Matrix4f(role[CHEST]).mul(turn(point[arm], pitch, 0, sign * ((float) Math.PI / 2 - flare)));
            if (rig.imported()) role[arm].mul(atPivot(point[arm], rig.armToHorizontal(side)));
            role[arm + 1] = new Matrix4f(role[arm]).mul(turn(point[arm + 1], 0,
                    sign * (.220f + Math.max(0, .56f * motion.run * motion.strength - .20f * pitch) + .22f * motion.air), 0));
            role[arm + 2] = role[arm + 1];
        }

        var matrices = java.util.Arrays.copyOf(vanilla, vanilla.length + rig.role().length);
        for (int i = 0; i < rig.role().length; i++) matrices[vanilla.length + i] = role[rig.role()[i]];
        return matrices;
    }

    private static void update(Motion motion, Rig rig, AbstractClientPlayer player) {
        int tick = player.tickCount;
        boolean reset = motion.rig != rig || motion.tick < 0 || tick < motion.tick || tick - motion.tick > 5;
        int elapsed = reset ? 1 : tick - motion.tick;
        if (elapsed == 0) return;
        double x = player.getX();
        double z = player.getZ();
        double dx = reset ? 0 : x - motion.x;
        double dz = reset ? 0 : z - motion.z;
        double distance = Math.hypot(dx, dz);
        float smoothing = 1 - (float) Math.exp(-elapsed * .31f);
        boolean flying = player.getAbilities().flying;
        boolean grounded = player.onGround() && !flying;
        if (reset) {
            motion.rig = rig;
            motion.phase = 0;
            motion.strength = 0;
            motion.run = 0;
            motion.air = grounded ? 0 : 1;
            motion.landing = 0;
            motion.grounded = grounded;
        }
        float speed = distance > 1 ? 0 : (float) (distance * 20 / elapsed);
        motion.strength = blend(motion.strength, Math.clamp(speed / (player.isCrouching() ? .94f : 2.15f), 0, 1), smoothing);
        motion.run = blend(motion.run, player.isSprinting() && speed > .3f ? 1 : 0, smoothing);
        if (speed > .32f && distance > 0) {
            double yaw = Math.toRadians(player.yBodyRot);
            motion.localX = blend(motion.localX, (float) ((dx * Math.cos(yaw) + dz * Math.sin(yaw)) / distance), smoothing);
            motion.localZ = blend(motion.localZ, (float) ((dx * Math.sin(yaw) - dz * Math.cos(yaw)) / distance), smoothing);
        }
        float side = Math.abs(motion.localX);
        motion.stride = rig.legLength() * (.59f + .39f * motion.run) * (1 - .32f * side);
        motion.phaseAdvance = 0;
        if (grounded && distance < .75f) {
            // Keep the stride readable at Minecraft speeds. The reference Desktop
            // cycles were approximately 1.00 s walking, .73 s running and .80 s strafing.
            float cadence = blend(blend(1, 1.36f, motion.run), 1.25f, Math.min(1, side));
            cadence *= Math.clamp(.674f / rig.legLength(), .92f, 1.08f);
            float distancePhase = (float) distance / (motion.stride * RENDER_SCALE / STANCE);
            motion.phaseAdvance = Math.min(distancePhase, cadence * elapsed / 20f);
            motion.phase = (motion.phase + motion.phaseAdvance) % 1;
        }
        motion.air = blend(motion.air, grounded ? 0 : 1, smoothing);
        motion.lift = blend(motion.lift,
                flying ? (float) Math.sin(tick * .09f) * .42f : Math.clamp((float) player.getDeltaMovement().y * 4, -1, 1), smoothing);
        motion.landing = grounded && !motion.grounded ? 1 : motion.landing * (float) Math.exp(-elapsed * .20f);
        motion.grounded = grounded;
        motion.tick = tick;
        motion.x = x;
        motion.z = z;
    }

    private static Foot footTarget(Rig rig, Motion motion, float phase, int side) {
        float sign = side == 0 ? 1 : -1;
        float step = (phase + side * .5f) % 1;
        float swing = Math.max(0, (step - STANCE) / (1 - STANCE));
        float plant = step < STANCE ? .5f - step / STANCE : smooth(swing) - .5f;
        float travel = plant * motion.stride * motion.strength * (1 - motion.air);
        var ankle = new Vector3f(rig.point()[LEFT_LEG + side * 3 + 2]);
        ankle.x = sign * Math.max(.026f, sign * (ankle.x + motion.localX * travel));
        ankle.z += motion.localZ * travel;
        float swingHeight = (float) Math.sin(Math.PI * swing);
        ankle.y -= rig.legLength() * (.098f + motion.run * .10f) * swingHeight
                * motion.strength * (1 - motion.air);
        ankle.y -= rig.legLength() * motion.air * (.13f + sign * .06f * motion.lift);
        ankle.z += motion.air * rig.legLength() * (.07f + sign * .15f * motion.lift);
        float toe = -.29f * swingHeight * motion.strength * (1 - motion.air) + .34f * motion.air;
        return new Foot(ankle, toe, step <= STANCE);
    }

    private static float plantDrop(Matrix4f hips, Vector3f[] rest, int leg, Foot foot) {
        if (!foot.planted()) return 0;
        var hip = hips.transformPosition(rest[leg], new Vector3f());
        float reach = rest[leg].distance(rest[leg + 1]) + rest[leg + 1].distance(rest[leg + 2]) - .006f;
        float dx = foot.ankle().x - hip.x, dz = foot.ankle().z - hip.z;
        float verticalReach = (float) Math.sqrt(Math.max(0, reach * reach - dx * dx - dz * dz));
        return Math.max(0, foot.ankle().y - hip.y - verticalReach);
    }

    private static void solveLeg(Matrix4f[] role, Vector3f[] rest, int leg, Vector3f ankle, float toe) {
        var hip = role[HIPS].transformPosition(rest[leg], new Vector3f());
        float thigh = rest[leg].distance(rest[leg + 1]);
        float calf = rest[leg + 1].distance(rest[leg + 2]);
        var direction = new Vector3f(ankle).sub(hip);
        float rawDistance = direction.length();
        if (rawDistance < .001f) direction.set(0, 1, 0);
        else direction.div(rawDistance);
        float distance = Math.clamp(rawDistance, Math.abs(thigh - calf) + .001f, thigh + calf - .001f);
        ankle.set(hip).fma(distance, direction);
        float along = (thigh * thigh - calf * calf + distance * distance) / (2 * distance);
        float bend = (float) Math.sqrt(Math.max(0, thigh * thigh - along * along));
        var forward = new Vector3f(0, 0, -1).fma(direction.z, direction).normalize();
        var knee = new Vector3f(hip).fma(along, direction).fma(bend, forward);
        role[leg] = aim(rest[leg], rest[leg + 1], hip, knee);
        role[leg + 1] = aim(rest[leg + 1], rest[leg + 2], knee, ankle);
        role[leg + 2] = new Matrix4f().translation(ankle).rotateX(toe).translate(new Vector3f(rest[leg + 2]).negate());
    }

    private static Matrix4f aim(Vector3f restStart, Vector3f restEnd, Vector3f start, Vector3f end) {
        var rotation = new Quaternionf().rotationTo(new Vector3f(restEnd).sub(restStart), new Vector3f(end).sub(start));
        return new Matrix4f().translation(start).rotate(rotation).translate(new Vector3f(restStart).negate());
    }

    private static Matrix4f atPivot(Vector3f point, Quaternionf rotation) {
        return new Matrix4f().translation(point).rotate(rotation).translate(new Vector3f(point).negate());
    }

    private static Matrix4f turn(Vector3f point, float pitch, float yaw, float roll) {
        return new Matrix4f().translation(point).rotateXYZ(pitch, yaw, roll).translate(new Vector3f(point).negate());
    }

    private static float blend(float from, float to, float t) { return from + (to - from) * t; }
    private static float smooth(float t) { return t * t * (3 - 2 * t); }
}






