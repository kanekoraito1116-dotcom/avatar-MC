package local.repi;

import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

final class AvatarLibraryScreen extends Screen {
    private static final int ROWS = 6;
    private int page;
    private Component message = Component.empty();

    AvatarLibraryScreen() {
        super(Component.translatable("screen.repiplayer.library"));
    }

    @Override
    protected void init() {
        List<String> ids;
        try {
            ids = RepiPlayer.availableAvatars();
        } catch (IOException error) {
            ids = List.of("repi", "eku");
            failure(error);
        }
        int pages = Math.max(1, (ids.size() + ROWS - 1) / ROWS);
        page = Math.clamp(page, 0, pages - 1);
        int w = Math.min(280, width - 24);
        int left = (width - w) / 2;
        int top = Math.max(34, (height - 166) / 2);
        for (int row = 0; row < ROWS && page * ROWS + row < ids.size(); row++) {
            String id = ids.get(page * ROWS + row);
            Component name = RepiPlayer.avatarLabel(id);
            addRenderableWidget(Button.builder(name, button -> {
                try {
                    RepiPlayer.selectAvatar(id);
                    onClose();
                } catch (IOException error) {
                    failure(error);
                }
            }).bounds(left, top + row * 21, w, 20).build());
        }
        int half = (w - 8) / 2;
        addRenderableWidget(Button.builder(Component.literal("◀"), b -> turn(-1))
                .bounds(left, top + 128, half, 20).build()).active = page > 0;
        addRenderableWidget(Button.builder(Component.literal("▶"), b -> turn(1))
                .bounds(left + half + 8, top + 128, half, 20).build()).active = page + 1 < pages;
        addRenderableWidget(Button.builder(Component.translatable("screen.repiplayer.folder"), b -> openFolder())
                .bounds(left, top + 151, half, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("screen.repiplayer.refresh"), b -> rebuildWidgets())
                .bounds(left + half + 8, top + 151, half, 20).build());
    }

    private void turn(int delta) {
        page += delta;
        rebuildWidgets();
    }

    private void openFolder() {
        try {
            Files.createDirectories(AvatarPackage.folder());
            Util.getPlatform().openPath(AvatarPackage.folder());
        } catch (IOException error) {
            failure(error);
        }
    }

    @Override
    public void onFilesDrop(List<Path> paths) {
        if (paths.size() != 1) {
            message = Component.translatable("screen.repiplayer.drop");
            return;
        }
        try {
            RepiPlayer.activateImported(AvatarPackage.importFile(paths.getFirst()));
            onClose();
        } catch (IOException error) {
            failure(error);
        }
    }

    private void failure(IOException error) {
        message = Component.translatable("screen.repiplayer.import_error", error.getMessage());
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        graphics.fill(0, 0, width, height, 0xcb121922);
        super.render(graphics, mouseX, mouseY, partialTick);
        graphics.drawCenteredString(font, title, width / 2, 8, 0xffffff);
        graphics.drawCenteredString(font, Component.translatable("screen.repiplayer.drop"), width / 2, 21, 0xc9d3e2);
        if (!message.getString().isEmpty()) graphics.drawCenteredString(font, message, width / 2, height - 14, 0xff7777);
    }
}

