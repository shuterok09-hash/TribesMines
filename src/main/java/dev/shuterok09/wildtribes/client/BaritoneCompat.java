package dev.shuterok09.wildtribes.client;

import net.minecraft.client.Minecraft;

/**
 * Optional bridge to the public Baritone API. Baritone controls the local
 * client player; recruited NPCs use server-side vanilla navigation instead.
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

            // Invoke through Baritone's public interface, not its implementation class.
            Class<?> providerApi = Class.forName("baritone.api.IBaritoneProvider");
            Object baritone = providerApi.getMethod("getPrimaryBaritone").invoke(provider);

            Class<?> baritoneApi = Class.forName("baritone.api.IBaritone");
            Object commandManager = baritoneApi.getMethod("getCommandManager").invoke(baritone);
            Class<?> commandApi = Class.forName("baritone.api.command.manager.ICommandManager");
            Object accepted = commandApi.getMethod("execute", String.class)
                    .invoke(commandManager, "goto " + x + " " + z);

            if (Boolean.TRUE.equals(accepted)) {
                Minecraft.getInstance().gui.setScreen(null);
                return true;
            }
            return false;
        } catch (ReflectiveOperationException | LinkageError exception) {
            return false;
        }
    }
}
