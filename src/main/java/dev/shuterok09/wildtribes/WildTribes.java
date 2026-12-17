package dev.shuterok09.wildtribes;

import org.slf4j.Logger;
import com.mojang.logging.LogUtils;
import dev.shuterok09.wildtribes.net.TribeNetwork;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;

@Mod(WildTribes.MOD_ID)
public final class WildTribes {
    public static final String MOD_ID = "wildtribes";
    public static final Logger LOGGER = LogUtils.getLogger();

    public WildTribes(IEventBus modEventBus) {
        modEventBus.addListener(TribeNetwork::register);
        NeoForge.EVENT_BUS.register(new TribeCommands());
        NeoForge.EVENT_BUS.register(new TribeEvents());
        LOGGER.info("Wild Tribes loaded.");
    }
}
