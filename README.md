# Wild Tribes

Wild Tribes is a tribal survival and society simulation mod for Minecraft 26.2 / NeoForge.

## Current development build (0.4.0)

- Persistent world-level tribe data, a player tribe and eight rival tribes.
- Real villager workers with persistent profession, hunger, energy, experience, levels and work orders.
- Hunters pursue animals, gatherers harvest crops and berry bushes, woodcutters chop logs, guards attack monsters, and builders place physical huts.
- Workers carry resources back to camp, consume food and rest.
- Population growth can spawn real adult villager settlers; new settlers join the saved roster.
- Press **K** to open the management dashboard, recruit villagers, select workers and assign professions.
- Optional client Baritone integration still controls the local player through the dashboard button. It is not required for NPC navigation.
- Rival tribes continue an abstract off-screen economy while their chunks are unloaded.
- The player world border is 750 x 750 blocks.

## Server-side A* navigation for NPCs

Wild Tribes 0.4.0 introduces its own server-side, Baritone-style pathfinder for recruited and spawned villagers. It is an independent implementation inspired by the architecture and capabilities of [Baritone Server](https://github.com/Nano112/baritone-server), not a direct dependency on that Fabric mod.

The navigator uses an incremental A* search with a shared per-tick work budget. It plans diagonal movement, one-block climbs, controlled drops, and swimming nodes; checks entity clearance, floor support, loaded chunks and common hazards; then drives the villager through waypoints with MoveControl and JumpControl. If a route stalls, it replans and can fall back to vanilla navigation for unusual blocks.

Pathfinding is server-side and does not require the player to install Baritone. The dashboard reports whether a worker is calculating a route, moving along A*, using fallback navigation, or unable to find a route. The separate player-to-camp button still uses the optional client Baritone mod.

### Navigation scope

This is a Baritone-style foundation, not a complete port of every Baritone movement. Workers do not yet mine through blocks, place bridges, perform long parkour jumps, or path through unloaded chunks. Searches are bounded around the worker and are processed incrementally on the server thread to keep tick cost predictable. Resource discovery and work-site selection are still local to loaded areas.

## Build

Requirements: Java 25.

Windows: `.gradlew.bat build`  
Linux/macOS: `./gradlew build`

The jar is produced in `build/libs/`.

## In-game quick start

1. Create a new world and run `/tribes start`.
2. Bring an adult vanilla villager close and run `/tribes recruit` or press **K** and click **Завербовать жителя**.
3. Press **K**, select a worker and assign builder, woodcutter, gatherer, hunter or guard.
4. Keep food in stock. Workers eat, rest and return resources to camp.
5. Use `/tribes status` to view the rival ranking and events.

## Current limitations

This remains an early simulation milestone. Villager work searches a limited loaded area, and the builder currently places a simple starter hut rather than following a full blueprint system. Newly spawned settlers are adults rather than babies that grow up. Rival tribes still use an abstract off-screen simulation rather than fully spawned NPC settlements. Diplomacy, family trees, technology, biome-specific buildings and long-range colony logistics are future milestones.
