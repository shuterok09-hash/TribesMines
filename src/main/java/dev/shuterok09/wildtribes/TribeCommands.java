package dev.shuterok09.wildtribes;

import java.util.Comparator;
import java.util.List;
import java.util.Map;

import net.minecraft.core.BlockPos;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.server.permissions.PermissionCheck;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

public final class TribeCommands {
    public static final String MEMBER_TAG = "wildtribes_member";
    public static final String JOB_TAG_PREFIX = "wildtribes_job_";
    private static final List<String> JOBS = List.of("hunter", "gatherer", "woodcutter", "guard", "builder");
    private static final Map<String, String> JOB_NAMES = Map.of(
            "hunter", "Охотник", "gatherer", "Собиратель",
            "woodcutter", "Дровосек", "guard", "Страж", "builder", "Строитель"
    );

    @net.neoforged.bus.api.SubscribeEvent
    public void registerCommands(RegisterCommandsEvent event) {
        CommandDispatcher<CommandSourceStack> dispatcher = event.getDispatcher();
        dispatcher.register(Commands.literal("tribes")
                .then(Commands.literal("start").executes(c -> start(c.getSource())))
                .then(Commands.literal("status").executes(c -> status(c.getSource())))
                .then(Commands.literal("recruit").executes(c -> recruit(c.getSource())))
                .then(Commands.literal("job").then(Commands.argument("job", StringArgumentType.word())
                        .suggests((c, b) -> SharedSuggestionProvider.suggest(JOBS, b))
                        .executes(c -> assignJob(c.getSource(), StringArgumentType.getString(c, "job")))))
                .then(Commands.literal("debug").requires(Commands.hasPermission(
                        new PermissionCheck.Require(Permissions.COMMANDS_GAMEMASTER)))
                        .then(Commands.literal("pathfinder").executes(c -> debugPathfinder(c.getSource()))))
                .then(Commands.literal("help").executes(c -> help(c.getSource()))));
    }

