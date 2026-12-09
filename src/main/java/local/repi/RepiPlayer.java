package local.repi;

import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;

import java.io.IOException;
import java.nio.file.Files;
import java.util.Set;
import java.util.stream.Collectors;

@Mod(value = "repiplayer", dist = Dist.CLIENT)
public final class RepiPlayer {
    private static final Set<String> OWNERS = readOwners();
    private static final RepiMesh REPI = RepiMesh.load("repi");
    private static final RepiMesh EKU = RepiMesh.load("eku");
    private static String selectedId = selectedAvatar();
    static RepiMesh MESH = selectedId.equals("eku") && EKU != null ? EKU : REPI;
    private static AvatarPackage.Loaded imported;
    private static boolean restoreSelection = true;
    private static final net.minecraft.client.KeyMapping LIBRARY = new net.minecraft.client.KeyMapping(
            "key.repiplayer.library", org.lwjgl.glfw.GLFW.GLFW_KEY_F8, "key.categories.repiplayer");
    private static final net.minecraft.client.KeyMapping AVATAR = new net.minecraft.client.KeyMapping(
            "key.repiplayer.avatar", org.lwjgl.glfw.GLFW.GLFW_KEY_J, "key.categories.repiplayer");

    private static final net.minecraft.client.KeyMapping WHEEL = new net.minecraft.client.KeyMapping(
            "key.repiplayer.wheel", org.lwjgl.glfw.GLFW.GLFW_KEY_Y, "key.categories.repiplayer");
    private static final net.minecraft.client.KeyMapping MIRROR = new net.minecraft.client.KeyMapping(
            "key.repiplayer.mirror", org.lwjgl.glfw.GLFW.GLFW_KEY_M, "key.categories.repiplayer");
    private static final net.minecraft.client.KeyMapping MOTION = new net.minecraft.client.KeyMapping(
            "key.repiplayer.motion", org.lwjgl.glfw.GLFW.GLFW_KEY_K, "key.categories.repiplayer");
    static int wardrobe = 31;
    static int expression;

    public RepiPlayer(IEventBus bus) {
        bus.addListener(this::addLayers);
        bus.addListener(AvatarSizeNetwork::register);
        bus.addListener(RepiMaterial::register);
        bus.addListener((net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent event) -> { event.register(WHEEL); event.register(MIRROR); event.register(MOTION); event.register(AVATAR); event.register(LIBRARY); });
        var events = net.neoforged.neoforge.common.NeoForge.EVENT_BUS;
        events.addListener(RepiFrame::draw);
        events.addListener(this::tick);
        events.addListener(this::renderArm);
        events.addListener(RepiFaceMirror::draw);
    }

    public static void beginWorld() {
        RepiFrame.beginWorld();
    }

    private void tick(net.neoforged.neoforge.client.event.ClientTickEvent.Post event) {
        var game = Minecraft.getInstance();
        if (restoreSelection) {
            restoreSelection = false;
            if (!selectedId.equals("repi") && !selectedId.equals("eku")) {
                try {
                    selectAvatar(selectedId);
                } catch (IOException error) {
                    LogUtils.getLogger().warn("Could not restore local avatar {}", selectedId, error);
                    selectedId = "repi";
                }
            }
        }
        if (LIBRARY.consumeClick() && game.screen == null) game.setScreen(new AvatarLibraryScreen());
        if (AVATAR.consumeClick() && game.player != null && replaces(game.player) && game.screen == null) {
            switchAvatar();
        }
        if (game.level != null && MESH != null && MESH.gait != null) {
            for (var player : game.level.players()) {
                if (replaces(player)) AvatarGait.tick(MESH.gait, player);
            }
        }
        if (MOTION.consumeClick() && usingRepi() && game.player != null && replaces(game.player) && game.screen == null) {
            if (!RepiClipPlayer.togglePreview(game.player)) {
                game.player.displayClientMessage(net.minecraft.network.chat.Component.translatable("message.repiplayer.no_preview"), true);
            }
        }
        if (MIRROR.consumeClick() && game.player != null && replaces(game.player) && game.screen == null) {
            RepiMenuData.INSTANCE.toggleFaceMirror();
        }
        AvatarHeight.tick();
        if (WHEEL.consumeClick() && game.player != null && replaces(game.player) && game.screen == null) {
            game.setScreen(usingRepi() ? new RepiWheel() : new AvatarHeightScreen(null));
        }
    }

    private void renderArm(net.neoforged.neoforge.client.event.RenderArmEvent event) {
        if (usesAvatarHands(event.getPlayer())) {
            event.setCanceled(true);
        }
    }

    public static void firstPersonArm(AbstractClientPlayer player, com.mojang.blaze3d.vertex.PoseStack pose,
                                      net.minecraft.world.entity.HumanoidArm arm, int packedLight) {
        RepiFrame.hand(pose.last().pose(), arm, wardrobe(player), packedLight, player);
    }

    public static void anchor(net.minecraft.client.model.PlayerModel<?> model, net.minecraft.world.entity.HumanoidArm arm,
                              com.mojang.blaze3d.vertex.PoseStack pose) {
        fitAvatar(pose);
        MESH.itemAnchor(model, arm, pose);
    }

    static int wardrobe(AbstractClientPlayer player) {
        return player == Minecraft.getInstance().player ? wardrobe : 31;
    }

