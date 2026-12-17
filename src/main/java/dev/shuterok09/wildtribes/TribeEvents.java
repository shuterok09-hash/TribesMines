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
        if (++tickCounter < 20) return;
        tickCounter = 0;
        MinecraftServer server = event.getServer();
        long day = server.overworld().getLevelData().getGameTime() / 24000L;
        TribeWorldData.get(server).simulateUntilDay(day, server.overworld().getSeed());
    }

    @SubscribeEvent
    public void onVillagerDeath(LivingDeathEvent event) {
        if (!(event.getEntity() instanceof Villager villager)) return;
        if (TribeWorldData.get(((ServerLevel) villager.level()).getServer()).findMember(villager.getUUID()) == null) return;
        if (!(villager.level() instanceof ServerLevel level)) return;
        TribeWorldData.get(level.getServer()).removeMember(villager.getUUID());
    }
}
