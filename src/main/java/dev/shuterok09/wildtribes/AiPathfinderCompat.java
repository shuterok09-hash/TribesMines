package dev.shuterok09.wildtribes;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.ModList;

/**
 * Optional bridge to AI Pathfinder 1.1.1+mod.
 *
 * The external mod is a server-side datapack/function engine, not a Java API.
 * We call its public functions through Minecraft's server command execution
 * hook (the Brigadier dispatcher cannot directly invoke wrapped server commands)
 * and keep Wild Tribes' incremental A* navigator as a fallback when the dependency is
 * absent, a route cannot be created, or an external route stalls.
 */
public final class AiPathfinderCompat {
    private static final String MOD_ID = "mr_pathfinding";
    private static final int MAX_ACTIVE_ROUTES = 6;
    private static final int MAX_EXTERNAL_RANGE = 64;
    private static final int STUCK_TICKS = 1_200;
    private static final int START_CONFIRM_TICKS = 100;
    private static final int MAX_RETRIES = 2;
    private static final double ARRIVAL_DISTANCE_SQR = 4.0D;
    // AI Pathfinder's direct Motion controller can move a Villager by less
    // than one centimetre per tick. Track any meaningful displacement so the
    // watchdog doesn't reset a healthy slow route.
    // Count even sub-millimetre per-tick displacement as progress.
    private static final double MOVEMENT_PROGRESS_EPSILON_SQR = 0.00000001D;

    private static final Map<UUID, Villager> PREPARED_WORKERS = new HashMap<>();
    private static final Map<UUID, ActiveRoute> ACTIVE_ROUTES = new HashMap<>();
    private static final Map<UUID, BlockPos> FALLBACK_GOALS = new HashMap<>();
    private static final Set<UUID> DEBUG_PROBE_UUIDS = new HashSet<>();

    private static boolean warnedAboutCommandFailure;

    private AiPathfinderCompat() {}

    public static boolean isAvailable() {
        return !Boolean.getBoolean("wildtribes.disableAiPathfinder")
                && ModList.get().isLoaded(MOD_ID);
    }

    /** Enables diagnostic scoreboard tags for one explicitly selected admin test entity. */
    static void trackIntegrationProbe(UUID uuid) {
        DEBUG_PROBE_UUIDS.add(uuid);
    }

    /** Active routes are maintained here; this prevents duplicate Brain work in the roster loop. */
    public static boolean isRouteActive(UUID uuid) {
        return ACTIVE_ROUTES.containsKey(uuid);
    }

    /**
     * Keeps vanilla villager goals from fighting the datapack's direct Motion
     * controller. This intentionally runs each server tick for registered
     * workers; ordinary, non-recruited villagers are never touched.
     */
    public static boolean maintainWorker(Villager villager) {
        if (!isAvailable() || !(villager.level() instanceof ServerLevel level)) return false;

        UUID uuid = villager.getUUID();
        Villager previous = PREPARED_WORKERS.get(uuid);
        if (previous != null && previous != villager) {
            ActiveRoute staleRoute = ACTIVE_ROUTES.remove(uuid);
            if (staleRoute != null) stopExternal(staleRoute.villager);
            FALLBACK_GOALS.remove(uuid);
            PREPARED_WORKERS.remove(uuid);
        }
        if (PREPARED_WORKERS.get(uuid) != villager) {
            villager.getNavigation().stop();
            villager.getBrain().removeAllBehaviors();

            runAs(level, villager,
                    "execute unless entity @s[tag=ai.pathfinding] run tag @s add ai.pathfinding");
            runAs(level, villager,
                    "execute unless entity @s[tag=ai.CompletePathBeforeUpdating] run tag @s add ai.CompletePathBeforeUpdating");

            // The datapack's global load function creates these objectives.
            // Its tick function also initializes new pathfinding entities, but
            // doing it here makes the first work order deterministic.
            runAs(level, villager,
                    "execute unless entity @s[tag=ai.values.ready] run function ai:zprivate/entity/set_value/init");
            runAs(level, villager, "function ai:zprivate/pathfind/stop");
            runAs(level, villager, "scoreboard players set @s ai.Mode 0");
            PREPARED_WORKERS.put(uuid, villager);
        }

        // Villager Brain tasks can restart after a tick. The tested integration
        // requires suppressing them while the worker is under tribe control.
        // The datapack mode is initialized to idle once above, so no scoreboard
        // command is needed on every tick.
        villager.getBrain().removeAllBehaviors();
        villager.getNavigation().stop();
        return true;
    }

