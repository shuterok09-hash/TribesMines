package dev.shuterok09.wildtribes;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.UUID;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/**
 * Baritone-style server navigator for Wild Tribes workers.
 *
 * This is an independent A* implementation for server-controlled villagers;
 * it does not depend on the client Baritone mod or on a Fabric runtime.
 * Search is incremental and budgeted globally per server tick. The executor
 * drives MoveControl/JumpControl through the resulting waypoint list.
 */
public final class TribeNavigator {
    private static final Map<UUID, Route> ROUTES = new LinkedHashMap<>();

    private static final int GLOBAL_SEARCH_BUDGET = 720;
    private static final int PER_ROUTE_SEARCH_BUDGET = 48;
    private static final int MAX_SEARCH_NODES = 4_800;
    private static final int MAX_HORIZONTAL_RADIUS = 34;
    private static final int MAX_VERTICAL_RADIUS = 12;
    private static final int STUCK_TICKS = 70;
    private static final double MAX_NORMALIZED_SPEED = 0.30D;
    private static int searchStartIndex;

    private TribeNavigator() {}

    public static void moveTo(Villager villager, BlockPos target, double speed,
                              TribeWorldData.MemberRecord member) {
        UUID id = villager.getUUID();

        // Prefer the optional datapack navigator. Keep this class' incremental
        // A* as a true fallback rather than running both movement controllers.
        if (AiPathfinderCompat.moveTo(villager, target, speed, member)) {
            Route oldRoute = ROUTES.remove(id);
            if (oldRoute != null) {
                villager.getNavigation().stop();
                villager.getMoveControl().setWantedPosition(
                        villager.getX(), villager.getY(), villager.getZ(), 0.0D);
            }
            return;
        }

        moveToFallback(villager, target, speed, member);
    }

    /**
     * Starts the built-in navigator without calling the optional bridge again.
     * Used when the external pathfinder is unavailable or has stalled.
     */
    static void moveToFallback(Villager villager, BlockPos target, double speed,
                               TribeWorldData.MemberRecord member) {
        UUID id = villager.getUUID();
        Route route = ROUTES.get(id);

        boolean sameMovingGoal = route != null && route.target.distSqr(target) <= 9.0D;
        if (route == null || !sameMovingGoal || "ARRIVED".equals(route.status)) {
            villager.getBrain().removeAllBehaviors();
            villager.getNavigation().stop();
            route = new Route(villager, target, speed, member);
            ROUTES.put(id, route);
            AiPathfinderCompat.markProbe(villager, "wt_pathfinder_internal_astar_started");
        } else {
            route.speed = speed;
            route.member = member;
        }

        route.publish();
    }

    /** Called every server tick for registered workers and active routes only. */
    public static boolean prepareWorker(Villager villager) {
        boolean externalControlsMovement = AiPathfinderCompat.maintainWorker(villager);
        if (!externalControlsMovement) {
            // The built-in A* also drives MoveControl directly. Keep vanilla
            // villager goals from overwriting its waypoints when the optional
            // AI Pathfinder mod is absent or not handling this route.
            villager.getBrain().removeAllBehaviors();
            villager.getNavigation().stop();
        }
        return externalControlsMovement;
    }

    public static boolean isRouteActive(UUID uuid) {
        return ROUTES.containsKey(uuid);
    }

    public static void stop(Villager villager, TribeWorldData.MemberRecord member) {
        AiPathfinderCompat.stop(villager, member);
        ROUTES.remove(villager.getUUID());
        villager.getNavigation().stop();
        villager.getMoveControl().setWantedPosition(
                villager.getX(), villager.getY(), villager.getZ(), 0.0D);
        setMemberState(member, "IDLE", 0, 0);
    }

    public static void stop(UUID uuid, TribeWorldData.MemberRecord member) {
        AiPathfinderCompat.stop(uuid, member);
        Route route = ROUTES.remove(uuid);
        if (route != null) {
            route.villager.getNavigation().stop();
            route.villager.getMoveControl().setWantedPosition(
                    route.villager.getX(), route.villager.getY(), route.villager.getZ(), 0.0D);
        }
        setMemberState(member, "IDLE", 0, 0);
    }

