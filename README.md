# Wild Tribes

Wild Tribes is a tribal survival and society simulation mod for **Minecraft 26.2 / NeoForge 26.2.0.95**.

## Current release candidate (0.5.0)

- Persistent world-level tribe data, a player tribe and eight rival tribes.
- Real villager workers with persistent profession, hunger, energy, experience, levels and work orders.
- Hunters pursue animals, gatherers harvest crops and berry bushes, woodcutters chop logs, guards attack monsters, and builders place physical huts.
- Workers carry resources back to camp, consume food and rest.
- Population growth can spawn real adult villager settlers; new settlers join the saved roster.
- Press **K** to open the management dashboard, recruit villagers, select workers and assign professions.
- Server-side NPC navigation prefers AI Pathfinder when installed; Wild Tribes' own incremental A* remains available as a fallback.
- Optional client Baritone integration controls the local player through the dashboard button. It is not required for NPC navigation.
- Rival tribes continue an abstract off-screen economy while their chunks are unloaded.
- The player world border is 750 x 750 blocks.

## NPC pathfinding

### Recommended: AI Pathfinder 1.1.1+mod

Wild Tribes can use [AI Pathfinder 1.1.1+mod](https://modrinth.com/datapack/pathfinding/version/YVDNpPMk) as its primary server-side navigation engine. It is a datapack/function-based NeoForge mod, not a Java library bundled into Wild Tribes.

Install the matching AI Pathfinder 1.1.1+mod release alongside Wild Tribes in the NeoForge environment running the world (for a dedicated server, install it on the server). Wild Tribes detects it automatically and sends navigation requests to its server-side API.

The bridge:
- suppresses vanilla Villager Brain goals only for recruited/registered tribe workers while they are controlled by Wild Tribes; ordinary villagers are not changed;
- sends workers to profession targets through AI Pathfinder;
- monitors real movement and route completion;
- retries a stalled route and switches to the built-in navigator if the external route cannot be used.

The compatibility resources for Minecraft 26.2 are included in Wild Tribes. AI Pathfinder itself is **not** bundled or shaded into the Wild Tribes JAR.

### Without AI Pathfinder

AI Pathfinder is optional. When it is absent, Wild Tribes uses its own incremental server-side A* pathfinder. Its search is budgeted across server ticks and supports diagonal movement, one-block climbs, controlled drops and swimming nodes. If the internal search cannot model an unusual block or movement situation, a final vanilla-navigation fallback is available.

The navigation stack is therefore:

1. AI Pathfinder, when installed and able to handle the route.
2. Wild Tribes' incremental A* when the external mod is absent or its route fails.
3. Vanilla navigation as a last resort for movement situations the internal path model cannot handle.

### Navigation scope and worker control

This is not a full port of every Baritone movement. NPCs do not yet mine through blocks, place bridges, perform long parkour jumps, or path through unloaded chunks. Searches and resource discovery are bounded to loaded areas; the built-in A* fallback searches a local radius around the worker.

To prevent two movement controllers from fighting, vanilla Brain behaviours are suppressed for villagers registered as Wild Tribes workers while they are under tribe control. Wild Tribes handles their jobs, needs and movement instead. Unrecruited villagers retain their normal AI.

The dashboard reports whether a worker is calculating a route, moving, arriving, using fallback navigation, or unable to find a route. The separate player-to-camp button still uses optional client Baritone; it moves the player, not NPCs.

## Verification

GitHub Actions runs:
- a build and metadata check for the packaged Wild Tribes JAR;
- a headless NeoForge server test with AI Pathfinder installed, asserting that a recruited-style Villager reaches the target through the external engine without triggering fallback;
- a second headless server test with AI Pathfinder deliberately absent, asserting that Wild Tribes' own A* reaches the target without relying on vanilla Villager navigation.

These are dedicated-server integration tests; they validate route movement and fallback selection, not every terrain, modded block or multiplayer scenario.

## Build

Requirements: Java 25.

Windows: `.\\gradlew.bat build`  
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