    /**
     * Requests a route using the optional datapack. Returning false lets the
     * caller fall back to Wild Tribes' own incremental A* implementation.
     */
    public static boolean moveTo(Villager villager, BlockPos target, double speed,
                                 TribeWorldData.MemberRecord member) {
        if (target == null || !maintainWorker(villager)
                || !(villager.level() instanceof ServerLevel level)) {
            return false;
        }

        UUID uuid = villager.getUUID();
        BlockPos fallbackGoal = FALLBACK_GOALS.get(uuid);
        if (fallbackGoal != null) {
            if (fallbackGoal.distSqr(target) <= 4L) return false;
            FALLBACK_GOALS.remove(uuid);
        }

        if (villager.blockPosition().distSqr(target) > (long) MAX_EXTERNAL_RANGE * MAX_EXTERNAL_RANGE) {
            FALLBACK_GOALS.put(uuid, target.immutable());
            markProbe(villager, "wt_pathfinder_fallback");
            return false;
        }

        ActiveRoute current = ACTIVE_ROUTES.get(uuid);
        if (current != null && current.target.distSqr(target) <= 4L) {
            current.speed = speed;
            current.member = member;
            publish(member, current.status);
            return true;
        }

        if (current == null && ACTIVE_ROUTES.size() >= MAX_ACTIVE_ROUTES) {
            FALLBACK_GOALS.put(uuid, target.immutable());
            markProbe(villager, "wt_pathfinder_fallback");
            return false;
        }

        if (current != null) {
            stopExternal(current.villager);
            ACTIVE_ROUTES.remove(uuid);
        }
        ActiveRoute route = new ActiveRoute(villager, target.immutable(), speed, member,
                villager.position(), level.getGameTime());
        if (!startRoute(level, route)) {
            stopExternal(villager);
            FALLBACK_GOALS.put(uuid, target.immutable());
            markProbe(villager, "wt_pathfinder_fallback");
            publish(member, "NO_PATH");
            return false;
        }

        ACTIVE_ROUTES.put(uuid, route);
        markProbe(villager, "wt_pathfinder_external_requested");
        publish(member, "CALCULATING");
        return true;
    }

    /**
     * Advances external route state and falls back to the built-in navigator
     * if the datapack stops making progress.
     */
    public static void tick() {
        if (ACTIVE_ROUTES.isEmpty()) return;

        for (ActiveRoute route : new ArrayList<>(ACTIVE_ROUTES.values())) {
            Villager villager = route.villager;
            UUID uuid = villager.getUUID();

            if (villager.isRemoved() || !villager.isAlive()) {
                ACTIVE_ROUTES.remove(uuid);
                PREPARED_WORKERS.remove(uuid);
                continue;
            }
            if (!(villager.level() instanceof ServerLevel level)) continue;

            // Keep vanilla goals suppressed for every active external route,
            // including admin probes that are intentionally outside the roster.
            maintainWorker(villager);

            long now = level.getGameTime();
            double distance = distanceToTarget(villager, route.target);
            if (distance <= ARRIVAL_DISTANCE_SQR) {
                ACTIVE_ROUTES.remove(uuid);
                markProbe(villager, "wt_pathfinder_external_arrived");
                stopExternal(villager);
                publish(route.member, "ARRIVED");
                continue;
            }

            if (!route.externalAccepted) {
                if (hasExternalMoveTag(level, villager)) {
                    route.externalAccepted = true;
                    route.lastProgressTick = now;
                    route.bestDistanceSqr = distance;
                    route.status = "MOVING";
                    markProbe(villager, "wt_pathfinder_external_started");
                    publish(route.member, route.status);
                    continue;
                }
                if (now - route.lastProgressTick < START_CONFIRM_TICKS) continue;

                ACTIVE_ROUTES.remove(uuid);
                stopExternal(villager);
                FALLBACK_GOALS.put(uuid, route.target);
                markProbe(villager, "wt_pathfinder_fallback");
                publish(route.member, "VANILLA_FALLBACK");
                TribeNavigator.moveToFallback(villager, route.target, route.speed, route.member);
                continue;
            }

            // Track progress toward the requested destination, not tiny
            // sideways jitter. This catches routes that keep moving but never
            // get any closer to their target.
            if (distance + 0.04D < route.bestDistanceSqr) {
                route.bestDistanceSqr = distance;
                route.lastPosition = villager.position();
                route.lastProgressTick = now;
                route.status = "MOVING";
                publish(route.member, route.status);
                continue;
            }

            if (now - route.lastProgressTick < STUCK_TICKS) continue;

            if (route.retries < MAX_RETRIES) {
                stopExternal(villager);
            }
            if (route.retries < MAX_RETRIES && startRoute(level, route)) {
                route.retries++;
                route.lastPosition = villager.position();
                route.lastProgressTick = level.getGameTime();
                route.status = "CALCULATING";
                publish(route.member, route.status);
                continue;
            }

            ACTIVE_ROUTES.remove(uuid);
            stopExternal(villager);
            FALLBACK_GOALS.put(uuid, route.target);
            markProbe(villager, "wt_pathfinder_fallback");
            publish(route.member, "VANILLA_FALLBACK");
            TribeNavigator.moveToFallback(villager, route.target, route.speed, route.member);
        }
    }

