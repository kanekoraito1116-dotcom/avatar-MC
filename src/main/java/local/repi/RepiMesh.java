package local.repi;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.logging.LogUtils;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.HumanoidArm;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;

final class RepiMesh {
    private static final int JOINTS = 6;
    static final int HIDE_HEAD = 1, HIDE_LEFT_ARM = 2, HIDE_RIGHT_ARM = 4;
    private static final int STRIDE = 6 + JOINTS;
    private final Vector3f[] pivots = new Vector3f[JOINTS];
    private final Vector3f[] hands = new Vector3f[2];
    private Section[] sections;
    private record Skin(int[] starts, char[] joints, float[] weights) {}
    private float height;
    AvatarGait.Rig gait;
    boolean imported;
    float eyeHeight;
    float viewOffset;

    private record Section(RenderType material, RenderType shadow, int toggle, float[] vertices, byte[] arm, boolean[] head, float[][] faces, Skin skin) {}

    static RepiMesh load(String avatar) {
        String prefix = avatar.equals("repi") ? "" : avatar + "-";
        String folder = "/assets/repiplayer/";
        try (var model = RepiMesh.class.getResourceAsStream(folder + avatar + ".bin");
             var skin = RepiMesh.class.getResourceAsStream(folder + prefix + "motion-weights.bin")) {
            if (model == null) return null;
            var textures = new ResourceLocation[5];
            for (int i = 0; i < textures.length; i++) {
                textures[i] = ResourceLocation.fromNamespaceAndPath("repiplayer", "textures/" + avatar + "_" + i + ".png");
            }
            boolean repi = avatar.equals("repi");
            var mesh = read(model, skin, textures, AvatarGait.Rig.load(prefix), false, repi);
            mesh.eyeHeight = repi ? 1.217292f : 1.1197615f;
            mesh.viewOffset = repi ? .06110571f : .059457615f;
            return mesh;
        } catch (IOException | RuntimeException error) {
            LogUtils.getLogger().error("Could not read built-in avatar {}", avatar, error);
            return null;
        }
    }

    static RepiMesh read(java.io.InputStream model, java.io.InputStream weights, ResourceLocation[] textures,
                         AvatarGait.Rig rig, boolean imported, boolean repi) throws IOException {
        var input = new DataInputStream(new BufferedInputStream(model));
        var skin = weights == null ? null : new DataInputStream(new BufferedInputStream(weights));
        if (input.readInt() != 0x52504933) throw new IOException("Unsupported avatar mesh format");
        var mesh = new RepiMesh();
        mesh.gait = rig;
        mesh.imported = imported;
        for (int i = 0; i < JOINTS; i++) mesh.pivots[i] = point(input);
        for (int i = 0; i < 2; i++) mesh.hands[i] = point(input);
        mesh.height = finite(input, 64);
        if (mesh.height <= 0) throw new IOException("Invalid avatar height");
        var materials = new RenderType[textures.length];
        var shadows = new RenderType[textures.length];
        for (int i = 0; i < textures.length; i++) {
            materials[i] = RepiMaterial.texture(textures[i], repi && i == 2);
            shadows[i] = RenderType.entityCutoutNoCull(textures[i]);
        }
        int count = input.readInt();
        if (count < 1 || count > (imported ? 256 : 100)) throw new IOException("Invalid section count");
        mesh.sections = new Section[count];
        int total = 0;
        for (int i = 0; i < count; i++) {
            int materialIndex = input.readInt();
            int toggle = input.readInt();
            int triangles = input.readInt();
            boolean face = input.readInt() != 0;
            if (materialIndex < 0 || materialIndex >= textures.length || triangles < 0 || triangles > 250_000
                    || (total += triangles) > 250_000 || imported && (face || toggle != -1)) {
                throw new IOException("Invalid avatar mesh section");
            }
            var vertices = new float[triangles * 3 * STRIDE];
            var arm = new byte[triangles];
            for (int triangle = 0; triangle < triangles; triangle++) {
                arm[triangle] = input.readByte();
                if (arm[triangle] != -1 && arm[triangle] != 2 && arm[triangle] != 3) {
                    throw new IOException("Invalid first-person arm");
                }
                int start = triangle * STRIDE * 3;
                for (int j = start; j < start + STRIDE * 3; j++) vertices[j] = finite(input, 1024);
            }
            var faces = new float[face ? 15 : 0][];
            for (int preset = 0; preset < faces.length; preset++) {
                faces[preset] = new float[triangles * 9];
                for (int j = 0; j < faces[preset].length; j++) faces[preset][j] = finite(input, 1024);
            }
            int bones = rig == null ? -1 : JOINTS + rig.role().length;
            var skinWeights = skin == null ? null : loadSkin(skin, triangles * 3, bones, imported);
            mesh.sections[i] = new Section(materials[materialIndex], shadows[materialIndex], toggle, vertices,
                    arm, headTriangles(skinWeights, rig, triangles), faces, skinWeights);
        }
        if (imported && (total == 0 || input.read() != -1 || skin != null && skin.read() != -1)) {
            throw new IOException("Unexpected avatar mesh data");
        }
        return mesh;
    }