    public static void forget(UUID uuid) {
        AiPathfinderCompat.forget(uuid);
        ROUTES.remove(uuid);
    }

    /**
     * Advances all active searches and movement controllers. The shared node
     * budget prevents a large tribe from monopolizing a server tick.
     */
    public static void tick(MinecraftServer server) {
        AiPathfinderCompat.tick();
        if (ROUTES.isEmpty()) return;

        int remainingBudget = GLOBAL_SEARCH_BUDGET;
        List<Route> active = new ArrayList<>(ROUTES.values());

        int startIndex = Math.floorMod(searchStartIndex, active.size());
        for (int offset = 0; offset < active.size(); offset++) {
            Route route = active.get((startIndex + offset) % active.size());
            Villager villager = route.villager;
            if (villager.isRemoved() || !villager.isAlive()) {
                ROUTES.remove(villager.getUUID());
                continue;
            }
            if (!(villager.level() instanceof ServerLevel level)) continue;

            // Built-in A* takes over the worker's movement controller when
            // the external pathfinder is unavailable or has fallen back.
            prepareWorker(villager);

            if (route.search != null && remainingBudget > 0) {
                int used = route.search.advance(level,
                        Math.min(PER_ROUTE_SEARCH_BUDGET, remainingBudget));
                remainingBudget -= used;
                if (route.search.done) {
                    route.finishSearch(level, level.getGameTime());
                }
            }
        }
        searchStartIndex = (startIndex + 1) % active.size();

        for (Route route : active) {
            if (ROUTES.get(route.villager.getUUID()) != route) continue;
            if (!(route.villager.level() instanceof ServerLevel level)) continue;
            route.tickMovement(level, level.getGameTime());
            route.publish();
        }
    }

    private static void setMemberState(TribeWorldData.MemberRecord member,
                                       String status, int index, int length) {
        if (member == null) return;
        member.navigationStatus = status;
        member.navigationIndex = index;
        member.navigationLength = length;
    }

    private static BlockPos boundedTarget(BlockPos start, BlockPos target) {
        int dx = target.getX() - start.getX();
        int dz = target.getZ() - start.getZ();
        int horizontal = Math.max(Math.abs(dx), Math.abs(dz));
        double scale = horizontal <= MAX_HORIZONTAL_RADIUS - 3
                ? 1.0D : (MAX_HORIZONTAL_RADIUS - 3.0D) / horizontal;

        int x = start.getX() + (int) Math.round(dx * scale);
        int z = start.getZ() + (int) Math.round(dz * scale);
        int y = Math.max(start.getY() - MAX_VERTICAL_RADIUS + 2,
                Math.min(start.getY() + MAX_VERTICAL_RADIUS - 2, target.getY()));
        return new BlockPos(x, y, z);
    }

    private static boolean isGoal(BlockPos current, BlockPos target) {
        int dx = current.getX() - target.getX();
        int dy = current.getY() - target.getY();
        int dz = current.getZ() - target.getZ();
        // Keep the search goal aligned with the workers' two-block interaction range.
        return dx * dx + dy * dy + dz * dz <= 4;
    }

    private static double heuristic(BlockPos from, BlockPos target) {
        int dx = Math.max(0, Math.abs(from.getX() - target.getX()) - 1);
        int dz = Math.max(0, Math.abs(from.getZ() - target.getZ()) - 1);
        int dy = Math.max(0, Math.abs(from.getY() - target.getY()) - 2);
        int diagonal = Math.min(dx, dz);
        int straight = Math.max(dx, dz) - diagonal;
        return diagonal * 1.41421356237D + straight + dy * 1.35D;
    }

