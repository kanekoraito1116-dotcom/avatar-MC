package local.repi;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.neoforged.neoforge.client.event.RenderGuiEvent;

final class RepiFaceMirror {
    static void draw(RenderGuiEvent.Post event) {
        Minecraft game = Minecraft.getInstance();
        if (game.player == null || !RepiPlayer.usesAvatarHands(game.player) || game.player.isInvisible()
                || !game.options.getCameraType().isFirstPerson() || game.options.hideGui
                || game.screen != null || !RepiMenuData.INSTANCE.faceMirror()) {
            return;
        }
        var graphics = event.getGuiGraphics();
        int x = 8;
        int y = Math.max(8, graphics.guiHeight() / 2 - 28);
        int size = 60;
        graphics.fill(x - 1, y - 1, x + size + 1, y + size + 1, 0xB084768F);
        graphics.fill(x, y, x + size, y + size, 0xA722202D);
        graphics.flush();
        graphics.enableScissor(x, y, x + size, y + size);
        graphics.pose().pushPose();
        try {
            graphics.pose().translate(2f * x + size, 0, 0);
            graphics.pose().scale(-1, 1, 1);
            float scale = game.player.getScale();
            float faceOffset = 1.63f * scale - game.player.getBbHeight() * .5f;
            InventoryScreen.renderEntityInInventoryFollowsAngle(graphics, x, y, x + size, y + size,
                    Math.round(127 / scale), faceOffset, 0, 0, game.player);
            graphics.flush();
        } finally {
            graphics.pose().popPose();
            graphics.disableScissor();
        }
    }
}



