# Wild Tribes

Wild Tribes is a single-player tribal survival and society simulation mod for Minecraft 26.2 / NeoForge.

## Current development build (0.3.0)

The 0.2.0 worker and management GUI milestone is under CI validation.

- Persistent world-level tribe data.
- One player tribe and eight rival tribes with off-screen economic simulation, population growth, huts and occasional raids.
- Population growth now creates real villager settlers near camp. Recruited and newly born villagers have persistent professions, individual hunger, stamina, experience, levels and work states.
- Hunters pursue animals, gatherers harvest mature crops and berry bushes, woodcutters chop nearby logs, guards attack nearby monsters, and builders spend stored supplies to place a physical hut.
- Workers use real server-side Minecraft path navigation and return collected resources to the camp.
- Press K to open the tribe dashboard. Select a villager and assign a role, recruit a nearby villager, inspect XP and needs, or refresh the settlement view.
- Optional Baritone integration: the dashboard's “К лагерю (Baritone)” button sends the local player to the camp if Baritone is installed. Baritone is not required for NPC logic.
- Rival tribes continue evolving while their chunks are unloaded.
- The player world border is 750 x 750 blocks.

## Baritone

For the optional player-navigation button, install the NeoForge build of Baritone 1.19.0 for Minecraft 26.2. Baritone controls the client player; recruited NPCs deliberately use the server's own navigation so they work in single-player, dedicated servers and without Baritone installed.

## Build

Requirements: Java 25.

Windows: run .\gradlew.bat build
Linux/macOS: run ./gradlew build

The jar is produced in build/libs/.

## In-game quick start

1. Create a new world and run /tribes start.
2. Bring a vanilla adult villager close and run /tribes recruit or press K and click “Завербовать жителя”.
3. Press K, select a worker and assign builder, woodcutter, gatherer, hunter or guard.
4. Keep food in stock. Workers eat, rest and return resources to camp.
5. Use /tribes status to view the rival ranking and events.

## Current limitations

This is an early simulation milestone. Villager work searches a limited area around the NPC and uses vanilla pathfinding. The builder places a simple starter hut rather than a full blueprint system. Rival tribes still use an abstract off-screen simulation rather than fully spawned NPCs. Advanced diplomacy, family trees, a technology tree, biome-specific buildings and long-range colony logistics are future milestones.
