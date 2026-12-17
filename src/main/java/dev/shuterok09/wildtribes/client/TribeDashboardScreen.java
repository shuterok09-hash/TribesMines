package dev.shuterok09.wildtribes.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import dev.shuterok09.wildtribes.net.TribePayload;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;

public final class TribeDashboardScreen extends Screen {
    private static String snapshot = "{}";
    private JsonObject state = new JsonObject();
    private int selectedMember = -1;
    private String notice = "Загружаем данные племени...";

    public TribeDashboardScreen() {
        super(Component.literal("Wild Tribes — Управление племенем"));
        applySnapshot(snapshot);
    }

    public static void acceptSnapshot(String json) {
        snapshot = json == null ? "{}" : json;
        Minecraft.getInstance().execute(() -> {
            if (Minecraft.getInstance().gui.screen() instanceof TribeDashboardScreen screen) {
                screen.applySnapshot(snapshot);
                screen.rebuildWidgets();
            }
        });
    }

    private void applySnapshot(String json) {
        try {
            state = JsonParser.parseString(json).getAsJsonObject();
            notice = state.has("initialized") && state.get("initialized").getAsBoolean()
                    ? "Поселение синхронизировано" : "Сначала создай племя: /tribes start";
        } catch (RuntimeException exception) {
            state = new JsonObject();
            notice = "Не удалось прочитать данные мира";
        }
    }

    @Override
    protected void init() {
        int left = width / 2 - 150;
        int top = height / 2 - 92;

        addRenderableWidget(Button.builder(Component.literal("Обновить"), b -> request("snapshot", ""))
                .bounds(left + 158, top - 28, 82, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Завербовать жителя"), b -> request("recruit", ""))
                .bounds(left + 76, top + 152, 146, 20).build());
        addRenderableWidget(Button.builder(Component.literal("К лагерю (Baritone)"), b -> goToCamp())
                .bounds(left - 148, top + 152, 142, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Закрыть"), b -> onClose())
                .bounds(left + 230, top + 152, 70, 20).build());

        addRenderableWidget(Button.builder(Component.literal("Охотник"), b -> assign("hunter"))
                .bounds(left + 154, top + 6, 90, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Собиратель"), b -> assign("gatherer"))
                .bounds(left + 154, top + 30, 90, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Дровосек"), b -> assign("woodcutter"))
                .bounds(left + 154, top + 54, 90, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Страж"), b -> assign("guard"))
                .bounds(left + 154, top + 78, 90, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Строитель"), b -> assign("builder"))
                .bounds(left + 154, top + 102, 90, 20).build());

        JsonArray members = state.has("members") && state.get("members").isJsonArray()
                ? state.getAsJsonArray("members") : new JsonArray();
        int listTop = top + 6;
        int count = Math.min(5, members.size());
        for (int i = 0; i < count; i++) {
            final int index = i;
            JsonObject member = members.get(i).getAsJsonObject();
            String name = member.get("name").getAsString();
            String job = member.get("job").getAsString();
            addRenderableWidget(Button.builder(Component.literal((selectedMember == i ? "» " : "") + name + " · " + job),
                            b -> { selectedMember = index; rebuildWidgets(); })
                    .bounds(left - 148, listTop + i * 27, 142, 22).build());
        }
    }

    private void request(String kind, String data) {
        ClientPacketDistributor.sendToServer(new TribePayload(kind, data));
        notice = "Запрос отправлен...";
    }

    private void assign(String job) {
        if (selectedMember < 0) {
            notice = "Сначала выбери жителя слева.";
            return;
        }
        request("assign", job + "|" + selectedMember);
    }

    private void goToCamp() {
        int x = state.has("centerX") ? state.get("centerX").getAsInt() : 0;
        int z = state.has("centerZ") ? state.get("centerZ").getAsInt() : 0;
        if (!BaritoneCompat.isAvailable()) {
            notice = "Baritone не найден. Установи NeoForge Baritone 1.19.0.";
            return;
        }
        if (BaritoneCompat.goTo(x, z)) {
            notice = "Baritone прокладывает путь к лагерю.";
        } else {
            notice = "Baritone загружен, но API навигации недоступен.";
        }
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);

        int left = width / 2 - 150;
        int top = height / 2 - 92;
        graphics.fill(left - 158, top - 38, left + 310, top + 184, 0xEE18221D);
        graphics.fill(left - 152, top - 32, left + 304, top + 178, 0xFF28372E);
        graphics.centeredText(font, Component.literal("WILD TRIBES"), width / 2, top - 24, 0xFFFFD27A);

        String name = string("name", "Племя не создано");
        graphics.text(font, Component.literal(name), left - 144, top - 5, 0xFFFFFFFF);
        graphics.text(font, Component.literal("Население: " + number("population") + "   Уровень: " + number("level")), left + 154, top - 5, 0xFFE7E7E7);
        graphics.text(font, Component.literal("Еда: " + number("food") + "   Древесина: " + number("wood") + "   Дома: " + number("huts")), left + 154, top - 22, 0xFFFFD27A);

        graphics.text(font, Component.literal("ЖИТЕЛИ"), left - 145, top - 20, 0xFF8CDBA5);
        JsonArray members = state.has("members") && state.get("members").isJsonArray()
                ? state.getAsJsonArray("members") : new JsonArray();
        if (members.isEmpty()) {
            graphics.text(font, Component.literal("Пока нет работников"), left - 145, top + 8, 0xFFB8C6BD);
        } else {
            for (int i = 0; i < Math.min(5, members.size()); i++) {
                JsonObject member = members.get(i).getAsJsonObject();
                int y = top + 8 + i * 27;
                if (i == selectedMember) graphics.fill(left - 148, y - 3, left - 6, y + 23, 0x664F9369);
                graphics.text(font, Component.literal(member.get("name").getAsString()), left - 143, y, 0xFFFFFFFF);
                graphics.text(font, Component.literal("Ур. " + member.get("level").getAsInt()
                        + " · XP " + member.get("xp").getAsInt()), left - 143, y + 10, 0xFFB8C6BD);
            }
        }

        graphics.text(font, Component.literal("ПРОФЕССИЯ"), left + 154, top - 5, 0xFF8CDBA5);
        graphics.text(font, Component.literal(selectedMember < 0 ? "Выбери работника" : "Назначить выбранному:"), left + 154, top - 22, 0xFFB8C6BD);

        String baritoneText = BaritoneCompat.isAvailable() ? "Baritone обнаружен" : "Baritone не установлен";
        graphics.text(font, Component.literal(baritoneText), left - 145, top + 126,
                BaritoneCompat.isAvailable() ? 0xFF8CDBA5 : 0xFFFFB36B);
        graphics.text(font, Component.literal(notice), left - 145, top + 145, 0xFFFFFFFF);
    }

    private String string(String key, String fallback) {
        return state.has(key) ? state.get(key).getAsString() : fallback;
    }

    private int number(String key) {
        return state.has(key) ? state.get(key).getAsInt() : 0;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