    private static boolean[] headTriangles(Skin skin, AvatarGait.Rig rig, int triangles) {
        if (skin == null || rig == null) return null;
        boolean[] head = new boolean[triangles];
        for (int triangle = 0; triangle < triangles; triangle++) {
            int vertices = 0;
            for (int v = triangle * 3; v < triangle * 3 + 3; v++) {
                float weight = 0;
                for (int j = skin.starts()[v]; j < skin.starts()[v + 1]; j++) {
                    int index = skin.joints()[j] - JOINTS;
                    if (index >= 0 && index < rig.role().length && rig.role()[index] == 2) weight += skin.weights()[j];
                }
                if (weight > .48f) vertices++;
            }
            head[triangle] = vertices >= 2;
        }
        return head;
    }

    private static Skin loadSkin(DataInputStream input, int vertices, int limit, boolean imported) throws IOException {
        int[] starts = new int[vertices + 1];
        char[] joints = new char[Math.max(16, vertices * 4)];
        float[] weights = new float[joints.length];
        int count = 0;
        for (int vertex = 0; vertex < vertices; vertex++) {
            starts[vertex] = count;
            int influences = input.readUnsignedByte();
            if (imported && (influences < 1 || influences > 4)) throw new IOException("Invalid skin influences");
            if (count + influences > joints.length) {
                joints = java.util.Arrays.copyOf(joints, joints.length * 2 + influences);
                weights = java.util.Arrays.copyOf(weights, joints.length);
            }
            for (int i = 0; i < influences; i++) {
                joints[count] = input.readChar();
                if (imported && (joints[count] < JOINTS || joints[count] >= limit)) throw new IOException("Invalid skin joint");
                weights[count++] = imported ? finite(input, 1) : input.readFloat();
            }
        }
        starts[vertices] = count;
        return new Skin(starts, joints, weights);
    }

    private static Vector3f point(DataInputStream input) throws IOException {
        return new Vector3f(finite(input, 64), finite(input, 64), finite(input, 64));
    }

    private static float finite(DataInputStream input, float max) throws IOException {
        float value = input.readFloat();
        if (!Float.isFinite(value) || Math.abs(value) > max) throw new IOException("Invalid numeric mesh data");
        return value;
    }

    boolean supportsHands() { return !imported || gait != null; }

    private org.joml.Quaternionf armAlignment(int joint) {
        var rotation = new org.joml.Quaternionf().rotationZ(armRest(joint));
        return imported && gait != null && (joint == 2 || joint == 3)
                ? rotation.mul(gait.armToHorizontal(joint - 2)) : rotation;
    }

    private static int armIndex(HumanoidArm arm) {
        return arm == HumanoidArm.LEFT ? 2 : 3;
    }

    private static float armRest(int joint) {
        return joint == 2 ? (float) Math.PI / 2 : joint == 3 ? -(float) Math.PI / 2 : 0;
    }

    Matrix4f[] transforms(PlayerModel<?> model, boolean ignoreCrouch) {
        ModelPart[] parts = {model.body, model.head, model.leftArm, model.rightArm, model.leftLeg, model.rightLeg};
        Matrix4f[] transforms = new Matrix4f[JOINTS];
        for (int joint = 0; joint < JOINTS; joint++) {
            transforms[joint] = imported && gait == null ? new Matrix4f() : transform(parts[joint], joint, ignoreCrouch);
        }
        return transforms;
    }

