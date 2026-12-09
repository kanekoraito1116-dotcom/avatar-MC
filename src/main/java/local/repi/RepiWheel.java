package local.repi;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.BufferUploader;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.network.chat.Component;

public final class RepiWheel extends Screen {
    private final RepiMenuData data = RepiMenuData.INSTANCE;
    private final java.util.ArrayDeque<String> path = new java.util.ArrayDeque<>();
    private String page = data.config.root();
    private int hover = -1;

    public RepiWheel() {
        super(Component.literal("レピ"));
    }

    @Override
    protected void init() {
        addRenderableWidget(net.minecraft.client.gui.components.Button.builder(
                Component.translatable("screen.repiplayer.height"),
                button -> minecraft.setScreen(new AvatarHeightScreen(this))).bounds(8, 8, 64, 20).build());
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private java.util.List<RepiMenuData.Control> entries() {
        return data.config.menus().get(page);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        int cx = width / 2;
        int cy = height / 2;
        int radius = Math.min(104, Math.min(width, height) / 2 - 8);
        int inner = radius / 3;
        var entries = entries();
        double slice = 2 * Math.PI / entries.size();
        hover = selection(mouseX, mouseY);

        var matrix = graphics.pose().last().pose();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        var buffer = Tesselator.getInstance().begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.POSITION_COLOR);
        for (int sector = 0; sector < entries.size(); sector++) {
            boolean active = data.active(entries.get(sector));
            int color = sector == hover ? 0xF063497D : active ? 0xEB473554 : 0xE6252232;
            double start = -Math.PI / 2 + (sector - 0.5) * slice + 0.022;
            double step = (slice - 0.044) / 18;
            for (int i = 0; i < 18; i++) {
                double a = start + i * step;
                double b = a + step;
                float ax = (float) Math.cos(a);
                float ay = (float) Math.sin(a);
                float bx = (float) Math.cos(b);
                float by = (float) Math.sin(b);
                buffer.addVertex(matrix, cx + inner * ax, cy + inner * ay, 0).setColor(color);
                buffer.addVertex(matrix, cx + radius * ax, cy + radius * ay, 0).setColor(color);
                buffer.addVertex(matrix, cx + radius * bx, cy + radius * by, 0).setColor(color);
                buffer.addVertex(matrix, cx + inner * ax, cy + inner * ay, 0).setColor(color);
                buffer.addVertex(matrix, cx + radius * bx, cy + radius * by, 0).setColor(color);
                buffer.addVertex(matrix, cx + inner * bx, cy + inner * by, 0).setColor(color);
            }
        }
        BufferUploader.drawWithShader(buffer.buildOrThrow());
        RenderSystem.enableCull();
        RenderSystem.disableBlend();

        for (int sector = 0; sector < entries.size(); sector++) {
            double middle = sector * slice - Math.PI / 2;
            int r = (inner + radius) / 2;
            int x = cx + (int) (r * Math.cos(middle));
            int y = cy + (int) (r * Math.sin(middle));
            var control = entries.get(sector);
            if (control.icon() != null) {
                graphics.blit(net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("repiplayer", control.icon()),
                        x - 9, y - 15, 18, 18, 0f, 0f, control.width(), control.height(), control.width(), control.height());
            }
            var label = entries.size() > 2 && font.width(control.name()) > 66
                    ? font.plainSubstrByWidth(control.name(), 62) + "…" : control.name();
            graphics.drawCenteredString(font, label, x, y + (control.icon() != null ? 5 : -4),
                    data.available(control) ? 0xFFF9F0FF : 0xFF9692A0);
        }
        graphics.drawCenteredString(font, path.isEmpty() ? "レピ" : "戻る", cx, cy - 4, 0xFFF9F0FF);
        if (hover >= 0) {
            var selected = entries.get(hover);
            String hint = data.available(selected) ? selected.name() : selected.name() + (data.requiresFaceLock(selected) ? " · 表情固定をオン" : " · VRChat 専用");
            graphics.drawCenteredString(font, hint, cx, cy + radius + 4, 0xFFE4CADF);
        }
        super.render(graphics, mouseX, mouseY, partialTick);
    }

    private int selection(double x, double y) {
        double dx = x - width / 2;
        double dy = y - height / 2;
        int radius = Math.min(104, Math.min(width, height) / 2 - 8);
        double distance = Math.hypot(dx, dy);
        if (distance < radius / 3 || distance > radius) {
            return -1;
        }
        double slice = 2 * Math.PI / entries().size();
        double angle = (Math.atan2(dy, dx) + Math.PI / 2 + slice / 2 + 2 * Math.PI) % (2 * Math.PI);
        return (int) (angle / slice);
    }

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        if (super.mouseClicked(x, y, button)) return true;
        hover = selection(x, y);
        if (button == 1 || (button == 0 && hover < 0 && Math.hypot(x - width / 2.0, y - height / 2.0) < 30)) {
            if (path.isEmpty()) onClose();
            else page = path.pop();
            return true;
        }
        if (button != 0 || hover < 0) return false;
        var control = entries().get(hover);
        if (control.submenu() != null) {
            path.push(page);
            page = control.submenu();
        } else {
            data.select(control);
        }
        hover = -1;
        return true;
    }
}



