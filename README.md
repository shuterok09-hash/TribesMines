# Wild Tribes

Wild Tribes is a single-player tribal survival and society simulation mod for Minecraft 26.2 / NeoForge.

## Current milestone (0.1.0)

- Persistent world-level tribe data.
- One player tribe and eight rival tribes.
- Rival tribes simulate food, wood, population, huts, strength, and occasional raids even while their chunks are unloaded.
- The /tribes start command creates the simulation and applies a 750 x 750 vanilla world border centered on the player.
- The /tribes status command shows population, resources, ranking, and recent events.
- The /tribes recruit command recruits the nearest adult vanilla villager for 5 food.
- The /tribes job command assigns a role to the nearest recruited villager.
- Recruited villagers are tracked by UUID and removed from the roster when they die.

## Build

Requirements: Java 25. On Windows run .\gradlew.bat build. On Linux/macOS run ./gradlew build.
The jar is produced in build/libs/.

## In-game quick start

1. Create a new world.
2. Run /tribes start.
3. Bring a vanilla adult villager close and run /tribes recruit.
4. Assign the nearest recruited villager a role with /tribes job hunter.
5. Run /tribes status to view your settlement and rival standings.

The world border is currently a vanilla world border, not a physical bedrock wall. Physical walls, biome-aware settlement placement, actual work-site AI, construction plans, diplomacy, and advanced NPC pathfinding are planned for later milestones.

## Technical direction

- Native NeoForge saved data for persistence.
- Server-side simulation for unloaded rival settlements.
- Vanilla villager entities for the first playable slice.
- A modular NPC brain/navigation layer will be introduced after the foundation is verified.
