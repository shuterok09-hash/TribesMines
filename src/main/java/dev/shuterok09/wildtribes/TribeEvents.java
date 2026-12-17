package dev.shuterok09.wildtribes;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.npc.villager.Villager;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

public final class TribeEvents {
    private int tickCounter;

    @SubscribeEvent
    public void onServerTick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();

        // Brain suppression is maintained for registered tribe workers only.
        // Active external routes are maintained by AiPathfinderCompat itself.
        for (ServerLevel level : server.getAllLevels()) {
            TribeWorkerAI.maintainWorkerBrains(level);
        }

        TribeNavigator.tick(server);

        if (++tickCounter < 10) return;
        tickCounter = 0;
        TribeWorldData data = TribeWorldData.get(server);
        long day = server.overworld().getLevelData().getGameTime() / 24000L;
        data.simulateUntilDay(day, server.overworld().getSeed());

        for (ServerLevel level : server.getAllLevels()) {
            TribeWorkerAI.tick(level);
        }
    }

    @SubscribeEvent
    public void onVillagerDeath(LivingDeathEvent event) {
        if (!(event.getEntity() instanceof Villager villager)) return;
        if (!(villager.level() instanceof ServerLevel level)) return;
        TribeWorldData data = TribeWorldData.get(level.getServer());
        TribeNavigator.forget(villager.getUUID());
        if (data.findMember(villager.getUUID()) != null) {
            data.removeMember(villager.getUUID());
        }
    }
}