    private static boolean isStandable(ServerLevel level, BlockPos pos) {
        if (!level.hasChunkAt(pos) || !level.hasChunkAt(pos.above())
                || !level.hasChunkAt(pos.below())) {
            return false;
        }

        if (!isClear(level, pos) || !isClear(level, pos.above())) return false;

        BlockState feet = level.getBlockState(pos);
        BlockState floor = level.getBlockState(pos.below());
        if (isHazard(feet) || isHazard(floor)) return false;

        // A water cell can be a valid swimming node; otherwise require a floor.
        return !feet.getFluidState().isEmpty() || floor.blocksMotion();
    }

    private static boolean isClear(ServerLevel level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        return !isHazard(state) && state.getCollisionShape(level, pos).isEmpty();
    }

    private static boolean isHazard(BlockState state) {
        return state.is(Blocks.LAVA)
                || state.is(Blocks.CACTUS)
                || state.is(Blocks.MAGMA_BLOCK);
    }

    private static boolean isDiagonalClear(ServerLevel level, BlockPos from, int dx, int dz) {
        BlockPos sideX = new BlockPos(from.getX() + dx, from.getY(), from.getZ());
        BlockPos sideZ = new BlockPos(from.getX(), from.getY(), from.getZ() + dz);
        return isClear(level, sideX) && isClear(level, sideX.above())
                && isClear(level, sideZ) && isClear(level, sideZ.above());
    }

    private static boolean reachedWaypoint(Villager villager, BlockPos waypoint) {
        double dx = waypoint.getX() + 0.5D - villager.getX();
        double dz = waypoint.getZ() + 0.5D - villager.getZ();
        double dy = waypoint.getY() - villager.getY();
        // Do not advance an uphill waypoint until the villager has actually climbed it.
        return dx * dx + dz * dz <= 0.55D && Math.abs(dy) <= 0.85D;
    }

    private static void driveToward(Villager villager, BlockPos waypoint, double speed) {
        double targetX = waypoint.getX() + 0.5D;
        double targetY = waypoint.getY();
        double targetZ = waypoint.getZ() + 0.5D;

        double dx = targetX - villager.getX();
        double dz = targetZ - villager.getZ();
        double horizontalDistanceSquared = dx * dx + dz * dz;

        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        villager.setYRot(yaw);
        villager.yBodyRot = yaw;
        villager.yHeadRot = yaw;

        double baseSpeed = villager.getAttributeBaseValue(Attributes.MOVEMENT_SPEED);
        double normalization = baseSpeed > MAX_NORMALIZED_SPEED
                ? MAX_NORMALIZED_SPEED / baseSpeed : 1.0D;
        villager.getMoveControl().setWantedPosition(
                targetX, targetY, targetZ, Math.max(0.15D, speed * normalization));

        if (villager.onGround()
                && waypoint.getY() > villager.blockPosition().getY()
                && horizontalDistanceSquared < 2.25D) {
            villager.getJumpControl().jump();
        } else if (villager.isInWater() && targetY > villager.getY() + 0.2D) {
            villager.getJumpControl().jump();
        }
    }

    private static final class Route {
        private final Villager villager;
        private final BlockPos target;
        private TribeWorldData.MemberRecord member;
        private Search search;
        private List<BlockPos> path = List.of();
        private int pathIndex;
        private int recoveries;
        private long lastProgressTick;
        private long fallbackStarted;
        private Vec3 lastPosition;
        private double speed;
        private String status = "CALCULATING";

        private Route(Villager villager, BlockPos target, double speed,
                      TribeWorldData.MemberRecord member) {
            this.villager = villager;
            this.target = target.immutable();
            this.speed = speed;
            this.member = member;
            this.lastPosition = villager.position();
            this.lastProgressTick = villager.level().getGameTime();
            beginSearch((ServerLevel) villager.level());
        }

        private void beginSearch(ServerLevel level) {
            villager.getNavigation().stop();
            villager.getMoveControl().setWantedPosition(
                    villager.getX(), villager.getY(), villager.getZ(), 0.0D);
            BlockPos start = villager.blockPosition();
            this.search = new Search(level, start, boundedTarget(start, target));
            this.path = List.of();
            this.pathIndex = 0;
            this.status = "CALCULATING";
            this.lastPosition = villager.position();
            this.lastProgressTick = level.getGameTime();
        }

