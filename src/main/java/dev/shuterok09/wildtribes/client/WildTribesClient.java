package dev.shuterok09.wildtribes.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.shuterok09.wildtribes.WildTribes;
import dev.shuterok09.wildtribes.net.TribePayload;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;
import net.neoforged.neoforge.client.network.event.RegisterClientPayloadHandlersEvent;
import net.neoforged.neoforge.common.NeoForge;
import org.lwjgl.glfw.GLFW;

@Mod(value = WildTribes.MOD_ID, dist = Dist.CLIENT)
public final class WildTribesClient {
    private static KeyMapping openDashboard;
    private boolean clientPayloadHandlersRegistered;

    public WildTribesClient(IEventBus modEventBus) {
        modEventBus.addListener(this::registerKeys);
        modEventBus.addListener(this::registerClientPayloads);
        NeoForge.EVENT_BUS.addListener(this::onClientTick);
        WildTribes.LOGGER.info("Wild Tribes client initialized.");
    }

    private void registerKeys(RegisterKeyMappingsEvent event) {
        openDashboard = new KeyMapping(
                "key.wildtribes.dashboard",
                InputConstants.Type.KEYSYM,
                GLFW.GLFW_KEY_K,
                KeyMapping.Category.MISC
        );
        event.register(openDashboard);
    }

    private void registerClientPayloads(RegisterClientPayloadHandlersEvent event) {
        event.register(TribePayload.TYPE, (payload, context) -> {
            if ("snapshot".equals(payload.kind())) {
                TribeDashboardScreen.acceptSnapshot(payload.data());
            }
        });
        clientPayloadHandlersRegistered = true;
        WildTribes.LOGGER.info("Wild Tribes client payload handlers registered.");
    }

    private void onClientTick(ClientTickEvent.Post event) {
        // A CI-only switch lets the client smoke test exit cleanly immediately
        // after NeoForge has accepted the clientbound payload registration.
        if (clientPayloadHandlersRegistered && Boolean.getBoolean("wildtribes.clientSmokeTest")) {
            Minecraft.getInstance().stop();
            return;
        }
        if (openDashboard != null && openDashboard.consumeClick()) {
            Minecraft.getInstance().gui.setScreen(new TribeDashboardScreen());
            ClientPacketDistributor.sendToServer(new TribePayload("snapshot", ""));
        }
    }
}
