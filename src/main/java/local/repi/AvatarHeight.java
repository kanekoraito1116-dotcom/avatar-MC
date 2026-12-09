package local.repi;

import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.NetworkRegistry;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

final class AvatarHeight {
    private static final Path FILE = FMLPaths.CONFIGDIR.get().resolve("repiplayer-height.txt");
    private static float requested = load();
    private static LocalPlayer sentPlayer;
    private static float sent = Float.NaN;

    private static float load() {
        try {
            if (Files.isRegularFile(FILE)) {
                float value = Float.parseFloat(Files.readString(FILE).strip());
                if (Float.isFinite(value)) return Math.clamp(value, AvatarSizeNetwork.MIN, AvatarSizeNetwork.MAX);
            }
        } catch (IOException | NumberFormatException error) {
            LogUtils.getLogger().warn("Could not read avatar height", error);
        }
        return 1;
    }

    static boolean supported() {
        var connection = Minecraft.getInstance().getConnection();
        return connection != null && NetworkRegistry.hasChannel(connection, AvatarSizeNetwork.Resize.TYPE.id());
    }

    static float requested() { return requested; }

    static void apply(float scale) {
        requested = Math.clamp(scale, AvatarSizeNetwork.MIN, AvatarSizeNetwork.MAX);
        try {
            Files.writeString(FILE, Float.toString(requested) + "\n");
        } catch (IOException error) {
            LogUtils.getLogger().warn("Could not save avatar height", error);
        }
        sent = Float.NaN;
        tick();
    }

    static void tick() {
        var player = Minecraft.getInstance().player;
        if (player == null || !RepiPlayer.replaces(player) || !supported()) {
            sentPlayer = null;
            return;
        }
        if (sentPlayer != player || sent != requested) {
            sentPlayer = player;
            sent = requested;
            PacketDistributor.sendToServer(new AvatarSizeNetwork.Resize(requested));
        }
    }
}