    private Matrix4f transform(ModelPart part, int joint, boolean ignoreCrouch) {
        var pivot = pivots[joint];
        var rest = part.getInitialPose();
        return new Matrix4f().translation(pivot.x + (part.x - rest.x) / 16,
                        pivot.y + (ignoreCrouch ? 0 : (part.y - rest.y) / 16),
                        pivot.z + (ignoreCrouch ? 0 : (part.z - rest.z) / 16))
                .rotateZYX(part.zRot, part.yRot, part.xRot)
                .rotate(armAlignment(joint))
                .translate(-pivot.x, -pivot.y, -pivot.z);
    }

    void itemAnchor(PlayerModel<?> model, HumanoidArm arm, PoseStack poses) {
        int index = armIndex(arm);
        var part = index == 2 ? model.leftArm : model.rightArm;
        var grip = gripPoint(index);
        transform(part, index, model.crouching).transformPosition(grip);
        poses.translate(grip.x, grip.y, grip.z);
        poses.mulPose(new org.joml.Quaternionf().rotationZYX(part.zRot, part.yRot, part.xRot));
        // ItemInHandLayer applies a translation of 10/16 down the vanilla arm.
        poses.translate(index == 2 ? -0.0625 : 0.0625, -0.625, 0.125);
    }

    private Vector3f elbow(int joint) {
        return imported && gait != null ? gait.point()[4 + (joint - 2) * 3]
                : new Vector3f(pivots[joint]).lerp(hands[joint - 2], .50f);
    }

    private Vector3f gripPoint(int joint) {
        var wrist = new Vector3f(hands[joint - 2]);
        if (imported && gait != null) {
            var direction = new Vector3f(wrist).sub(elbow(joint));
            float forearm = direction.length();
            if (forearm > .001f) wrist.fma(Math.clamp(forearm * .26f, .012f, .12f) / forearm, direction);
        } else wrist.x += joint == 2 ? .055f : -.055f;
        return wrist;
    }

    void renderArm(Matrix4f pose, MultiBufferSource buffers, HumanoidArm arm,
                   float scale, int wardrobe, AvatarLighting.Color light) {
        int joint = armIndex(arm);
        int side = joint == 2 ? 1 : -1;
        var wrist = gripPoint(joint);
        var elbow = elbow(joint);
        // Keep the wrist at the item grip while bending the sleeve back toward the body.
        var forearm = new Matrix4f().rotateX(.72f).rotateZ(-side * .37f).rotate(armAlignment(joint))
                .scale(scale).translate(-wrist.x, -wrist.y, -wrist.z);
        var upper = new Matrix4f(forearm).translate(elbow.x, elbow.y, elbow.z)
                .rotateY(side * .74f).rotateZ(-side * .19f).translate(-elbow.x, -elbow.y, -elbow.z);
        drawParts(pose, buffers, new Matrix4f[]{forearm, upper}, joint, 0, wardrobe, 0, AvatarLighting.Volume.uniform(light), null, 0);
    }

    void draw(Matrix4f pose, MultiBufferSource buffers, Matrix4f[] transforms, int hidden,
              int wardrobe, int expression, AvatarLighting.Volume light) {
        drawParts(pose, buffers, transforms, -1, hidden, wardrobe, expression, light, null, 0);
    }

    Matrix4f rotateJoint(int joint, float pitch, float yaw, float roll) {
        var p = pivots[joint];
        return new Matrix4f().translation(p.x, p.y, p.z)
                .rotateZYX(roll, yaw, pitch).translate(-p.x, -p.y, -p.z);
    }

    void castShadow(PoseStack.Pose pose, MultiBufferSource buffers, Matrix4f[] transforms,
                    int wardrobe, int expression, int light) {
        drawParts(pose.pose(), buffers, transforms, -1, 0, wardrobe, expression, AvatarLighting.Volume.uniform(AvatarLighting.Color.WHITE), pose, light);
    }

