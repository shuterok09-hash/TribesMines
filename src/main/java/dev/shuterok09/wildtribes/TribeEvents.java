package dev.shuterok09.wildtribes;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.phys.AABB;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

public final class TribeEvents {
    private static final boolean PATHFINDER_PROBE = Boolean.getBoolean("wildtribes.aiPathfinderProbe");
    private static final AABB PATHFINDER_PROBE_AREA = new AABB(-16.0, 0.0, -16.0, 16.0, 128.0, 16.0);
    private static final Set<UUID> BRAIN_DISABLED_ONCE = new HashSet<>();

    private int tickCounter;

    @SubscribeEvent
    public void onServerTick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        if (PATHFINDER_PROBE) {
            for (ServerLevel level : server.getAllLevels()) {
                for (Villager villager : level.getEntitiesOfClass(Villager.class, PATHFINDER_PROBE_AREA,
                        entity -> entity.getCustomName() != null
                                && entity.getCustomName().getString().contains("BrainDisabledEveryTickProbe"))) {
                    villager.getBrain().removeAllBehaviors();
                    villager.getNavigation().stop();
                }
                for (Villager villager : level.getEntitiesOfClass(Villager.class, PATHFINDER_PROBE_AREA,
                        entity -> entity.getCustomName() != null
                                && entity.getCustomName().getString().contains("BrainDisabledOnceProbe"))) {
                    if (BRAIN_DISABLED_ONCE.add(villager.getUUID())) {
                        villager.getBrain().removeAllBehaviors();
                        villager.getNavigation().stop();
                    }
                }
            }
        }
        TribeNavigator.tick(server);

        if (++tickCounter < 10) return;
        tickCounter = 0;
        TribeWorldData data = TribeWorldData.get(server);
        long day = server.overworld().getLevelData().getGameTime() / 24000L;
        data.simulateUntilDay(day, server.overworld().getSeed());

        // NPCs keep working in every loaded dimension using their real entity navigation.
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
