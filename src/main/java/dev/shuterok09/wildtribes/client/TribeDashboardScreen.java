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
            JsonArray members = state.has("members") && state.get("members").isJsonArray()
                    ? state.getAsJsonArray("members") : new JsonArray();
            if (selectedMember >= members.size()) selectedMember = members.size() - 1;
        } catch (RuntimeException exception) {
            state = new JsonObject();
            selectedMember = -1;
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
        addRenderableWidget(Button.builder(Component.literal("Игрок к лагерю"), b -> goToCamp())
                .bounds(left - 148, top + 152, 142, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Закрыть"), b -> onClose())
                .bounds(left + 230, top + 152, 70, 20).build());

        addRenderableWidget(Button.builder(Component.literal("Охотник"), b -> assign("hunter"))
                .bounds(left + 154, top + 56, 90, 18).build());
        addRenderableWidget(Button.builder(Component.literal("Собиратель"), b -> assign("gatherer"))
                .bounds(left + 154, top + 75, 90, 18).build());
        addRenderableWidget(Button.builder(Component.literal("Дровосек"), b -> assign("woodcutter"))
                .bounds(left + 154, top + 94, 90, 18).build());
        addRenderableWidget(Button.builder(Component.literal("Страж"), b -> assign("guard"))
                .bounds(left + 154, top + 113, 90, 18).build());
        addRenderableWidget(Button.builder(Component.literal("Строитель"), b -> assign("builder"))
                .bounds(left + 154, top + 132, 90, 18).build());

        JsonArray members = memberArray();
        int count = Math.min(5, members.size());
        for (int i = 0; i < count; i++) {
            final int index = i;
            JsonObject member = members.get(i).getAsJsonObject();
            String name = member.get("name").getAsString();
            int level = member.get("level").getAsInt();
            addRenderableWidget(Button.builder(
                            Component.literal((selectedMember == i ? "» " : "") + name + " · ур. " + level),
                            b -> { selectedMember = index; rebuildWidgets(); })
                    .bounds(left - 148, top + 56 + i * 19, 142, 18).build());
        }
    }

    private JsonArray memberArray() {
        return state.has("members") && state.get("members").isJsonArray()
                ? state.getAsJsonArray("members") : new JsonArray();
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
            notice = "Baritone не принял команду маршрута.";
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

        graphics.text(font, Component.literal(string("name", "Племя не создано")), left - 144, top - 5, 0xFFFFFFFF);
        graphics.text(font, Component.literal(
                "Население: " + number("population") + "   Уровень: " + number("level")),
                left - 144, top + 12, 0xFFE7E7E7);
        graphics.text(font, Component.literal(
                "Еда: " + number("food") + "   Древесина: " + number("wood") + "   Дома: " + number("huts")),
                left - 144, top + 25, 0xFFFFD27A);

        graphics.text(font, Component.literal("ЖИТЕЛИ"), left - 145, top + 43, 0xFF8CDBA5);
        JsonArray members = memberArray();
        if (members.isEmpty()) {
            graphics.text(font, Component.literal("Пока нет работников"), left - 145, top + 60, 0xFFB8C6BD);
        }

        JsonObject selected = selectedMember >= 0 && selectedMember < members.size()
                ? members.get(selectedMember).getAsJsonObject() : null;
        if (selected != null) {
            graphics.text(font, Component.literal("ВЫБРАННЫЙ ЖИТЕЛЬ"), left + 154, top + 2, 0xFF8CDBA5);
            graphics.text(font, Component.literal(selected.get("name").getAsString()
                    + " · ур. " + selected.get("level").getAsInt()), left + 154, top + 15, 0xFFFFFFFF);
            graphics.text(font, Component.literal("Задача: " + taskLabel(selected)), left + 154, top + 28, 0xFFE7E7E7);
            graphics.text(font, Component.literal("Голод: " + number(selected, "hunger")
                    + "% · Энергия: " + number(selected, "energy") + "%"), left + 154, top + 41, 0xFFFFD27A);
        } else {
            graphics.text(font, Component.literal("ВЫБЕРИ ЖИТЕЛЯ"), left + 154, top + 2, 0xFF8CDBA5);
            graphics.text(font, Component.literal("Чтобы назначить профессию"), left + 154, top + 15, 0xFFB8C6BD);
            graphics.text(font, Component.literal("или следить за его нуждами."), left + 154, top + 27, 0xFFB8C6BD);
        }

        graphics.text(font, Component.literal("Навигатор жителей: серверный A*"), left - 145, top + 126,
                0xFF8CDBA5);
        graphics.text(font, Component.literal(notice), left - 145, top + 145, 0xFFFFFFFF);
    }

    private String taskLabel(JsonObject member) {
        String task = member.has("task") ? member.get("task").getAsString() : "IDLE";
        String taskText = switch (task) {
            case "TO_WORK" -> "идёт на работу";
            case "RETURNING" -> "несёт добычу";
            case "RESTING" -> "отдыхает";
            case "HUNTING" -> "охотится";
            case "GUARDING" -> "охраняет лагерь";
            case "BUILDING" -> "строит дом";
            default -> "ожидает";
        };

        String navigation = member.has("navigation") ? member.get("navigation").getAsString() : "IDLE";
        int index = number(member, "pathIndex");
        int length = number(member, "pathLength");
        String pathText = switch (navigation) {
            case "CALCULATING" -> "ищет путь";
            case "MOVING" -> "A* " + index + "/" + length;
            case "VANILLA_FALLBACK" -> "резервный путь";
            case "NO_PATH" -> "нет пути";
            case "ARRIVED" -> "на месте";
            default -> "";
        };
        return pathText.isBlank() ? taskText : taskText + " · " + pathText;
    }

    private int number(String key) {
        return state.has(key) ? state.get(key).getAsInt() : 0;
    }

    private int number(JsonObject object, String key) {
        return object.has(key) ? object.get(key).getAsInt() : 0;
    }

    private String string(String key, String fallback) {
        return state.has(key) ? state.get(key).getAsString() : fallback;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
