package dev.vdfrunrender;
import com.mojang.logging.LogUtils;
import net.neoforged.fml.common.Mod;
import org.slf4j.Logger;
@Mod(VdfRunRenderMod.MOD_ID)
public final class VdfRunRenderMod {
    public static final String MOD_ID="vdfrunrender";
    public static final Logger LOGGER=LogUtils.getLogger();
    public VdfRunRenderMod(net.neoforged.bus.api.IEventBus bus) {bus.addListener(dev.vdfrunrender.network.VfxNetwork::register);}
}
