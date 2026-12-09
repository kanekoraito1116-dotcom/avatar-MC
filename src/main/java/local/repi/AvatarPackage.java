package local.repi;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.fml.loading.FMLPaths;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipFile;

final class AvatarPackage {
    private static final long LIMIT = 144L * 1024 * 1024;
    private static int textureSerial;

    static String label(String id) {
        if (!validId(id)) return id;
        Path file = folder().resolve(id + ".mcavatar");
        try {
            if (Files.size(file) > LIMIT) return id;
            try (var zip = new ZipFile(file.toFile(), StandardCharsets.UTF_8)) { return name(zip); }
        } catch (IOException | IllegalArgumentException error) {
            return id;
        }
    }

    private static String name(ZipFile zip) throws IOException {
        try (var input = entry(zip, "name.txt", 512)) {
            String name = new String(input.readAllBytes(), StandardCharsets.UTF_8).strip();
            if (name.isEmpty() || name.length() > 100 || name.codePoints().anyMatch(Character::isISOControl)) {
                throw new IOException("Invalid avatar name");
            }
            return name;
        }
    }

    record Loaded(String id, String name, RepiMesh mesh, List<ResourceLocation> textures) {
        void close() {
            var manager = Minecraft.getInstance().getTextureManager();
            textures.forEach(manager::release);
        }
    }

    static Path folder() {
        return FMLPaths.CONFIGDIR.get().resolve("repiplayer-avatars");
    }

    static List<String> ids() throws IOException {
        Files.createDirectories(folder());
        try (var files = Files.list(folder())) {
            return files.filter(Files::isRegularFile).map(path -> path.getFileName().toString())
                    .filter(name -> name.endsWith(".mcavatar"))
                    .map(name -> name.substring(0, name.length() - ".mcavatar".length()))
                    .filter(AvatarPackage::validId).sorted().limit(256).toList();
        }
    }

    static Loaded read(String id) throws IOException {
        if (!validId(id)) throw new IOException("Invalid avatar file name");
        return read(id, folder().resolve(id + ".mcavatar"));
    }