        private void finishSearch(ServerLevel level, long now) {
            Search finished = search;
            search = null;
            if (AiPathfinderCompat.isIntegrationProbe(villager.getUUID())) {
                WildTribes.LOGGER.info(
                        "WT_NATIVE_ASTAR_SEARCH_RESULT uuid={} start={} target={} expanded={} open={} success={} pathLength={}",
                        villager.getUUID(), finished.start, finished.target, finished.expanded,
                        finished.open.size(), finished.success, finished.result.size());
            }
            if (finished.success) {
                path = finished.result;
                pathIndex = 0;
                status = path.isEmpty() ? "ARRIVED" : "MOVING";
                lastPosition = villager.position();
                lastProgressTick = now;
            } else {
                startFallback(level, now);
            }
        }

        private void startFallback(ServerLevel level, long now) {
            // Vanilla navigation is a safety net, not the primary pathfinder.
            // It is useful for unusual modded blocks the local A* movement model
            // does not yet know how to traverse.
            if (villager.blockPosition().distSqr(target) <= 40L * 40L) {
                status = "VANILLA_FALLBACK";
                AiPathfinderCompat.markProbe(villager, "wt_pathfinder_native_navigation_fallback");
                fallbackStarted = now;
                villager.getNavigation().moveTo(
                        target.getX() + 0.5D, target.getY(), target.getZ() + 0.5D,
                        Math.max(0.7D, speed));
            } else {
                status = "NO_PATH";
            }
        }

        private void tickMovement(ServerLevel level, long now) {
            if ("CALCULATING".equals(status)) return;

            if ("VANILLA_FALLBACK".equals(status)) {
                if (villager.distanceToSqr(target.getX() + 0.5D,
                        target.getY(), target.getZ() + 0.5D) <= 4.0D) {
                    status = "ARRIVED";
                    villager.getNavigation().stop();
                } else if (villager.getNavigation().isDone() && now - fallbackStarted > 35L) {
                    status = "NO_PATH";
                }
                return;
            }

            if (!"MOVING".equals(status)) return;

            Vec3 currentPosition = villager.position();
            if (currentPosition.distanceToSqr(lastPosition) > 0.015D) {
                lastPosition = currentPosition;
                lastProgressTick = now;
            } else if (now - lastProgressTick > STUCK_TICKS) {
                recover(level, now);
                return;
            }

            while (pathIndex < path.size() && reachedWaypoint(villager, path.get(pathIndex))) {
                pathIndex++;
            }

            if (pathIndex >= path.size()) {
                status = "ARRIVED";
                villager.getMoveControl().setWantedPosition(
                        villager.getX(), villager.getY(), villager.getZ(), 0.0D);
                return;
            }

            driveToward(villager, path.get(pathIndex), speed);
        }

        private void recover(ServerLevel level, long now) {
            if (recoveries < 2) {
                recoveries++;
                beginSearch(level);
            } else {
                startFallback(level, now);
            }
        }

        private void publish() {
            setMemberState(member, status, pathIndex, path.size());
            if ("ARRIVED".equals(status)) {
                AiPathfinderCompat.markProbe(villager, "wt_pathfinder_internal_astar_arrived");
                AiPathfinderCompat.clearIntegrationProbe(villager.getUUID());
            } else if ("NO_PATH".equals(status)) {
                AiPathfinderCompat.markProbe(villager, "wt_pathfinder_internal_astar_failed");
                AiPathfinderCompat.clearIntegrationProbe(villager.getUUID());
            }
        }
    }

    private static final class Search {
        private final BlockPos start;
        private final BlockPos target;
        private final PriorityQueue<OpenNode> open =
                new PriorityQueue<>(Comparator.comparingDouble(node -> node.estimate));
        private final Map<BlockPos, Double> costs = new HashMap<>();
        private final Map<BlockPos, BlockPos> parents = new HashMap<>();
        private final Set<BlockPos> closed = new HashSet<>();

        private boolean done;
        private boolean success;
        private int expanded;
        private List<BlockPos> result = List.of();