    public static void stop(Villager villager, TribeWorldData.MemberRecord member) {
        UUID uuid = villager.getUUID();
        FALLBACK_GOALS.remove(uuid);
        ActiveRoute route = ACTIVE_ROUTES.remove(uuid);
        if (route != null || PREPARED_WORKERS.get(uuid) == villager) {
            stopExternal(villager);
        }
        villager.getNavigation().stop();
        villager.getMoveControl().setWantedPosition(
                villager.getX(), villager.getY(), villager.getZ(), 0.0D);
        publish(member, "IDLE");
    }

    public static void stop(UUID uuid, TribeWorldData.MemberRecord member) {
        FALLBACK_GOALS.remove(uuid);
        ActiveRoute route = ACTIVE_ROUTES.remove(uuid);
        Villager villager = route != null ? route.villager : PREPARED_WORKERS.get(uuid);
        if (villager != null) {
            stopExternal(villager);
            villager.getNavigation().stop();
            villager.getMoveControl().setWantedPosition(
                    villager.getX(), villager.getY(), villager.getZ(), 0.0D);
        }
        publish(member, "IDLE");
    }

    public static void forget(UUID uuid) {
        FALLBACK_GOALS.remove(uuid);
        ActiveRoute route = ACTIVE_ROUTES.remove(uuid);
        Villager villager = route != null ? route.villager : PREPARED_WORKERS.get(uuid);
        if (villager != null) {
            stopExternal(villager);
        }
        PREPARED_WORKERS.remove(uuid);
        DEBUG_PROBE_UUIDS.remove(uuid);
    }

    private static boolean startRoute(ServerLevel level, ActiveRoute route) {
        Villager villager = route.villager;
        String selector = uuidSelector(villager.getUUID());
        int movementSpeed = movementSpeedScore(route.speed);

        runAs(level, villager, "scoreboard players set @s ai.baseMovementSpeed " + movementSpeed);
        runAs(level, villager, "scoreboard players set @s ai.MovementSpeed " + movementSpeed);
        // Set the watchdog duration BEFORE the datapack starts the route.
        // The ai.Move tag may be added on a later datapack tick.
        runAs(level, villager, "scoreboard players set @s ai.PathfindingDuration 600");

        String request = "execute as " + selector + " at @s positioned "
                + route.target.getX() + " " + route.target.getY() + " " + route.target.getZ()
                + " run function ai:api/pathfind";
        run(level, request);

        // AI Pathfinder may add ai.Move on a later datapack tick. Keep the
        // request pending and let tick() confirm it asynchronously. The
        // confirmation window is bounded so rejected requests reach A* promptly.
        route.externalAccepted = false;
        route.lastProgressTick = level.getGameTime();
        route.bestDistanceSqr = distanceToTarget(villager, route.target);
        return true;
    }

