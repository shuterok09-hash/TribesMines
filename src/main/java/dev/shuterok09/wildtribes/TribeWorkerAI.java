package dev.shuterok09.wildtribes;

import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.SweetBerryBushBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.server.level.ServerLevel;

/**
 * Server-side work scheduler for recruited vanilla villagers.
 *
 * Workers use Minecraft's own PathNavigation/pathfinder to move through the
 * actual world. Work orders are persisted in TribeWorldData, so a villager
 * can resume a delivery after a save/reload.
 */
public final class TribeWorkerAI {
    private static int pulse;

    private TribeWorkerAI() {}

    /**
     * AI Pathfinder's tested Villager integration requires suppressing vanilla
     * Brain goals every server tick while a villager is controlled by the tribe.
     * Only UUIDs in the saved tribe roster are touched; ordinary villagers are
     * left completely unchanged.
     */
    public static void maintainWorkerBrains(ServerLevel level) {
        TribeWorldData data = TribeWorldData.get(level.getServer());
        if (!data.isInitialized()) return;

        for (TribeWorldData.MemberRecord member : data.getMembers()) {
            try {
                Entity entity = level.getEntity(UUID.fromString(member.uuid));
                if (entity instanceof Villager villager && villager.isAlive()
                        && !AiPathfinderCompat.isRouteActive(villager.getUUID())
                        && !TribeNavigator.isRouteActive(villager.getUUID())) {
                    TribeNavigator.prepareWorker(villager);
                }
            } catch (IllegalArgumentException ignored) {
                // Ignore malformed/old roster entries; the saved roster is repaired
                // by the normal entity-death cleanup when an entity is present.
            }
        }
    }

    public static void tick(ServerLevel level) {
        if (++pulse < 10) return;
        pulse = 0;

        TribeWorldData data = TribeWorldData.get(level.getServer());
        if (!data.isInitialized()) return;
        TribeWorldData.TribeRecord home = data.getPlayerTribe();
        if (home == null) return;

        long now = level.getLevelData().getGameTime();
        if (level == level.getServer().overworld()) {
            spawnEarnedSettler(level, data, home, now);
        }
        for (TribeWorldData.MemberRecord member : data.getMembers()) {
            Villager villager;
            try {
                Entity entity = level.getEntity(UUID.fromString(member.uuid));
                if (!(entity instanceof Villager found) || !found.isAlive()) continue;
                villager = found;
            } catch (IllegalArgumentException exception) {
                continue;
            }

            updateNeeds(level, villager, member, home, now);
            if (member.energy <= 12 || member.hunger <= 8) {
                restAtCamp(villager, member, home);
                continue;
            }

            switch (member.job) {
                case "woodcutter" -> workWithBlocks(level, villager, member, home, data, now, true);
                case "gatherer" -> workWithBlocks(level, villager, member, home, data, now, false);
                case "hunter" -> hunt(level, villager, member, home, data, now);
                case "guard" -> guard(level, villager, member, home, data, now);
                case "builder" -> build(level, villager, member, home, data);
                default -> restAtCamp(villager, member, home);
            }
        }
        data.markChanged();
    }