    private int start(CommandSourceStack source) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        ServerLevel level = player.level();
        TribeWorldData data = TribeWorldData.get(level.getServer());
        if (data.isInitialized()) {
            source.sendFailure(Component.literal("Племена уже созданы. Используй /tribes status."));
            return 0;
        }
        data.initialize(player);
        level.getWorldBorder().setCenter(player.getX(), player.getZ());
        level.getWorldBorder().setSize(750.0);
        level.getWorldBorder().setWarningBlocks(12);
        source.sendSuccess(() -> Component.literal("§aТвоё племя основано! Вокруг тебя появились 8 других племён. Граница — 750×750."), false);
        source.sendSuccess(() -> Component.literal("§7Подойди к деревенскому жителю и используй §f/tribes recruit§7."), false);
        return 1;
    }

    private int status(CommandSourceStack source) {
        TribeWorldData data = TribeWorldData.get(source.getServer());
        if (!data.isInitialized()) {
            source.sendFailure(Component.literal("Мир племён ещё не создан. Напиши /tribes start."));
            return 0;
        }
        TribeWorldData.TribeRecord home = data.getPlayerTribe();
        if (home == null) return 0;
        source.sendSuccess(() -> Component.literal("§6§lWILD TRIBES — Сводка племени"), false);
        source.sendSuccess(() -> Component.literal("§e" + home.name + " §7| Население: §f" + home.population + " §7| Уровень: §f" + home.level), false);
        source.sendSuccess(() -> Component.literal("§7Еда: §f" + home.food + " §7| Древесина: §f" + home.wood + " §7| Жилища: §f" + home.huts), false);
        source.sendSuccess(() -> Component.literal("§6Рейтинг племён:"), false);
        int rank = 1;
        for (TribeWorldData.TribeRecord tribe : data.getRankedTribes()) {
            String prefix = tribe.playerTribe ? "§a▶ " : "§7";
            String line = prefix + rank + ". " + tribe.name + " §8— §fур. " + tribe.level + " §8| §f" + tribe.population + " жителей";
            source.sendSuccess(() -> Component.literal(line), false);
            rank++;
        }
        List<String> events = data.getRecentEvents();
        if (!events.isEmpty()) {
            source.sendSuccess(() -> Component.literal("§6Последние события:"), false);
            for (String event : events) source.sendSuccess(() -> Component.literal("§8• §7" + event), false);
        }
        source.sendSuccess(() -> Component.literal("§7Жителей твоего племени: §f" + home.members.size() + "§7. Вербовка стоит 5 еды."), false);
        return 1;
    }

    private int recruit(CommandSourceStack source) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        ServerLevel level = player.level();
        TribeWorldData data = TribeWorldData.get(level.getServer());
        if (!data.isInitialized()) {
            source.sendFailure(Component.literal("Сначала создай племя: /tribes start."));
            return 0;
        }
        Villager villager = level.getEntitiesOfClass(Villager.class, player.getBoundingBox().inflate(12.0),
                v -> !v.isBaby() && data.findMember(v.getUUID()) == null).stream()
                .min(Comparator.comparingDouble(v -> v.distanceToSqr(player))).orElse(null);
        if (villager == null) {
            source.sendFailure(Component.literal("Рядом нет свободного взрослого жителя."));
            return 0;
        }
        String name = villager.getName().getString();
        if (!data.recruit(villager.getUUID(), name)) {
            source.sendFailure(Component.literal("Не хватает еды для вербовки (нужно 5)."));
            return 0;
        }
                villager.setCustomName(Component.literal(name + " • Собиратель"));
        villager.setCustomNameVisible(true);
        source.sendSuccess(() -> Component.literal("§a" + name + " присоединился к племени и стал собирателем!"), false);
        return 1;
    }

    private int assignJob(CommandSourceStack source, String job) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        if (!JOBS.contains(job)) {
            source.sendFailure(Component.literal("Доступно: hunter, gatherer, woodcutter, guard."));
            return 0;
        }
        ServerPlayer player = source.getPlayerOrException();
        ServerLevel level = player.level();
        TribeWorldData data = TribeWorldData.get(level.getServer());
        Villager villager = level.getEntitiesOfClass(Villager.class, player.getBoundingBox().inflate(24.0),
                v -> data.findMember(v.getUUID()) != null).stream()
                .min(Comparator.comparingDouble(v -> v.distanceToSqr(player))).orElse(null);
        if (villager == null) {
            source.sendFailure(Component.literal("Рядом нет жителя твоего племени."));
            return 0;
        }
        if (!data.assignJob(villager.getUUID(), job)) {
            source.sendFailure(Component.literal("Не удалось обновить работу жителя."));
            return 0;
        }
                TribeWorldData.MemberRecord member = data.findMember(villager.getUUID());
        String display = (member == null ? villager.getName().getString() : member.name) + " • " + JOB_NAMES.get(job);
        villager.setCustomName(Component.literal(display));
        villager.setCustomNameVisible(true);
        source.sendSuccess(() -> Component.literal("§a" + display + " — работа назначена."), false);
        return 1;
    }

    /**
     * Operator-only integration probe. It exercises the exact navigator used
     * by tribe workers without adding a world scan or an always-on test hook.
     * The command is intentionally omitted from /tribes help.
     */
    private int debugPathfinder(CommandSourceStack source) {
        ServerLevel level = source.getServer().overworld();
        List<Villager> probes = level.getEntitiesOfClass(Villager.class,
                new AABB(-64.0, 0.0, -64.0, 64.0, 256.0, 64.0),
                v -> v.getCustomName() != null
                        && v.getCustomName().getString().contains("WildTribesPathfinderProbe"));
        if (probes.isEmpty()) {
            source.sendFailure(Component.literal("Не найден WildTribesPathfinderProbe в тестовой зоне."));
            return 0;
        }

        // Give each probe a parallel lane so routes test concurrency without
        // making villagers compete for the same final block.
        for (Villager villager : probes) {
            AiPathfinderCompat.trackIntegrationProbe(villager.getUUID());
            TribeWorldData.MemberRecord probe = new TribeWorldData.MemberRecord(
                    villager.getUUID().toString(), "AI Pathfinder integration probe", "gatherer");
            BlockPos target = new BlockPos(
                    villager.blockPosition().getX() + 6,
                    villager.blockPosition().getY(),
                    villager.blockPosition().getZ());
            TribeNavigator.moveTo(villager, target, 1.0D, probe);
        }

        int count = probes.size();
        boolean external = AiPathfinderCompat.isAvailable();
        source.sendSuccess(() -> Component.literal(
                "AI Pathfinder probe запущен для " + count + " NPC. Внешний движок: " + external), false);
        return count;
    }

    private int help(CommandSourceStack source) {
        source.sendSuccess(() -> Component.literal("§6WILD TRIBES — команды"), false);
        source.sendSuccess(() -> Component.literal("§e/tribes start §7— основать племя и установить границу 750×750."), false);
        source.sendSuccess(() -> Component.literal("§e/tribes status §7— состояние племён и рейтинг."), false);
        source.sendSuccess(() -> Component.literal("§e/tribes recruit §7— завербовать ближайшего жителя за 5 еды."), false);
        source.sendSuccess(() -> Component.literal("§e/tribes job hunter|gatherer|woodcutter|guard|builder §7— назначить работу."), false);
        return 1;
    }
}
