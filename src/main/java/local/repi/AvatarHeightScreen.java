package local.repi;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.Locale;

final class AvatarHeightScreen extends Screen {
    private final Screen previous;
    private float selected = AvatarHeight.requested();

    AvatarHeightScreen(Screen previous) {
        super(Component.translatable("screen.repiplayer.height"));
        this.previous = previous;
    }

    @Override protected void init() {
        int x = width / 2 - 100, y = height / 2 - 24;
        var slider = new AbstractSliderButton(x, y, 200, 20, label(selected),
                (selected - AvatarSizeNetwork.MIN) / (AvatarSizeNetwork.MAX - AvatarSizeNetwork.MIN)) {
            @Override protected void updateMessage() { setMessage(label(scale())); }
            @Override protected void applyValue() { selected = scale(); }
            private float scale() {
                return Math.round((AvatarSizeNetwork.MIN + value * (AvatarSizeNetwork.MAX - AvatarSizeNetwork.MIN)) * 100) / 100f;
            }
        };
        addRenderableWidget(slider);
        addRenderableWidget(Button.builder(Component.translatable("screen.repiplayer.reset_height"), b -> {
            selected = 1;
            rebuildWidgets();
        }).bounds(x, y + 56, 96, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.done"), b -> {
            AvatarHeight.apply(selected);
            onClose();
        }).bounds(x + 104, y + 56, 96, 20).build()).active = AvatarHeight.supported();
    }



    private static Component label(float scale) {
        return Component.translatable("screen.repiplayer.height_target", String.format(Locale.ROOT, "%.2f", 1.80f * scale));
    }

    @Override public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        int y = height / 2;
        graphics.drawCenteredString(font, title, width / 2, y - 48, 0xffffff);
        var player = minecraft.player;
        Component status = AvatarHeight.supported() && player != null
                ? Component.translatable("screen.repiplayer.height_current", String.format(Locale.ROOT, "%.2f", 1.80f * player.getScale()))
                : Component.translatable("screen.repiplayer.height_server");
        graphics.drawCenteredString(font, status, width / 2, y + 7, 0xffdddddd);
    }

    @Override public boolean isPauseScreen() { return false; }

    @Override public void onClose() { minecraft.setScreen(previous); }
}