    private static boolean hasExternalMoveTag(ServerLevel level, Villager villager) {
        String selector = uuidSelector(villager.getUUID());
        // A no-op scoreboard write returns a positive result only while the
        // external datapack's ai.Move tag is present.
        return run(level, "execute as " + selector
                + " if entity @s[tag=ai.Move] run tag @s add wildtribes.pathfinder_confirmed") > 0;
    }

    private static double distanceToTarget(Villager villager, BlockPos target) {
        return villager.distanceToSqr(
                target.getX() + 0.5D,
                target.getY(),
                target.getZ() + 0.5D);
    }

    private static void stopExternal(Villager villager) {
        if (!isAvailable() || !(villager.level() instanceof ServerLevel level)) return;
        runAs(level, villager, "function ai:zprivate/pathfind/stop");
        runAs(level, villager, "scoreboard players set @s ai.Mode 0");
        runAs(level, villager, "tag @s remove wildtribes.pathfinder_confirmed");
    }

    static void markProbe(Villager villager, String tag) {
        if (!DEBUG_PROBE_UUIDS.contains(villager.getUUID())
                || !(villager.level() instanceof ServerLevel level)) {
            return;
        }
        runAs(level, villager, "tag @s add " + tag);
    }

    static boolean isIntegrationProbe(UUID uuid) {
        return DEBUG_PROBE_UUIDS.contains(uuid);
    }

    static void clearIntegrationProbe(UUID uuid) {
        DEBUG_PROBE_UUIDS.remove(uuid);
    }

    private static int movementSpeedScore(double speed) {
        double bounded = Math.max(0.75D, Math.min(1.45D, speed));
        return Math.max(100, Math.min(260, (int) Math.round(150.0D * bounded)));
    }

    private static String uuidSelector(UUID uuid) {
        long most = uuid.getMostSignificantBits();
        long least = uuid.getLeastSignificantBits();
        int a = (int) (most >>> 32);
        int b = (int) most;
        int c = (int) (least >>> 32);
        int d = (int) least;
        return "@e[type=minecraft:villager,nbt={UUID:[I;" + a + "," + b + "," + c + "," + d + "]}]";
    }

    private static void runAs(ServerLevel level, Villager villager, String command) {
        run(level, "execute as " + uuidSelector(villager.getUUID()) + " run " + command);
    }

    private static int run(ServerLevel level, String command) {
        try {
            // In 26.2 the Brigadier dispatcher contains wrapped server
            // commands whose CommandAdapter deliberately throws when invoked
            // directly. performPrefixedCommand is the supported server entry
            // point and executes those adapters in the command context. Its
            // result also lets us detect when an execute-if-tag check matched.
            return level.getServer().getCommands().performPrefixedCommand(
                    level.getServer().createCommandSourceStack().withLevel(level), command);
        } catch (Exception exception) {
            if (!warnedAboutCommandFailure) {
                warnedAboutCommandFailure = true;
                WildTribes.LOGGER.warn("AI Pathfinder command failed; using Wild Tribes A* fallback.", exception);
            }
            return 0;
        }
    }

    private static void publish(TribeWorldData.MemberRecord member, String status) {
        if (member == null) return;
        member.navigationStatus = status;
        if ("ARRIVED".equals(status)) {
            member.navigationIndex = 1;
            member.navigationLength = 1;
        } else if ("IDLE".equals(status) || "NO_PATH".equals(status)) {
            member.navigationIndex = 0;
            member.navigationLength = 0;
        }
    }

    private static final class ActiveRoute {
        private final Villager villager;
        private final BlockPos target;
        private TribeWorldData.MemberRecord member;
        private double speed;
        private Vec3 lastPosition;
        private long lastProgressTick;
        private double bestDistanceSqr;
        private boolean externalAccepted;
        private int retries;
        private String status = "CALCULATING";

        private ActiveRoute(Villager villager, BlockPos target, double speed,
                            TribeWorldData.MemberRecord member, Vec3 lastPosition,
                            long lastProgressTick) {
            this.villager = villager;
            this.target = target;
            this.speed = speed;
            this.member = member;
            this.lastPosition = lastPosition;
            this.lastProgressTick = lastProgressTick;
            this.bestDistanceSqr = distanceToTarget(villager, target);
        }
    }
}
