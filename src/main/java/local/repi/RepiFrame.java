package local.repi;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.HumanoidArm;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;

import java.lang.reflect.Method;
import java.util.ArrayList;

final class RepiFrame {
    private record Avatar(Matrix4f pose, Matrix4f[] bones, RepiMesh mesh, int hidden, int wardrobe,
                          int expression, AvatarLighting.Volume light) {}
    private record Arm(Matrix4f pose, Matrix4f projection, RepiMesh mesh, HumanoidArm side,
                       float scale, int wardrobe, AvatarLighting.Color light) {}
    private static final Method IRIS_SHADOW = irisMethod("isRenderingShadowPass");
    private static final Method IRIS_ENABLED = irisMethod("isShaderPackInUse");
    private static final ArrayList<Arm> arms = new ArrayList<>();
    private static final ArrayList<Avatar> avatars = new ArrayList<>();
    static final MultiBufferSource.BufferSource BUFFERS = MultiBufferSource.immediate(new ByteBufferBuilder(256 * 1024));
    // The first-person body uses the regular player transforms. Only our queued mesh is drawn.
    private static final VertexConsumer NO_VERTICES = new VertexConsumer() {
        @Override public VertexConsumer addVertex(float x, float y, float z) { return this; }
        @Override public VertexConsumer setColor(int r, int g, int b, int a) { return this; }
        @Override public VertexConsumer setUv(float u, float v) { return this; }
        @Override public VertexConsumer setUv1(int u, int v) { return this; }
        @Override public VertexConsumer setUv2(int u, int v) { return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) { return this; }
    };
    private static boolean collecting;
    private static int hiddenSelf;

    private static Method irisMethod(String name) {
        try {
            return Class.forName("net.irisshaders.iris.api.v0.IrisApi").getMethod(name);
        } catch (ReflectiveOperationException ignored) {
            return null;
        }
    }

    private static boolean callIris(Method method) {
        if (method == null) return false;
        try {
            return (boolean) method.invoke(method.getDeclaringClass().getMethod("getInstance").invoke(null));
        } catch (ReflectiveOperationException error) {
            return false;
        }
    }

    static boolean shadowPass() { return callIris(IRIS_SHADOW); }

    static void beginWorld() {
        avatars.clear();
        arms.clear();
        collecting = true;
        hiddenSelf = 0;
    }

    static void queue(Matrix4f pose, Matrix4f[] bones, AbstractClientPlayer player, int packedLight) {
        var transform = collecting ? new Matrix4f(RenderSystem.getModelViewMatrix()).mul(pose) : pose;
        var avatar = new Avatar(transform, bones, RepiPlayer.MESH, hiddenSelf, RepiPlayer.wardrobe(player),
                RepiPlayer.expression(player), AvatarLighting.volume(player, packedLight, collecting, callIris(IRIS_ENABLED)));
        if (collecting) avatars.add(avatar);
        else drawAvatar(avatar);
    }

    static void hand(Matrix4f pose, HumanoidArm side, int wardrobe, int packedLight, AbstractClientPlayer player) {
        boolean shader = callIris(IRIS_ENABLED);
        var light = AvatarLighting.sample(player, packedLight, true, shader);
        float scale = Math.clamp(RepiPlayer.visualScale() * player.getScale(), .25f, 4);
        if (shader) {
            arms.add(new Arm(new Matrix4f(RenderSystem.getModelViewMatrix()).mul(pose),
                    new Matrix4f(RenderSystem.getProjectionMatrix()), RepiPlayer.MESH, side, scale, wardrobe, light));
        } else {
            RepiPlayer.MESH.renderArm(pose, BUFFERS, side, scale, wardrobe, light);
            BUFFERS.endBatch();
        }
    }

    private static void queueSelf(RenderLevelStageEvent event) {
        var game = Minecraft.getInstance();
        var player = game.player;
        var camera = event.getCamera();
        if (player == null || camera.getEntity() != player || !game.options.getCameraType().isFirstPerson()
                || camera.getXRot() < 8 || player.isInvisible() || player.isSpectator() || player.isSleeping()
                || !RepiPlayer.usesAvatarHands(player) || RepiPlayer.MESH.gait == null) return;
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(true);
        var at = camera.getPosition();
        var pose = event.getPoseStack();
        var dispatcher = game.getEntityRenderDispatcher();
        int off = player.getMainArm().getOpposite() == HumanoidArm.LEFT ? RepiMesh.HIDE_LEFT_ARM : RepiMesh.HIDE_RIGHT_ARM;
        int main = player.getMainArm() == HumanoidArm.LEFT ? RepiMesh.HIDE_LEFT_ARM : RepiMesh.HIDE_RIGHT_ARM;
        hiddenSelf = RepiMesh.HIDE_HEAD | (player.getMainHandItem().isEmpty() ? 0 : main)
                | (player.getOffhandItem().isEmpty() ? 0 : off);
        pose.pushPose();
        try {
            dispatcher.render(player, Mth.lerp(partial, player.xOld, player.getX()) - at.x,
                    Mth.lerp(partial, player.yOld, player.getY()) - at.y,
                    Mth.lerp(partial, player.zOld, player.getZ()) - at.z,
                    Mth.rotLerp(partial, player.yRotO, player.getYRot()), partial,
                    pose, type -> NO_VERTICES, dispatcher.getPackedLightCoords(player, partial));
        } finally {
            pose.popPose();
            hiddenSelf = 0;
        }
    }

    private static void drawHands() {
        if (arms.isEmpty()) return;
        var projection = new Matrix4f(RenderSystem.getProjectionMatrix());
        var sorting = RenderSystem.getVertexSorting();
        var modelView = RenderSystem.getModelViewStack();
        modelView.pushMatrix().identity();
        RenderSystem.applyModelViewMatrix();
        try {
            for (Arm arm : arms) {
                RenderSystem.setProjectionMatrix(arm.projection(), sorting);
                arm.mesh().renderArm(arm.pose(), BUFFERS, arm.side(), arm.scale(), arm.wardrobe(), arm.light());
                BUFFERS.endBatch();
            }
        } finally {
            arms.clear();
            modelView.popMatrix();
            RenderSystem.applyModelViewMatrix();
            RenderSystem.setProjectionMatrix(projection, sorting);
        }
    }

    private static void drawAvatar(Avatar avatar) {
        avatar.mesh().draw(avatar.pose(), BUFFERS, avatar.bones(), avatar.hidden(),
                avatar.wardrobe(), avatar.expression(), avatar.light());
        BUFFERS.endBatch();
    }

    static void draw(RenderLevelStageEvent event) {
        if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_ENTITIES) {
            if (collecting && !shadowPass()) queueSelf(event);
            return;
        }
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_LEVEL || shadowPass()) return;
        AvatarLighting.sampleShaderSky(event.getCamera(), callIris(IRIS_ENABLED));
        collecting = false;
        var previous = new Matrix4f(RenderSystem.getProjectionMatrix());
        var sorting = RenderSystem.getVertexSorting();
        var modelView = RenderSystem.getModelViewStack();
        RenderSystem.setProjectionMatrix(event.getProjectionMatrix(), sorting);
        modelView.pushMatrix().identity();
        RenderSystem.applyModelViewMatrix();
        RenderSystem.depthMask(true);
        RenderSystem.colorMask(true, true, true, true);
        try {
            avatars.forEach(RepiFrame::drawAvatar);
        } finally {
            avatars.clear();
            modelView.popMatrix();
            RenderSystem.applyModelViewMatrix();
            RenderSystem.setProjectionMatrix(previous, sorting);
        }
        drawHands();
    }
}

