package dev.shuterok09.wildtribes;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.phys.AABB;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

public final class TribeEvents {
    private static final AABB PATHFINDER_TEST_AREA =
            new AABB(-64.0, 0.0, -64.0, 64.0, 256.0, 64.0);
    private static final BlockPos PATHFINDER_TEST_TARGET = new BlockPos(6, 61, 0);
    private static final long PATHFINDER_TEST_TIMEOUT_TICKS = 1_200L;
    private static final Set<UUID> PATHFINDER_TEST_REQUESTED = new HashSet<>();
    private static final Set<UUID> PATHFINDER_TEST_REPORTED = new HashSet<>();
    private static final Map<UUID, Long> PATHFINDER_TEST_START_TICKS = new HashMap<>();
    private static final Map<UUID, TribeWorldData.MemberRecord> PATHFINDER_TEST_MEMBERS = new HashMap<>();

    private static boolean PATHFINDER_SERVER_TICK_LOGGED;
    private static boolean PATHFINDER_PROBE_ENTITY_LOGGED;
    private int tickCounter;

    @SubscribeEvent
    public void onServerTick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        if (!PATHFINDER_SERVER_TICK_LOGGED) {
            PATHFINDER_SERVER_TICK_LOGGED = true;
            WildTribes.LOGGER.info("WT_PATHFINDER_SERVER_TICK_EVENT_POST worlds={} gameTime={}",
                    server.getAllLevels().size(), server.overworld().getGameTime());
        }

        // Brain suppression must run every tick for external pathfinding, but
        // only for villagers already registered as Wild Tribes workers.
        for (ServerLevel level : server.getAllLevels()) {
            TribeWorkerAI.maintainWorkerBrains(level);
        }

        // Test-only integration probe. It exercises the exact same public
        // TribeNavigator -> AiPathfinderCompat bridge as a recruited worker.
        tickPathfinderIntegrationProbe(server);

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

    private static void tickPathfinderIntegrationProbe(MinecraftServer server) {
        for (ServerLevel level : server.getAllLevels()) {
            for (Villager villager : level.getEntitiesOfClass(Villager.class, PATHFINDER_TEST_AREA,
                    entity -> entity.getCustomName() != null)) {
                if (!PATHFINDER_PROBE_ENTITY_LOGGED
                        && villager.getCustomName().toString().contains("PathfinderProbe")) {
                    PATHFINDER_PROBE_ENTITY_LOGGED = true;
                    WildTribes.LOGGER.info("WT_PATHFINDER_PROBE_ENTITY_SEEN uuid={} nameString={} component={}",
                            villager.getUUID(), villager.getCustomName().getString(), villager.getCustomName());
                }
                if (!villager.getCustomName().getString().contains("WildTribesPathfinderProbe")
                        && !villager.getCustomName().toString().contains("WildTribesPathfinderProbe")) {
                    continue;
                }
                UUID uuid = villager.getUUID();
                TribeNavigator.prepareWorker(villager);

                TribeWorldData.MemberRecord member = PATHFINDER_TEST_MEMBERS.computeIfAbsent(
                        uuid, id -> new TribeWorldData.MemberRecord(id.toString(),
                                "AI Pathfinder integration probe", "gatherer"));

                if (PATHFINDER_TEST_REQUESTED.add(uuid)) {
                    PATHFINDER_TEST_START_TICKS.put(uuid, level.getGameTime());
                    WildTribes.LOGGER.info("WT_PATHFINDER_PROBE_REQUESTED uuid={} available={}",
                            uuid, AiPathfinderCompat.isAvailable());
                    TribeNavigator.moveTo(villager, PATHFINDER_TEST_TARGET, 1.0D, member);
                }

                if (PATHFINDER_TEST_REPORTED.contains(uuid)) continue;

                if ("ARRIVED".equals(member.navigationStatus)) {
                    PATHFINDER_TEST_REPORTED.add(uuid);
                    WildTribes.LOGGER.info("WT_PATHFINDER_PROBE_ARRIVED uuid={} external={}",
                            uuid, AiPathfinderCompat.wasExternalRouteCompleted(uuid));
                    continue;
                }

                long startTick = PATHFINDER_TEST_START_TICKS.getOrDefault(uuid, level.getGameTime());
                if (level.getGameTime() - startTick >= PATHFINDER_TEST_TIMEOUT_TICKS) {
                    PATHFINDER_TEST_REPORTED.add(uuid);
                    WildTribes.LOGGER.error("WT_PATHFINDER_PROBE_TIMEOUT uuid={} status={} external={}",
                            uuid, member.navigationStatus,
                            AiPathfinderCompat.wasExternalRouteCompleted(uuid));
                }
            }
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
