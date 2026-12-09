package local.repi;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;

import java.io.IOException;

final class RepiMaterial extends RenderType {
    private static ShaderInstance shader;

    private RepiMaterial() {
        super("repi", DefaultVertexFormat.POSITION_TEX_COLOR, VertexFormat.Mode.TRIANGLES,
                4096, false, false, () -> {}, () -> {});
    }

    static void register(RegisterShadersEvent event) {
        try {
            event.registerShader(new ShaderInstance(event.getResourceProvider(),
                    ResourceLocation.fromNamespaceAndPath("repiplayer", "avatar"),
                    DefaultVertexFormat.POSITION_TEX_COLOR), loaded -> shader = loaded);
        } catch (IOException error) {
            throw new java.io.UncheckedIOException("Could not load Repi shader", error);
        }
    }

    static RenderType texture(ResourceLocation texture, boolean face) {
        EmptyTextureStateShard layers = face
                ? MultiTextureStateShard.builder().add(texture, true, false)
                    .add(ResourceLocation.fromNamespaceAndPath("repiplayer", "textures/face_tint.png"), true, false)
                    .add(ResourceLocation.fromNamespaceAndPath("repiplayer", "textures/face_emission.png"), true, false).build()
                : new TextureStateShard(texture, true, false);
        return create("repi_avatar", DefaultVertexFormat.POSITION_TEX_COLOR, VertexFormat.Mode.TRIANGLES,
                4096, CompositeState.builder()
                        .setShaderState(new ShaderStateShard(() -> shader))
                        .setTextureState(layers)
                        .setCullState(NO_CULL)
                        .setDepthTestState(LEQUAL_DEPTH_TEST)
                        .setWriteMaskState(COLOR_DEPTH_WRITE)
                        .createCompositeState(false));
    }
}




