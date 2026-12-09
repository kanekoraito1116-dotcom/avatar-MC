package local.repi;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;

@Mod(value = "repiplayer", dist = Dist.DEDICATED_SERVER)
public final class RepiServer {
    public RepiServer(IEventBus bus) {
        bus.addListener(AvatarSizeNetwork::register);
    }
}