    static int expression(AbstractClientPlayer player) {
        if (player == Minecraft.getInstance().player && expression != 0) return expression;
        if (player.tickCount % 87 < 2 && RepiMenuData.INSTANCE.blinking()) return 15;
        return 0;
    }

    private void addLayers(EntityRenderersEvent.AddLayers event) {
        for (var skin : event.getSkins()) {
            if (event.getSkin(skin) instanceof PlayerRenderer renderer) {
                renderer.addLayer(new RepiLayer(renderer));
            }
        }
    }

    public static boolean replaces(AbstractClientPlayer player) {
        if (MESH == null) {
            return false;
        }
        if (!OWNERS.isEmpty()) {
            return OWNERS.contains(player.getUUID().toString())
                    || OWNERS.contains(player.getGameProfile().getName());
        }
        return player == Minecraft.getInstance().player || player.getUUID().equals(Minecraft.getInstance().getUser().getProfileId());
    }

    static boolean usingRepi() { return MESH != null && MESH == REPI; }

    public static boolean usesAvatarHands(AbstractClientPlayer player) {
        return replaces(player) && MESH.supportsHands();
    }

    public static float avatarEyeHeight() { return MESH == null ? 1.62f : MESH.eyeHeight; }

    public static float avatarViewOffset() { return MESH == null ? 0 : MESH.viewOffset * visualScale(); }

    static float visualScale() { return Math.clamp(1.62f / avatarEyeHeight(), .12f, 8); }

    static void fitAvatar(com.mojang.blaze3d.vertex.PoseStack pose) {
        float scale = visualScale();
        pose.translate(0, 1.501f, 0);
        pose.scale(scale, scale, scale);
        pose.translate(0, -1.501f, 0);
    }

    private static java.nio.file.Path avatarFile() {
        return FMLPaths.CONFIGDIR.get().resolve("repiplayer-avatar.txt");
    }

    private static String selectedAvatar() {
        try {
            var path = avatarFile();
            return Files.isRegularFile(path) ? Files.readString(path).strip() : "repi";
        } catch (IOException error) {
            LogUtils.getLogger().warn("Could not read avatar selection", error);
            return "repi";
        }
    }

    static java.util.List<String> availableAvatars() throws IOException {
        var ids = new java.util.ArrayList<String>();
        if (REPI != null) ids.add("repi");
        if (EKU != null) ids.add("eku");
        ids.addAll(AvatarPackage.ids());
        return ids;
    }

    static net.minecraft.network.chat.Component avatarLabel(String id) {
        if (id.equals("repi") || id.equals("eku")) {
            return net.minecraft.network.chat.Component.translatable("avatar.repiplayer." + id);
        }
        return net.minecraft.network.chat.Component.literal(imported != null && id.equals(imported.id())
                ? imported.name() : AvatarPackage.label(id));
    }

    static void switchAvatar() {
        try {
            var ids = availableAvatars();
            int start = ids.indexOf(selectedId);
            for (int offset = 1; offset <= ids.size(); offset++) {
                String id = ids.get((start + offset) % ids.size());
                try {
                    if (id.equals(selectedId)) return;
                    selectAvatar(id);
                    return;
                } catch (IOException error) {
                    LogUtils.getLogger().warn("Skipping unreadable avatar {}", id, error);
                }
            }
        } catch (IOException error) {
            LogUtils.getLogger().warn("Could not list local avatars", error);
        }
    }

    static void selectAvatar(String id) throws IOException {
        if (id.equals("repi") || id.equals("eku")) {
            RepiMesh mesh = id.equals("repi") ? REPI : EKU;
            if (mesh == null) throw new IOException("Built-in avatar could not be loaded");
            applySelection(id, mesh, null);
        } else {
            activateImported(AvatarPackage.read(id));
        }
    }

    static void activateImported(AvatarPackage.Loaded avatar) {
        applySelection(avatar.id(), avatar.mesh(), avatar);
    }

    private static void applySelection(String id, RepiMesh mesh, AvatarPackage.Loaded avatar) {
        var previous = imported;
        imported = avatar;
        MESH = mesh;
        selectedId = id;
        if (previous != null && previous != avatar) previous.close();
        RepiClipPlayer.clearPreview();
        try {
            Files.writeString(avatarFile(), id + "\n");
        } catch (IOException error) {
            LogUtils.getLogger().warn("Could not save avatar selection", error);
        }
        var player = Minecraft.getInstance().player;
        if (player != null) player.displayClientMessage(net.minecraft.network.chat.Component.translatable(
                "message.repiplayer.selected", avatarLabel(id)), true);
        LogUtils.getLogger().info("Avatar selection: {}", id);
    }

    private static Set<String> readOwners() {
        var path = FMLPaths.CONFIGDIR.get().resolve("repiplayer-owners.txt");
        if (Files.notExists(path)) {
            return Set.of();
        }
        try (var lines = Files.lines(path)) {
            return lines.map(String::strip)
                    .filter(line -> !line.isEmpty() && !line.startsWith("#"))
                    .collect(Collectors.toUnmodifiableSet());
        } catch (IOException error) {
            LogUtils.getLogger().warn("Could not read Repi player list", error);
            return Set.of();
        }
    }
}