        private Search(ServerLevel level, BlockPos start, BlockPos target) {
            this.start = start.immutable();
            this.target = target.immutable();
            costs.put(this.start, 0.0D);
            open.add(new OpenNode(this.start, 0.0D,
                    heuristic(this.start, this.target)));
        }

        private int advance(ServerLevel level, int budget) {
            int used = 0;

            while (!done && used < budget && !open.isEmpty()
                    && expanded < MAX_SEARCH_NODES) {
                OpenNode current = open.poll();
                used++;
                Double bestCost = costs.get(current.position);
                if (bestCost == null || current.cost > bestCost + 0.0001D
                        || !closed.add(current.position)) {
                    continue;
                }

                expanded++;

                if (isGoal(current.position, target)) {
                    result = reconstruct(current.position);
                    success = true;
                    done = true;
                    break;
                }

                expandNeighbours(level, current.position, current.cost);
            }

            if (!done && (open.isEmpty() || expanded >= MAX_SEARCH_NODES)) {
                done = true;
                success = false;
            }
            return used;
        }

        private void expandNeighbours(ServerLevel level, BlockPos from, double baseCost) {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if (dx == 0 && dz == 0) continue;

                    if (dx != 0 && dz != 0
                            && !isDiagonalClear(level, from, dx, dz)) {
                        continue;
                    }

                    int[] verticalMoves = {1, 0, -1, -2, -3};
                    for (int dy : verticalMoves) {
                        BlockPos next = new BlockPos(
                                from.getX() + dx, from.getY() + dy, from.getZ() + dz);
                        consider(level, from, next, dx, dy, dz, baseCost);
                    }
                }
            }

            // Vertical swimming nodes let a villager leave a flooded tunnel or
            // rise to the surface without forcing an artificial solid floor.
            if (isWater(level, from)) {
                consider(level, from, from.above(), 0, 1, 0, baseCost);
                consider(level, from, from.below(), 0, -1, 0, baseCost);
            }
        }

        private void consider(ServerLevel level, BlockPos from, BlockPos next,
                              int dx, int dy, int dz, double baseCost) {
            if (Math.abs(next.getX() - start.getX()) > MAX_HORIZONTAL_RADIUS
                    || Math.abs(next.getZ() - start.getZ()) > MAX_HORIZONTAL_RADIUS
                    || Math.abs(next.getY() - start.getY()) > MAX_VERTICAL_RADIUS
                    || !level.hasChunkAt(next) || !isStandable(level, next)
                    || closed.contains(next)) {
                return;
            }

            double horizontalCost = Math.hypot(dx, dz);
            double verticalCost = dy > 0 ? dy * 1.8D : Math.abs(dy) * 0.85D;
            double fluidCost = isWater(level, next) ? 2.6D : 0.0D;
            double nextCost = baseCost + horizontalCost + verticalCost + fluidCost;
            double oldCost = costs.getOrDefault(next, Double.POSITIVE_INFINITY);

            if (nextCost + 0.0001D >= oldCost) return;

            costs.put(next, nextCost);
            parents.put(next, from);
            open.add(new OpenNode(next, nextCost,
                    nextCost + heuristic(next, target)));
        }

        private static boolean isWater(ServerLevel level, BlockPos pos) {
            BlockState state = level.getBlockState(pos);
            return !state.getFluidState().isEmpty() && !state.is(Blocks.LAVA);
        }

        private List<BlockPos> reconstruct(BlockPos end) {
            List<BlockPos> reversed = new ArrayList<>();
            BlockPos cursor = end;
            while (!cursor.equals(start)) {
                reversed.add(cursor);
                cursor = parents.get(cursor);
                if (cursor == null) return List.of();
            }
            Collections.reverse(reversed);
            return List.copyOf(reversed);
        }
    }

    private static final class OpenNode {
        private final BlockPos position;
        private final double cost;
        private final double estimate;

        private OpenNode(BlockPos position, double cost, double estimate) {
            this.position = position;
            this.cost = cost;
            this.estimate = estimate;
        }
    }
}
