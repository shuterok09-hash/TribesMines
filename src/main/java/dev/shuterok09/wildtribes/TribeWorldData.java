package dev.shuterok09.wildtribes;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Random;
import java.util.UUID;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import com.google.gson.reflect.TypeToken;
import com.mojang.serialization.Codec;

import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

public final class TribeWorldData extends SavedData {
    private static final Gson GSON = new GsonBuilder().create();
    private static final Type STATE_TYPE = new TypeToken<SaveState>() {}.getType();

    public static final Codec<TribeWorldData> CODEC =
            Codec.STRING.xmap(TribeWorldData::fromJson, TribeWorldData::toJson);
    public static final SavedDataType<TribeWorldData> TYPE = new SavedDataType<>(
            Identifier.fromNamespaceAndPath(WildTribes.MOD_ID, "world_tribes"),
            TribeWorldData::new, CODEC, null
    );

    private boolean initialized;
    private long lastSimulatedDay;
    private int centerX;
    private int centerZ;
    private final List<TribeRecord> tribes = new ArrayList<>();
    private final List<String> recentEvents = new ArrayList<>();

    public static TribeWorldData get(MinecraftServer server) {
        return server.getDataStorage().computeIfAbsent(TYPE);
    }

    public boolean isInitialized() { return initialized; }

    public TribeRecord getPlayerTribe() {
        return tribes.stream().filter(t -> t.playerTribe).findFirst().orElse(null);
    }

    public List<TribeRecord> getRankedTribes() {
        return tribes.stream().sorted(Comparator.comparingInt(TribeRecord::score).reversed()).toList();
    }

    public List<String> getRecentEvents() { return List.copyOf(recentEvents); }

    public void initialize(ServerPlayer player) {
        if (initialized) return;
        centerX = player.blockPosition().getX();
        centerZ = player.blockPosition().getZ();
        Random random = new Random(player.level().getSeed() ^ player.getUUID().getLeastSignificantBits());

        TribeRecord home = new TribeRecord("player", "Твоё племя", true, centerX, centerZ);
        home.population = 1;
        home.food = 36;
        home.wood = 14;
        home.huts = 1;
        home.aggression = 0.15;
        tribes.add(home);

        String[] names = {
                "Каменный Клык", "Тихие Камыши", "Красные Лианы", "Чёрная Вода",
                "Сломанное Копьё", "Лесные Тени", "Глиняный Берег", "Старый Корень"
        };
        for (int i = 0; i < names.length; i++) {
            double angle = (Math.PI * 2.0 * i / names.length) + random.nextDouble() * 0.35;
            int distance = 115 + random.nextInt(175);
            int x = centerX + (int) Math.round(Math.cos(angle) * distance);
            int z = centerZ + (int) Math.round(Math.sin(angle) * distance);
            TribeRecord rival = new TribeRecord("rival_" + (i + 1), names[i], false, x, z);
            rival.population = 5 + random.nextInt(6);
            rival.food = 30 + random.nextInt(45);
            rival.wood = 18 + random.nextInt(32);
            rival.huts = 2 + random.nextInt(2);
            rival.aggression = 0.15 + random.nextDouble() * 0.75;
            rival.biome = (i % 2 == 0) ? "jungle" : "swamp";
            tribes.add(rival);
        }
        initialized = true;
        lastSimulatedDay = player.level().getLevelData().getGameTime() / 24000L;
        addEvent("Твоё племя основало первый лагерь.");
        setDirty();
    }

    public boolean recruit(UUID uuid, String name) {
        TribeRecord home = getPlayerTribe();
        if (home == null || home.food < 5) return false;
        if (home.members.stream().anyMatch(m -> m.uuid.equals(uuid.toString()))) return false;
        home.food -= 5;
        home.population++;
        home.members.add(new MemberRecord(uuid.toString(), name, "gatherer"));
        addEvent(name + " присоединился к твоему племени.");
        setDirty();
        return true;
    }

    public boolean assignJob(UUID uuid, String job) {
        TribeRecord home = getPlayerTribe();
        if (home == null) return false;
        for (MemberRecord member : home.members) {
            if (member.uuid.equals(uuid.toString())) {
                member.job = job;
                setDirty();
                return true;
            }
        }
        return false;
    }

    public MemberRecord findMember(UUID uuid) {
        TribeRecord home = getPlayerTribe();
        if (home == null) return null;
        return home.members.stream().filter(m -> m.uuid.equals(uuid.toString())).findFirst().orElse(null);
    }

    public void removeMember(UUID uuid) {
        TribeRecord home = getPlayerTribe();
        if (home == null) return;
        if (home.members.removeIf(m -> m.uuid.equals(uuid.toString()))) {
            home.population = Math.max(1, home.population - 1);
            addEvent("Один из жителей твоего племени погиб.");
            setDirty();
        }
    }

    public void simulateUntilDay(long currentDay, long worldSeed) {
        if (!initialized || currentDay <= lastSimulatedDay) return;
        long elapsed = currentDay - lastSimulatedDay;
        int steps = (int) Math.min(elapsed, 28);
        for (int i = 0; i < steps; i++) {
            simulateOneDay(new Random(worldSeed ^ (lastSimulatedDay + i * 31L)));
        }
        lastSimulatedDay = currentDay;
        setDirty();
    }