    static Loaded importFile(Path source) throws IOException {
        String name = source.getFileName().toString();
        if (!name.toLowerCase(Locale.ROOT).endsWith(".mcavatar")) throw new IOException("Choose a .mcavatar file");
        String id = name.substring(0, name.length() - ".mcavatar".length()).toLowerCase(Locale.ROOT);
        if (!validId(id)) id = "avatar-" + java.util.UUID.randomUUID().toString().substring(0, 12);
        Files.createDirectories(folder());
        Path target = folder().resolve(id + ".mcavatar");
        if (Files.exists(target) && Files.isSameFile(source, target)) return read(id);
        if (!Files.isRegularFile(source) || Files.size(source) > LIMIT) throw new IOException("Avatar file is too large");
        Path staged = Files.createTempFile(folder(), "avatar-", ".tmp");
        Loaded loaded = null;
        try {
            Files.copy(source, staged, StandardCopyOption.REPLACE_EXISTING);
            loaded = read(id, staged);
            Files.move(staged, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            Loaded result = loaded;
            loaded = null;
            return result;
        } finally {
            if (loaded != null) loaded.close();
            Files.deleteIfExists(staged);
        }
    }

    private static boolean validId(String id) {
        return id.matches("[a-z0-9][a-z0-9_-]{0,63}") && !id.equals("repi") && !id.equals("eku");
    }

    private static Loaded read(String id, Path path) throws IOException {
        if (!Files.isRegularFile(path) || Files.size(path) > LIMIT) throw new IOException("Avatar file is too large");
        var registered = new ArrayList<ResourceLocation>();
        try (var zip = new ZipFile(path.toFile(), StandardCharsets.UTF_8)) {
            validateZip(zip);
            int count;
            float height, forward;
            try (var meta = new DataInputStream(entry(zip, "avatar.bin", 16))) {
                if (meta.readInt() != 0x4D434131) throw new IOException("Unsupported avatar package version");
                count = meta.readInt();
                height = meta.readFloat();
                forward = meta.readFloat();
                if (count < 1 || count > 64 || !Float.isFinite(height) || height < .10f || height > 16
                        || !Float.isFinite(forward) || Math.abs(forward) > 4 || meta.read() != -1) {
                    throw new IOException("Invalid avatar package metadata");
                }
            }
            String name = name(zip);
            AvatarGait.Rig rig = null;
            if (zip.getEntry("gait-rig.bin") != null) {
                try (var input = entry(zip, "gait-rig.bin", 8192)) {
                    rig = AvatarGait.Rig.read(input, true);
                }
            }
            var textures = new ResourceLocation[count];
            int serial = ++textureSerial;
            for (int i = 0; i < textures.length; i++) {
                textures[i] = ResourceLocation.fromNamespaceAndPath("repiplayer", "local/" + serial + "/" + i);
            }
            RepiMesh mesh;
            try (var model = entry(zip, "mesh.bin", 42L * 1024 * 1024);
                 var weights = rig == null ? null : entry(zip, "weights.bin", 24L * 1024 * 1024)) {
                mesh = RepiMesh.read(model, weights, textures, rig, true, false);
            }
            long pixels = 0;
            var manager = Minecraft.getInstance().getTextureManager();
            for (int i = 0; i < textures.length; i++) {
                byte[] png;
                try (var input = entry(zip, "textures/" + i + ".png", 68L * 1024 * 1024)) {
                    png = input.readAllBytes();
                }
                pixels += pngPixels(png);
                if (pixels > 32L * 1024 * 1024) throw new IOException("Total texture dimensions are too large");
                var texture = new DynamicTexture(NativeImage.read(new java.io.ByteArrayInputStream(png)));
                try {
                    manager.register(textures[i], texture);
                    registered.add(textures[i]);
                } catch (RuntimeException error) {
                    texture.close();
                    throw error;
                }
            }
            mesh.eyeHeight = height;
            mesh.viewOffset = forward;
            com.mojang.logging.LogUtils.getLogger().info("Imported avatar {} ({}), {} textures",
                    id, rig == null ? "Generic" : "Humanoid", count);
            return new Loaded(id, name, mesh, List.copyOf(registered));
        } catch (IOException | RuntimeException error) {
            var manager = Minecraft.getInstance().getTextureManager();
            registered.forEach(manager::release);
            if (error instanceof IOException io) throw io;
            throw new IOException("Avatar package could not be read", error);
        }
    }

    private static long pngPixels(byte[] data) throws IOException {
        if (data.length < 33) throw new IOException("Incomplete PNG texture");
        var header = ByteBuffer.wrap(data);
        if (header.getLong() != 0x89504E470D0A1A0AL || header.getInt() != 13 || header.getInt() != 0x49484452) {
            throw new IOException("Avatar textures must be PNG");
        }
        int w = header.getInt(), h = header.getInt();
        if (w < 1 || h < 1 || w > 4096 || h > 4096) throw new IOException("Avatar textures must be at most 4096×4096");
        return (long) w * h;
    }

    private static InputStream entry(ZipFile zip, String name, long limit) throws IOException {
        var entry = zip.getEntry(name);
        if (entry == null || entry.isDirectory() || entry.getSize() < 1 || entry.getSize() > limit) {
            throw new IOException("Missing or oversized package entry: " + name);
        }
        return new java.io.FilterInputStream(zip.getInputStream(entry)) {
            private long left = entry.getSize();
            @Override public int read() throws IOException {
                int value = super.read();
                if (value != -1 && --left < 0) throw new IOException("Oversized package entry: " + name);
                return value;
            }
            @Override public int read(byte[] bytes, int offset, int length) throws IOException {
                int count = super.read(bytes, offset, (int) Math.min(length, left + 1));
                if (count > 0 && (left -= count) < 0) throw new IOException("Oversized package entry: " + name);
                return count;
            }
        };
    }

    private static void validateZip(ZipFile zip) throws IOException {
        if (zip.size() > 72) throw new IOException("Too many package entries");
        long total = 0;
        var names = new HashSet<String>();
        for (var entries = zip.entries(); entries.hasMoreElements();) {
            var item = entries.nextElement();
            if (!names.add(item.getName()) || item.getSize() < 0 || item.getSize() > LIMIT
                    || (total += item.getSize()) > LIMIT) {
                throw new IOException("Invalid avatar package directory");
            }
        }
    }
}


