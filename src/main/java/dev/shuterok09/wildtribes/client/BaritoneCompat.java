package dev.shuterok09.wildtribes.client;

import net.minecraft.client.Minecraft;

/**
 * Optional bridge to Baritone. No compile-time dependency is required, so the
 * mod remains loadable without Baritone. Baritone controls the local player,
 * never the world NPCs; those use server-side vanilla PathNavigation.
 */
public final class BaritoneCompat {
    private BaritoneCompat() {}

    public static boolean isAvailable() {
        try {
            Class.forName("baritone.api.BaritoneAPI");
            return true;
        } catch (ClassNotFoundException | LinkageError exception) {
            return false;
        }
    }

    public static boolean goTo(int x, int z) {
        try {
            Class<?> apiClass = Class.forName("baritone.api.BaritoneAPI");
            Object provider = apiClass.getMethod("getProvider").invoke(null);
            Object baritone = provider.getClass().getMethod("getPrimaryBaritone").invoke(provider);

            Class<?> baritoneApi = Class.forName("baritone.api.IBaritone");
            Object commandManager = baritoneApi.getMethod("getCommandManager").invoke(baritone);
            Class<?> commandApi = Class.forName("baritone.api.command.manager.ICommandManager");
            Object accepted = commandApi.getMethod("execute", String.class)
                    .invoke(commandManager, "goto " + x + " " + z);

            Minecraft.getInstance().gui.setScreen(null);
            return Boolean.TRUE.equals(accepted);
        } catch (ReflectiveOperationException | LinkageError exception) {
            return false;
        }
    }
}