    private void simulateOneDay(Random random) {
        for (TribeRecord tribe : tribes) {
            int hunters;
            int gatherers;
            int woodcutters;
            int guards;
            if (tribe.playerTribe) {
                hunters = countJob(tribe, "hunter");
                gatherers = countJob(tribe, "gatherer");
                woodcutters = countJob(tribe, "woodcutter");
                guards = countJob(tribe, "guard");
            } else {
                hunters = Math.max(1, tribe.population / 3);
                gatherers = Math.max(1, tribe.population / 4);
                woodcutters = Math.max(1, tribe.population / 4);
                guards = Math.max(0, tribe.population - hunters - gatherers - woodcutters);
            }

            int foodProduced = hunters * 3 + gatherers * 2;
            tribe.food = Math.max(0, tribe.food + foodProduced - tribe.population);
            tribe.wood += woodcutters * 2;

            if (tribe.food >= tribe.population * 4 && tribe.population < tribe.huts * 4
                    && random.nextDouble() < 0.28) {
                tribe.population++;
                tribe.food -= 4;
                addEvent(tribe.name + " увеличило население.");
            } else if (tribe.food == 0 && tribe.population > 1 && random.nextDouble() < 0.32) {
                tribe.population--;
                addEvent("В племени «" + tribe.name + "» не хватило еды.");
            }

            if (tribe.wood >= 18 && tribe.population >= tribe.huts * 3 && random.nextDouble() < 0.12) {
                tribe.wood -= 18;
                tribe.huts++;
                addEvent("Племя «" + tribe.name + "» построило новое жилище.");
            }
            tribe.level = 1 + Math.max(0, (tribe.huts - 2) / 2);
            tribe.strength = tribe.population * 2 + guards * 3 + tribe.level * 2;
        }

        List<TribeRecord> rivals = tribes.stream().filter(t -> !t.playerTribe).toList();
        for (TribeRecord attacker : rivals) {
            if (random.nextDouble() > attacker.aggression * 0.012) continue;
            TribeRecord target = rivals.stream().filter(t -> t != attacker)
                    .min(Comparator.comparingDouble(t -> Math.hypot(t.x - attacker.x, t.z - attacker.z)))
                    .orElse(null);
            if (target != null && attacker.strength > target.strength + 4 && target.food > 0) {
                int stolen = Math.min(target.food, 4 + random.nextInt(8));
                target.food -= stolen;
                attacker.food += stolen;
                addEvent("«" + attacker.name + "» совершило набег на «" + target.name + "».");
            }
        }
        while (recentEvents.size() > 8) recentEvents.remove(0);
    }

    private int countJob(TribeRecord tribe, String job) {
        return (int) tribe.members.stream().filter(m -> job.equals(m.job)).count();
    }

    private void addEvent(String event) {
        recentEvents.add(event);
        while (recentEvents.size() > 8) recentEvents.remove(0);
    }

    private String toJson() {
        SaveState state = new SaveState();
        state.initialized = initialized;
        state.lastSimulatedDay = lastSimulatedDay;
        state.centerX = centerX;
        state.centerZ = centerZ;
        state.tribes = tribes;
        state.recentEvents = recentEvents;
        return GSON.toJson(state);
    }

    private static TribeWorldData fromJson(String json) {
        TribeWorldData data = new TribeWorldData();
        if (json == null || json.isBlank()) return data;
        try {
            SaveState state = GSON.fromJson(json, STATE_TYPE);
            if (state == null) return data;
            data.initialized = state.initialized;
            data.lastSimulatedDay = state.lastSimulatedDay;
            data.centerX = state.centerX;
            data.centerZ = state.centerZ;
            if (state.tribes != null) data.tribes.addAll(state.tribes);
            if (state.recentEvents != null) data.recentEvents.addAll(state.recentEvents);
        } catch (JsonParseException exception) {
            WildTribes.LOGGER.error("Could not read Wild Tribes saved data.", exception);
        }
        return data;
    }

    private static final class SaveState {
        boolean initialized;
        long lastSimulatedDay;
        int centerX;
        int centerZ;
        List<TribeRecord> tribes = new ArrayList<>();
        List<String> recentEvents = new ArrayList<>();
    }

    public static final class TribeRecord {
        public String id;
        public String name;
        public boolean playerTribe;
        public String biome = "jungle";
        public int x, z, population = 1, food, wood, huts = 1, level = 1, strength = 2;
        public double aggression;
        public List<MemberRecord> members = new ArrayList<>();
        public TribeRecord() {}
        TribeRecord(String id, String name, boolean playerTribe, int x, int z) {
            this.id=id; this.name=name; this.playerTribe=playerTribe; this.x=x; this.z=z;
        }
        public int score() { return population * 4 + level * 10 + wood / 4 + food / 8 + strength; }
    }

    public static final class MemberRecord {
        public String uuid, name, job;
        public MemberRecord() {}
        MemberRecord(String uuid, String name, String job) { this.uuid=uuid; this.name=name; this.job=job; }
    }
}