    private void drawParts(Matrix4f pose, MultiBufferSource buffers, Matrix4f[] transforms, int firstPerson,
                           int hidden, int wardrobe, int expression, AvatarLighting.Volume light, PoseStack.Pose shadowPose, int packedLight) {
        var position = new Vector3f();
        var temp = new Vector3f();
        var elbow = firstPerson >= 0 ? elbow(firstPerson) : null;
        var armDirection = firstPerson >= 0
                ? new Vector3f(hands[firstPerson - 2]).sub(pivots[firstPerson]).normalize() : null;
        for (Section section : sections) {
            if (section.toggle() >= 0 && (wardrobe & (1 << section.toggle())) == 0) {
                continue;
            }
            float[] data = section.vertices();
            float[] face = expression > 0 && section.faces().length >= expression
                    ? section.faces()[expression - 1] : null;
            var consumer = (com.mojang.blaze3d.vertex.VertexConsumer) null;
            for (int offset = 0; offset < data.length; offset += STRIDE) {
                int triangle = offset / (3 * STRIDE);
                int arm = section.arm()[triangle];
                if (firstPerson >= 0 && arm != firstPerson) continue;
                if ((hidden & HIDE_HEAD) != 0 && section.head() != null && section.head()[triangle]) continue;
                if (arm == 2 && (hidden & HIDE_LEFT_ARM) != 0 || arm == 3 && (hidden & HIDE_RIGHT_ARM) != 0) continue;
                if (consumer == null) {
                    consumer = buffers.getBuffer(shadowPose == null ? section.material() : section.shadow());
                }
                int index = 3 * (offset / STRIDE);
                float x = data[offset] + (face == null ? 0 : face[index]);
                float y = data[offset + 1] + (face == null ? 0 : face[index + 1]);
                float z = data[offset + 2] + (face == null ? 0 : face[index + 2]);
                if (firstPerson >= 0) {
                    float armPosition = (x - elbow.x) * armDirection.x + (y - elbow.y) * armDirection.y
                            + (z - elbow.z) * armDirection.z;
                    float blend = Math.clamp((.035f - armPosition) / .07f, 0f, 1f);
                    transforms[0].transformPosition(x, y, z, position);
                    transforms[1].transformPosition(x, y, z, temp);
                    position.lerp(temp, blend);
                } else {
                    position.zero();
                    var skin = section.skin();
                    int vertex = offset / STRIDE;
                    boolean fullRig = transforms.length > JOINTS && skin != null;
                    int begin = fullRig ? skin.starts()[vertex] : 0;
                    int end = fullRig ? skin.starts()[vertex + 1] : JOINTS;
                    if (begin == end) position.set(x, y, z);
                    for (int i = begin; i < end; i++) {
                        int joint = fullRig ? skin.joints()[i] : i;
                        float weight = fullRig ? skin.weights()[i] : data[offset + 6 + joint];
                        if (weight != 0) {
                            transforms[joint].transformPosition(x, y, z, temp);
                            position.fma(weight, temp);
                        }
                    }
                }
                if (shadowPose == null) {
                    float shade = 255 * data[offset + 5];
                    float t = firstPerson >= 0 ? 1 : Math.clamp((1.501f - position.y) * .9375f / height, 0, 1);
                    var lower = light.lower();
                    var upper = light.upper();
                    consumer.addVertex(pose, position.x, position.y, position.z)
                            .setUv(data[offset + 3], data[offset + 4])
                            .setColor(color(shade, lower.r(), upper.r(), t), color(shade, lower.g(), upper.g(), t),
                                    color(shade, lower.b(), upper.b(), t), section.faces().length > 0 ? 255 : 0);
                } else {
                    int copies = (offset / STRIDE) % 3 == 2 ? 2 : 1;
                    for (int i = 0; i < copies; i++) {
                        consumer.addVertex(pose, position.x, position.y, position.z)
                                .setColor(255, 255, 255, 255).setUv(data[offset + 3], data[offset + 4])
                                .setOverlay(net.minecraft.client.renderer.texture.OverlayTexture.NO_OVERLAY)
                                .setLight(packedLight).setNormal(shadowPose, 0, 1, 0);
                    }
                }
            }
        }
    }
    private static int color(float shade, float lower, float upper, float height) {
        return (int) Math.clamp(shade * (lower + (upper - lower) * height), 0, 255);
    }
}
