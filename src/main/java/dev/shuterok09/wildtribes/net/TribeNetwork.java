package dev.shuterok09.wildtribes.net;

import java.util.Comparator;
import java.util.List;

import dev.shuterok09.wildtribes.TribeWorldData;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.npc.villager.Villager;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

public final class TribeNetwork {
    private TribeNetwork() {}

    public static void register(RegisterPayloadHandlersEvent event) {
        // TribePayload carries requests from the client (snapshot/recruit/assign)
        // and snapshots back from the server. Register both directions before the
        // physical client binds its handler in RegisterClientPayloadHandlersEvent.
        event.registrar("1").playBidirectional(
                TribePayload.TYPE,
                TribePayload.STREAM_CODEC,
                TribeNetwork::handleServer
        );
    }

    private static void handleServer(TribePayload payload, IPayloadContext context) {
        if (!(context.player() instanceof ServerPlayer player)) return;
        if (payload.data().length() > 4096) return;
        if (!(player.level() instanceof ServerLevel level)) return;

        TribeWorldData data = TribeWorldData.get(level.getServer());
        if (!data.isInitialized()) {
            context.reply(new TribePayload("snapshot", data.dashboardJson()));
            return;
        }

        String[] parts = payload.data().split("\\|", -1);
        switch (payload.kind()) {
            case "snapshot" -> { }
            case "recruit" -> recruit(player, level, data);
            case "assign" -> {
                if (parts.length >= 2) {
                    try {
                        assign(player, level, data, parts[0], Integer.parseInt(parts[1]));
                    } catch (NumberFormatException ignored) {
                        player.sendSystemMessage(Component.literal("Некорректный номер жителя."), true);
                    }
                }
            }
            default -> player.sendSystemMessage(Component.literal("Неизвестная команда Wild Tribes."), true);
        }
        context.reply(new TribePayload("snapshot", data.dashboardJson()));
    }

    private static void recruit(ServerPlayer player, ServerLevel level, TribeWorldData data) {
        Villager target = level.getEntitiesOfClass(Villager.class, player.getBoundingBox().inflate(12.0),
                villager -> !villager.isBaby() && data.findMember(villager.getUUID()) == null)
                .stream().min(Comparator.comparingDouble(v -> v.distanceToSqr(player))).orElse(null);
        if (target == null) {
            player.sendSystemMessage(Component.literal("Рядом нет свободного взрослого жителя."), true);
            return;
        }

        String name = target.getName().getString();
        if (!data.recruit(target.getUUID(), name)) {
            player.sendSystemMessage(Component.literal("Не хватает еды для вербовки (нужно 5)."), true);
            return;
        }
        target.setCustomName(Component.literal(name + " • Собиратель"));
        target.setCustomNameVisible(true);
        data.addEvent(name + " присоединился к племени.");
    }

    private static void assign(ServerPlayer player, ServerLevel level, TribeWorldData data, String job, int index) {
        List<String> jobs = List.of("hunter", "gatherer", "woodcutter", "guard", "builder");
        if (!jobs.contains(job)) return;

        TribeWorldData.MemberRecord member = data.getMemberAt(index);
        if (member == null) return;
        try {
            java.util.UUID uuid = java.util.UUID.fromString(member.uuid);
            if (!data.assignJob(uuid, job)) return;
            if (level.getEntity(uuid) instanceof Villager villager) {
                villager.setCustomName(Component.literal(member.name + " • " + displayJob(job)));
                villager.setCustomNameVisible(true);
            }
            data.addEvent(member.name + " назначен: " + displayJob(job) + ".");
        } catch (IllegalArgumentException ignored) {
            player.sendSystemMessage(Component.literal("Не удалось найти жителя."), true);
        }
    }

    private static String displayJob(String job) {
        return switch (job) {
            case "hunter" -> "Охотник";
            case "gatherer" -> "Собиратель";
            case "woodcutter" -> "Дровосек";
            case "guard" -> "Страж";
            case "builder" -> "Строитель";
            default -> job;
        };
    }
}
