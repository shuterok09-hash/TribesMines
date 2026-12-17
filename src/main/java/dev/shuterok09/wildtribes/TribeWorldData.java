package dev.shuterok09.wildtribes;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Random;
import java.util.UUID;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.reflect.TypeToken;
import com.mojang.serialization.Codec;

import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

/**
 * Persistent world-level tribe state. Player villagers keep their individual
 * needs, profession, experience and current work order in this data file.
 */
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
    private int centerY;
    private int centerZ;
    private final List<TribeRecord> tribes = new ArrayList<>();
    private final List<String> recentEvents = new ArrayList<>();

    public static TribeWorldData get(MinecraftServer server) {
        return server.getDataStorage().computeIfAbsent(TYPE);
    }

    public boolean isInitialized() { return initialized; }
    public int getCenterX() { return centerX; }
    public int getCenterY() { return centerY; }
    public int getCenterZ() { return centerZ; }

    public TribeRecord getPlayerTribe() {
        return tribes.stream().filter(t -> t.playerTribe).findFirst().orElse(null);
    }

    public List<TribeRecord> getRankedTribes() {
        return tribes.stream().sorted(Comparator.comparingInt(TribeRecord::score).reversed()).toList();
    }

    public List<String> getRecentEvents() { return List.copyOf(recentEvents); }

    public void markChanged() { setDirty(); }

    public void initialize(ServerPlayer player) {
        if (initialized) return;
        centerX = player.blockPosition().getX();
        centerY = player.blockPosition().getY();
        centerZ = player.blockPosition().getZ();
        Random random = new Random(player.level().getSeed() ^ player.getUUID().getLeastSignificantBits());

        TribeRecord home = new TribeRecord("player", "Твоё племя", true, centerX, centerY, centerZ);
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
            TribeRecord rival = new TribeRecord("rival_" + (i + 1), names[i], false, x, centerY, z);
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

    /**
     * Registers a physically spawned settler after the daily population simulation
     * has earned a new resident. Population is already incremented by the growth
     * simulation; this method only attaches the new entity UUID to the tribe roster.
     */
    public boolean registerSettler(UUID uuid, String name) {
        TribeRecord home = getPlayerTribe();
        if (home == null || findMember(uuid) != null) return false;
        home.members.add(new MemberRecord(uuid.toString(), name, "gatherer"));
        setDirty();
        return true;
    }

    public boolean assignJob(UUID uuid, String job) {
        TribeRecord home = getPlayerTribe();
        if (home == null) return false;
        for (MemberRecord member : home.members) {
            if (member.uuid.equals(uuid.toString())) {
                TribeNavigator.stop(uuid, member);
                member.job = job;
                member.taskState = "IDLE";
                member.hasTarget = false;
                member.targetEntityUuid = "";
                setDirty();
                addEvent(member.name + " теперь работает: " + job + ".");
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

    public MemberRecord getMemberAt(int index) {
        TribeRecord home = getPlayerTribe();
        if (home == null || index < 0 || index >= home.members.size()) return null;
        return home.members.get(index);
    }

    public List<MemberRecord> getMembers() {
        TribeRecord home = getPlayerTribe();
        return home == null ? List.of() : List.copyOf(home.members);
    }

    public void depositWork(UUID uuid, int food, int wood, int experience) {
        TribeRecord home = getPlayerTribe();
        if (home == null) return;
        MemberRecord member = findMember(uuid);
        if (member == null) return;

        home.food += Math.max(0, food);
        home.wood += Math.max(0, wood);
        member.xp += Math.max(0, experience);
        while (member.xp >= member.level * 35) {
            member.xp -= member.level * 35;
            member.level++;
            addEvent(member.name + " достиг уровня " + member.level + "!");
        }
        member.energy = Math.max(0, member.energy - 8);
        member.taskState = "IDLE";
        member.hasTarget = false;
        member.targetEntityUuid = "";
        member.carriedFood = 0;
        member.carriedWood = 0;
        setDirty();
    }

    public void addFood(int amount, String event) {
        TribeRecord home = getPlayerTribe();
        if (home == null || amount <= 0) return;
        home.food += amount;
        if (event != null && !event.isBlank()) addEvent(event);
        setDirty();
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

    /**
     * The player's resources are now produced by loaded workers in the world.
     * Rival tribes still use an abstract off-screen economy so their settlements
     * continue to develop while the player is elsewhere.
     */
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
        TribeRecord home = getPlayerTribe();
        if (home != null) {
            int foodNeed = Math.max(1, home.members.size());
            if (home.food >= foodNeed) {
                home.food -= foodNeed;
            } else {
                for (MemberRecord member : home.members) {
                    member.hunger = Math.max(0, member.hunger - 20);
                }
                addEvent("В лагере заканчивается еда. Работникам нужна добыча.");
            }

            if (home.food >= 12 && home.population < home.huts * 3 && random.nextDouble() < 0.10) {
                home.population++;
                home.food -= 8;
                addEvent("В твоём племени появился новый житель.");
            }
        }

        for (TribeRecord tribe : tribes) {
            if (tribe.playerTribe) continue;

            int hunters = Math.max(1, tribe.population / 3);
            int gatherers = Math.max(1, tribe.population / 4);
            int woodcutters = Math.max(1, tribe.population / 4);
            int guards = Math.max(0, tribe.population - hunters - gatherers - woodcutters);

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

    public void addEvent(String event) {
        recentEvents.add(event);
        while (recentEvents.size() > 8) recentEvents.remove(0);
        setDirty();
    }

    public String dashboardJson() {
        JsonObject root = new JsonObject();
        TribeRecord home = getPlayerTribe();
        root.addProperty("initialized", initialized);
        root.addProperty("centerX", centerX);
        root.addProperty("centerY", centerY);
        root.addProperty("centerZ", centerZ);
        if (home != null) {
            root.addProperty("name", home.name);
            root.addProperty("population", home.population);
            root.addProperty("food", home.food);
            root.addProperty("wood", home.wood);
            root.addProperty("huts", home.huts);
            root.addProperty("level", home.level);

            JsonArray membersJson = new JsonArray();
            for (MemberRecord member : home.members) {
                JsonObject item = new JsonObject();
                item.addProperty("name", member.name);
                item.addProperty("job", member.job);
                item.addProperty("level", member.level);
                item.addProperty("xp", member.xp);
                item.addProperty("hunger", member.hunger);
                item.addProperty("energy", member.energy);
                item.addProperty("task", member.taskState);
                item.addProperty("navigation", member.navigationStatus);
                item.addProperty("pathIndex", member.navigationIndex);
                item.addProperty("pathLength", member.navigationLength);
                membersJson.add(item);
            }
            root.add("members", membersJson);
        }

        JsonArray rankings = new JsonArray();
        for (TribeRecord tribe : getRankedTribes()) {
            JsonObject item = new JsonObject();
            item.addProperty("name", tribe.name);
            item.addProperty("population", tribe.population);
            item.addProperty("level", tribe.level);
            item.addProperty("isPlayer", tribe.playerTribe);
            rankings.add(item);
        }
        root.add("rankings", rankings);

        JsonArray events = new JsonArray();
        for (String event : recentEvents) events.add(event);
        root.add("events", events);
        return GSON.toJson(root);
    }

    private String toJson() {
        SaveState state = new SaveState();
        state.initialized = initialized;
        state.lastSimulatedDay = lastSimulatedDay;
        state.centerX = centerX;
        state.centerY = centerY;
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
            data.centerY = state.centerY;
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
        int centerY;
        int centerZ;
        List<TribeRecord> tribes = new ArrayList<>();
        List<String> recentEvents = new ArrayList<>();
    }

    public static final class TribeRecord {
        public String id;
        public String name;
        public boolean playerTribe;
        public String biome = "jungle";
        public int x, y, z;
        public int population = 1, food, wood, huts = 1, level = 1, strength = 2;
        public double aggression;
        public List<MemberRecord> members = new ArrayList<>();

        public TribeRecord() {}
        TribeRecord(String id, String name, boolean playerTribe, int x, int y, int z) {
            this.id=id; this.name=name; this.playerTribe=playerTribe;
            this.x=x; this.y=y; this.z=z;
        }
        public int score() { return population * 4 + level * 10 + wood / 4 + food / 8 + strength; }
    }

    public static final class MemberRecord {
        public String uuid, name, job;
        public String taskState = "IDLE";
        public String targetEntityUuid = "";
        public int level = 1, xp;
        public int hunger = 100, energy = 100;
        public int targetX, targetY, targetZ;
        public boolean hasTarget;
        public int carriedFood, carriedWood;
        public long nextNeedTick, lastActionTick;
        public transient String navigationStatus = "IDLE";
        public transient int navigationIndex, navigationLength;

        public MemberRecord() {}
        MemberRecord(String uuid, String name, String job) {
            this.uuid=uuid; this.name=name; this.job=job;
        }
    }
}