    /**
     * Turns abstract daily population growth into a real villager entity.
     * Each new settler is placed on safe ground near the camp and registered
     * in persistent data before the next worker AI pass.
     */
    private static void spawnEarnedSettler(ServerLevel level, TribeWorldData data,
                                           TribeWorldData.TribeRecord home, long now) {
        if (now % 600L != 0L) return;
        if (home.population <= home.members.size() + 1) return;
        if (home.food < 4) return;

        int[][] offsets = {
                {3, 3}, {-3, 3}, {3, -3}, {-3, -3},
                {6, 0}, {-6, 0}, {0, 6}, {0, -6}
        };

        for (int[] offset : offsets) {
            int x = home.x + offset[0];
            int z = home.z + offset[1];
            int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z);
            BlockPos spawnPos = new BlockPos(x, y, z);
            if (!level.hasChunkAt(spawnPos)) continue;
            if (!level.getBlockState(spawnPos).isAir()
                    || !level.getBlockState(spawnPos.above()).isAir()
                    || !level.getBlockState(spawnPos.below()).blocksMotion()) {
                continue;
            }

            Villager settler = EntityTypes.VILLAGER.spawn(level, spawnPos, EntitySpawnReason.BREEDING);
            if (settler == null) continue;

            String name = "Поселенец " + home.population;
            settler.setCustomName(Component.literal(name + " • Собиратель"));
            settler.setCustomNameVisible(true);
            if (!data.registerSettler(settler.getUUID(), name)) {
                settler.discard();
                return;
            }
            data.addEvent(name + " родился и присоединился к племени.");
            return;
        }
    }

    private static void updateNeeds(ServerLevel level, Villager villager,
                                    TribeWorldData.MemberRecord member,
                                    TribeWorldData.TribeRecord home, long now) {
        if (member.nextNeedTick == 0L) member.nextNeedTick = now + 1200L;
        if (now < member.nextNeedTick) return;

        member.nextNeedTick = now + 1200L;
        member.hunger = Math.max(0, member.hunger - 12);
        if (member.hunger < 78 && home.food > 0) {
            home.food--;
            member.hunger = Math.min(100, member.hunger + 38);
            member.energy = Math.min(100, member.energy + 12);
        }
        if (member.hunger == 0) {
            villager.hurt(level.damageSources().generic(), 1.0F);
        }
        if (member.energy < 30) {
            member.taskState = "RESTING";
            member.hasTarget = false;
            member.targetEntityUuid = "";
            TribeNavigator.stop(villager, member);
        }
    }

    private static void restAtCamp(Villager villager, TribeWorldData.MemberRecord member,
                                   TribeWorldData.TribeRecord home) {
        if (villager.distanceToSqr(home.x + 0.5, home.y, home.z + 0.5) > 16.0) {
            navigate(villager, new BlockPos(home.x, home.y, home.z), 0.9, member);
            member.taskState = "RESTING";
            return;
        }
        TribeNavigator.stop(villager, member);
        member.taskState = "RESTING";
        member.energy = Math.min(100, member.energy + 8);
        if (member.energy >= 90 && member.hunger > 20) {
            member.taskState = "IDLE";
        }
    }

    private static void workWithBlocks(ServerLevel level, Villager villager,
                                       TribeWorldData.MemberRecord member,
                                       TribeWorldData.TribeRecord home,
                                       TribeWorldData data, long now, boolean woodcutter) {
        if ("RETURNING".equals(member.taskState)) {
            returnResources(villager, member, home, data);
            return;
        }

        BlockPos target = member.hasTarget
                ? new BlockPos(member.targetX, member.targetY, member.targetZ)
                : findResource(level, villager, woodcutter);

        if (target == null || !level.hasChunkAt(target) || !isWantedResource(level.getBlockState(target), woodcutter)) {
            member.hasTarget = false;
            member.taskState = "IDLE";
            TribeNavigator.stop(villager, member);
            target = findResource(level, villager, woodcutter);
            if (target == null) {
                if (now % 80L == 0L) restAtCamp(villager, member, home);
                return;
            }
            member.targetX = target.getX();
            member.targetY = target.getY();
            member.targetZ = target.getZ();
            member.hasTarget = true;
        }

        member.taskState = "TO_WORK";
        if (villager.distanceToSqr(target.getX() + 0.5D, target.getY() + 0.5D, target.getZ() + 0.5D) > 4.0) {
            if ("IDLE".equals(member.navigationStatus) || "ARRIVED".equals(member.navigationStatus)
                    || now % 40L == 0L) {
                navigate(villager, target, 1.0 + member.level * 0.04, member);
            }
            return;
        }

        BlockState state = level.getBlockState(target);
        if (!isWantedResource(state, woodcutter)) {
            member.hasTarget = false;
            member.taskState = "IDLE";
            TribeNavigator.stop(villager, member);
            return;
        }

        TribeNavigator.stop(villager, member);
        if (woodcutter) {
            level.destroyBlock(target, false, villager);
            member.carriedWood = 4 + Math.min(2, member.level / 3);
        } else {
            if (state.getBlock() instanceof SweetBerryBushBlock) {
                level.setBlock(target, state.setValue(SweetBerryBushBlock.AGE, 1), 3);
            } else {
                level.destroyBlock(target, false, villager);
            }
            member.carriedFood = 3 + Math.min(2, member.level / 3);
        }

        member.energy = Math.max(0, member.energy - 14);
        member.taskState = "RETURNING";
        member.hasTarget = false;
        member.targetEntityUuid = "";
        navigate(villager, new BlockPos(home.x, home.y, home.z), 1.0, member);
    }

    private static BlockPos findResource(ServerLevel level, Villager villager, boolean woodcutter) {
        BlockPos origin = villager.blockPosition();
        BlockPos best = null;
        double bestDistance = Double.MAX_VALUE;
        int radius = 16;

        for (BlockPos cursor : BlockPos.betweenClosed(
                origin.getX() - radius, origin.getY() - 5, origin.getZ() - radius,
                origin.getX() + radius, origin.getY() + 10, origin.getZ() + radius)) {
            if (!level.hasChunkAt(cursor)) continue;
            BlockPos candidate = new BlockPos(cursor.getX(), cursor.getY(), cursor.getZ());
            if (!isWantedResource(level.getBlockState(candidate), woodcutter)) continue;
            double distance = origin.distSqr(candidate);
            if (distance < bestDistance) {
                best = candidate;
                bestDistance = distance;
            }
        }
        return best;
    }

    private static boolean isWantedResource(BlockState state, boolean woodcutter) {
        if (woodcutter) return state.is(BlockTags.LOGS);
        if (state.getBlock() instanceof SweetBerryBushBlock) {
            return state.getValue(SweetBerryBushBlock.AGE) >= 2;
        }
        return state.getBlock() instanceof CropBlock crop && crop.isMaxAge(state);
    }

    private static void returnResources(Villager villager, TribeWorldData.MemberRecord member,
                                        TribeWorldData.TribeRecord home, TribeWorldData data) {
        BlockPos camp = new BlockPos(home.x, home.y, home.z);
        if (villager.distanceToSqr(camp.getX() + 0.5D, camp.getY() + 0.5D, camp.getZ() + 0.5D) > 25.0) {
            if ("IDLE".equals(member.navigationStatus) || "ARRIVED".equals(member.navigationStatus)) {
                navigate(villager, camp, 1.0, member);
            }
            return;
        }
        TribeNavigator.stop(villager, member);
        data.depositWork(villager.getUUID(), member.carriedFood, member.carriedWood, 8 + member.level * 2);
    }

    private static void hunt(ServerLevel level, Villager villager,
                             TribeWorldData.MemberRecord member,
                             TribeWorldData.TribeRecord home,
                             TribeWorldData data, long now) {
        Animal target = null;
        if (!member.targetEntityUuid.isBlank()) {
            try {
                Entity current = level.getEntity(UUID.fromString(member.targetEntityUuid));
                if (current instanceof Animal animal && animal.isAlive()) target = animal;
            } catch (IllegalArgumentException ignored) {
                member.targetEntityUuid = "";
            }
        }

        if (target == null) {
            target = level.getEntitiesOfClass(Animal.class, villager.getBoundingBox().inflate(18.0),
                    animal -> animal.isAlive() && !animal.isBaby()).stream()
                    .min(Comparator.comparingDouble(villager::distanceToSqr)).orElse(null);
            if (target == null) {
                restAtCamp(villager, member, home);
                return;
            }
            member.targetEntityUuid = target.getUUID().toString();
        }

        member.taskState = "HUNTING";
        if (villager.distanceToSqr(target) > 4.0) {
            if ("IDLE".equals(member.navigationStatus) || "ARRIVED".equals(member.navigationStatus)
                    || now % 30L == 0L) {
                navigate(villager, target.blockPosition(), 1.05 + member.level * 0.03, member);
            }
            return;
        }

        TribeNavigator.stop(villager, member);
        if (now - member.lastActionTick >= 30L) {
            member.lastActionTick = now;
            villager.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
            target.hurt(level.damageSources().mobAttack(villager), 3.0F + member.level * 0.25F);
            member.energy = Math.max(0, member.energy - 5);
            if (!target.isAlive()) {
                data.addFood(6 + member.level, member.name + " добыл пищу на охоте.");
                member.xp += 12;
                if (member.xp >= member.level * 35) {
                    member.xp -= member.level * 35;
                    member.level++;
                    data.addEvent(member.name + " достиг уровня " + member.level + "!");
                }
                member.targetEntityUuid = "";
                member.taskState = "IDLE";
                TribeNavigator.stop(villager, member);
            }
        }
    }

    private static void guard(ServerLevel level, Villager villager,
                              TribeWorldData.MemberRecord member,
                              TribeWorldData.TribeRecord home,
                              TribeWorldData data, long now) {
        Monster threat = level.getEntitiesOfClass(Monster.class, villager.getBoundingBox().inflate(14.0),
                monster -> monster.isAlive()).stream()
                .min(Comparator.comparingDouble(villager::distanceToSqr)).orElse(null);
        if (threat == null) {
            restAtCamp(villager, member, home);
            return;
        }

        member.taskState = "GUARDING";
        if (villager.distanceToSqr(threat) > 4.0) {
            if ("IDLE".equals(member.navigationStatus) || "ARRIVED".equals(member.navigationStatus)
                    || now % 25L == 0L) {
                navigate(villager, threat.blockPosition(), 1.1 + member.level * 0.04, member);
            }
            return;
        }

        TribeNavigator.stop(villager, member);
        if (now - member.lastActionTick >= 25L) {
            member.lastActionTick = now;
            villager.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
            threat.hurt(level.damageSources().mobAttack(villager), 2.5F + member.level * 0.3F);
            member.energy = Math.max(0, member.energy - 4);
        }
    }

    private static void build(ServerLevel level, Villager villager,
                              TribeWorldData.MemberRecord member,
                              TribeWorldData.TribeRecord home,
                              TribeWorldData data) {
        if (home.wood < 32 || home.food < 8 || home.population < home.huts * 2) {
            restAtCamp(villager, member, home);
            return;
        }

        BlockPos site = findBuildSite(level, home);
        if (site == null) {
            restAtCamp(villager, member, home);
            return;
        }
        member.taskState = "BUILDING";
        if (villager.distanceToSqr(site.getX() + 0.5D, site.getY() + 0.5D, site.getZ() + 0.5D) > 5.0) {
            if ("IDLE".equals(member.navigationStatus) || "ARRIVED".equals(member.navigationStatus)) {
                navigate(villager, site, 0.95, member);
            }
            return;
        }

        TribeNavigator.stop(villager, member);
        placeHut(level, site);
        home.wood -= 32;
        home.food -= 8;
        home.huts++;
        home.level = 1 + Math.max(0, (home.huts - 2) / 2);
        home.strength += 5;
        member.xp += 24;
        if (member.xp >= member.level * 35) {
            member.xp -= member.level * 35;
            member.level++;
        }
        member.taskState = "IDLE";
        member.energy = Math.max(0, member.energy - 20);
        data.addEvent("Строитель " + member.name + " возвёл новый дом. Теперь жилищ: " + home.huts + ".");
        villager.getNavigation().stop();
    }

    private static BlockPos findBuildSite(ServerLevel level, TribeWorldData.TribeRecord home) {
        for (int attempt = 0; attempt < 8; attempt++) {
            int x = home.x + 7 + (home.huts - 1) * 6 + (attempt % 2) * 3;
            int z = home.z + 5 + (attempt / 2) * 5;
            int ground = level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z) - 1;
            BlockPos base = new BlockPos(x, ground + 1, z);
            if (isClearBuildSite(level, base)) return base;
        }
        return null;
    }

    private static boolean isClearBuildSite(ServerLevel level, BlockPos base) {
        for (int dx = 0; dx < 5; dx++) {
            for (int dz = 0; dz < 5; dz++) {
                BlockPos ground = base.offset(dx, -1, dz);
                if (!level.hasChunkAt(ground) || level.getBlockState(ground).isAir()
                        || level.getBlockState(ground).is(Blocks.WATER)
                        || level.getBlockState(ground).is(Blocks.LAVA)) return false;
                for (int dy = 0; dy <= 4; dy++) {
                    if (!level.getBlockState(base.offset(dx, dy, dz)).isAir()) return false;
                }
            }
        }
        return true;
    }

    private static void placeHut(ServerLevel level, BlockPos base) {
        for (int dx = 0; dx < 5; dx++) {
            for (int dz = 0; dz < 5; dz++) {
                level.setBlock(base.offset(dx, 0, dz), Blocks.OAK_PLANKS.defaultBlockState(), 3);
            }
        }

        for (int dy = 1; dy <= 3; dy++) {
            for (int edge = 0; edge < 5; edge++) {
                for (int side = 0; side < 4; side++) {
                    int x = side < 2 ? edge : (side == 2 ? 0 : 4);
                    int z = side < 2 ? (side == 0 ? 0 : 4) : edge;
                    if (dy <= 2 && side == 0 && edge == 2) continue;
                    if (dy <= 2 && side == 0 && edge == 2) continue;
                    BlockPos wall = base.offset(x, dy, z);
                    boolean corner = (x == 0 || x == 4) && (z == 0 || z == 4);
                    BlockState state = corner
                            ? Blocks.OAK_LOG.defaultBlockState().setValue(RotatedPillarBlock.AXIS, Direction.Axis.Y)
                            : Blocks.OAK_PLANKS.defaultBlockState();
                    level.setBlock(wall, state, 3);
                }
            }
        }

        for (int dx = 0; dx < 5; dx++) {
            for (int dz = 0; dz < 5; dz++) {
                level.setBlock(base.offset(dx, 4, dz), Blocks.OAK_PLANKS.defaultBlockState(), 3);
            }
        }
        level.setBlock(base.offset(2, 1, 0), Blocks.AIR.defaultBlockState(), 3);
        level.setBlock(base.offset(2, 2, 0), Blocks.AIR.defaultBlockState(), 3);
        level.setBlock(base.offset(2, 1, 4), Blocks.GLASS_PANE.defaultBlockState(), 3);
        level.setBlock(base.offset(2, 2, 4), Blocks.GLASS_PANE.defaultBlockState(), 3);
    }

    private static void navigate(Villager villager, BlockPos target, double speed,
                                 TribeWorldData.MemberRecord member) {
        TribeNavigator.moveTo(villager, target, speed, member);
    }
}
