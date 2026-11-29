package zgoly.meteorist.modules;

import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.friends.Friend;
import meteordevelopment.meteorclient.systems.friends.Friends;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.render.color.Color;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import meteordevelopment.meteorclient.renderer.ShapeMode;
import zgoly.meteorist.Meteorist;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public class ZAutoSprint extends Module {
    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgEsp = settings.createGroup("ESP");

    // === Auto-sprint (НЕ ТРОГАЕМ) ===
    private final Setting<Boolean> autoSprint = sgGeneral.add(new BoolSetting.Builder()
            .name("auto-sprint").description("Автоматический спринт.").defaultValue(true).build()
    );
    private final Setting<Boolean> wTap = sgGeneral.add(new BoolSetting.Builder()
            .name("w-tap").description("Сброс спринта перед ударом.").defaultValue(true).build()
    );
    private final Setting<Integer> wTapMs = sgGeneral.add(new IntSetting.Builder()
            .name("w-tap-ms").description("Задержка сброса спринта (в миллисекундах).").defaultValue(30).sliderRange(10, 100).visible(wTap::get).build()
    );

    // === ESP ===
    private final Setting<Boolean> espEnabled = sgEsp.add(new BoolSetting.Builder()
            .name("esp").description("Включить ESP.").defaultValue(true).build()
    );
    public enum EspMode { Cube, Diamond, Beacon }
    private final Setting<EspMode> espMode = sgEsp.add(new EnumSetting.Builder<EspMode>()
            .name("esp-mode").description("Форма ESP-метки.").defaultValue(EspMode.Diamond).build()
    );
    private final Setting<SettingColor> espColor = sgEsp.add(new ColorSetting.Builder()
            .name("esp-color").description("Цвет ESP для локально помеченных целей.").defaultValue(new SettingColor(255, 0, 0, 255)).build()
    );
    private final Setting<SettingColor> friendEspColor = sgEsp.add(new ColorSetting.Builder()
            .name("friend-esp-color").description("Цвет ESP для друзей.").defaultValue(new SettingColor(0, 255, 0, 255)).build()
    );
    private final Setting<Double> espSize = sgEsp.add(new DoubleSetting.Builder()
            .name("esp-size").description("Размер ESP-метки.").defaultValue(0.2).min(0.05).sliderMax(0.5).build()
    );
    private final Setting<Boolean> showHpBar = sgEsp.add(new BoolSetting.Builder()
            .name("show-hp").description("Показывать HP-бар слева от метки.").defaultValue(true).build()
    );
    private final Setting<Boolean> showNameMarker = sgEsp.add(new BoolSetting.Builder()
            .name("show-name").description("Показывать маркер ника/доната справа (цвет = цвет команды).").defaultValue(true).build()
    );

    // === State ===
    public static boolean wTapActive = false;
    private long wTapEndTime = 0;
    private LivingEntity pendingWTapTarget = null;
    private final List<UUID> espTargets = new ArrayList<>();
    private boolean lastPickPressed = false;
    private boolean lastUsePressed = false;

    public ZAutoSprint() {
        super(Meteorist.CATEGORY, "z-auto-sprint", "Автоспринт, W-Tap и ESP (HP / ник / донат).");
    }

    @Override
    public void onActivate() {
        wTapActive = false;
        wTapEndTime = 0;
        pendingWTapTarget = null;
        lastPickPressed = false;
        lastUsePressed = false;
    }

    @Override
    public void onDeactivate() {
        mc.options.keySprint.setDown(false);
        if (mc.player != null) mc.player.setSprinting(false);
        wTapActive = false;
        wTapEndTime = 0;
        pendingWTapTarget = null;
        espTargets.clear();
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.level == null) return;

        // ---- W-Tap ----
        if (wTapActive) {
            if (System.currentTimeMillis() >= wTapEndTime) {
                if (pendingWTapTarget != null && mc.level.getEntity(pendingWTapTarget.getId()) != null) {
                    mc.gameMode.attack(mc.player, pendingWTapTarget);
                    mc.player.swing(InteractionHand.MAIN_HAND,
                            mc.player.getItemInHand(InteractionHand.MAIN_HAND).getAttackAnimation(),
                            false);
                }
                mc.options.keySprint.setDown(true);
                mc.player.setSprinting(true);
                wTapActive = false;
                pendingWTapTarget = null;
            }
            return;
        }

        // ---- Auto-sprint ----
        if (autoSprint.get() && mc.player.onGround() && mc.player.input.hasForwardImpulse()
                && !mc.player.isUsingItem() && mc.player.getFoodData().getFoodLevel() > 6) {
            mc.player.setSprinting(true);
        }

        // ---- MMB: добавить в друзья ----
        boolean pickPressed = mc.options.keyPickItem.isDown();
        if (pickPressed && !lastPickPressed) {
            if (mc.hitResult instanceof EntityHitResult ehr && ehr.getEntity() instanceof Player p) {
                PlayerInfo info = mc.getConnection() != null ? mc.getConnection().getPlayerInfo(p.getUUID()) : null;
                if (info != null && !Friends.get().isFriend(info)) {
                    Friends.get().add(new Friend(info.getProfile().name()));
                }
            }
        }
        lastPickPressed = pickPressed;

        // ---- RMB мечом: toggle ESP-метка ----
        boolean usePressed = mc.options.keyUse.isDown();
        if (usePressed && !lastUsePressed && mc.player.getMainHandItem().is(ItemTags.SWORDS)) {
            if (mc.hitResult instanceof EntityHitResult ehr && ehr.getEntity() instanceof Player p) {
                if (espTargets.contains(p.getUUID())) espTargets.remove(p.getUUID());
                else espTargets.add(p.getUUID());
            }
        }
        lastUsePressed = usePressed;
    }

    public void performWTap(LivingEntity target) {
        if (wTapActive) return;
        if (wTap.get() && mc.player.isSprinting()) {
            mc.options.keySprint.setDown(false);
            mc.player.setSprinting(false);
            wTapActive = true;
            wTapEndTime = System.currentTimeMillis() + wTapMs.get();
            pendingWTapTarget = target;
        } else {
            mc.gameMode.attack(mc.player, target);
            mc.player.swing(InteractionHand.MAIN_HAND,
                    mc.player.getItemInHand(InteractionHand.MAIN_HAND).getAttackAnimation(),
                    false);
        }
    }

    // ================= ESP RENDERING =================

    @EventHandler
    private void onRender3D(Render3DEvent event) {
        if (!espEnabled.get() || mc.player == null || mc.level == null) return;

        // Локально помеченные цели
        for (UUID uuid : new ArrayList<>(espTargets)) {
            Player p = mc.level.getPlayerByUUID(uuid);
            if (p != null) renderESP(event, p, espColor.get());
        }

        // Друзья
        for (Player p : mc.level.players()) {
            if (p == mc.player) continue;
            if (Friends.get().isFriend(p)) renderESP(event, p, friendEspColor.get());
        }
    }

    private void renderESP(Render3DEvent event, Player p, SettingColor color) {
        double x = p.getX();
        double y = p.getY();
        double z = p.getZ();
        double height = p.getBoundingBox().getYsize();
        double s = espSize.get();
        double headY = y + height + 0.5;

        switch (espMode.get()) {
            case Cube -> {
                event.renderer.box(
                        new AABB(x - s, headY - s, z - s, x + s, headY + s, z + s),
                        color, color, ShapeMode.Both, 0
                );
            }
            case Diamond -> {
                // Прямоугольный ромб: шире по X, уже по Z + заливка
                double w = s * 1.5;    // X
                double d = s * 0.7;    // Z
                double h = s * 1.2;    // высота
                double topY = headY + h;
                double botY = headY - h;

                Color fill = new Color(color.r, color.g, color.b, 80);

                // Верхняя пирамида — 4 треугольника
                event.renderer.triangle(x - w, headY, z - d, x + w, headY, z - d, x, topY, z, fill);
                event.renderer.triangle(x + w, headY, z - d, x + w, headY, z + d, x, topY, z, fill);
                event.renderer.triangle(x + w, headY, z + d, x - w, headY, z + d, x, topY, z, fill);
                event.renderer.triangle(x - w, headY, z + d, x - w, headY, z - d, x, topY, z, fill);

                // Нижняя пирамида — 4 треугольника
                event.renderer.triangle(x - w, headY, z - d, x + w, headY, z - d, x, botY, z, fill);
                event.renderer.triangle(x + w, headY, z - d, x + w, headY, z + d, x, botY, z, fill);
                event.renderer.triangle(x + w, headY, z + d, x - w, headY, z + d, x, botY, z, fill);
                event.renderer.triangle(x - w, headY, z + d, x - w, headY, z - d, x, botY, z, fill);

                // Рёбра (контур)
                event.renderer.line(x - w, headY, z - d, x, topY, z, color);
                event.renderer.line(x + w, headY, z - d, x, topY, z, color);
                event.renderer.line(x - w, headY, z + d, x, topY, z, color);
                event.renderer.line(x + w, headY, z + d, x, topY, z, color);
                event.renderer.line(x - w, headY, z - d, x, botY, z, color);
                event.renderer.line(x + w, headY, z - d, x, botY, z, color);
                event.renderer.line(x - w, headY, z + d, x, botY, z, color);
                event.renderer.line(x + w, headY, z + d, x, botY, z, color);
                // Среднее кольцо
                event.renderer.line(x - w, headY, z - d, x + w, headY, z - d, color);
                event.renderer.line(x + w, headY, z - d, x + w, headY, z + d, color);
                event.renderer.line(x + w, headY, z + d, x - w, headY, z + d, color);
                event.renderer.line(x - w, headY, z + d, x - w, headY, z - d, color);
            }
            case Beacon -> {
                AABB beam = new AABB(x - s * 0.2, headY, z - s * 0.2, x + s * 0.2, headY + 64, z + s * 0.2);
                event.renderer.box(beam, color, color, ShapeMode.Both, 0);
            }
        }

        // === HP-бар слева ===
        if (showHpBar.get()) {
            drawHpBar(event, x - s * 2.5, headY, z, p.getHealth(), p.getMaxHealth());
        }

        // === Маркер ника/доната справа (цвет команды) ===
        if (showNameMarker.get()) {
            drawNameMarker(event, x + s * 2.5, headY, z, p);
        }
    }

    private void drawHpBar(Render3DEvent event, double x, double y, double z, float hp, float maxHp) {
        double barHeight = 0.9;
        double barWidth = 0.09;
        double halfH = barHeight / 2;

        float pct = Math.max(0f, Math.min(1f, hp / maxHp));
        int r = (int) (255 * (1 - pct));
        int g = (int) (255 * pct);
        Color hpColor = new Color(r, g, 20);

        // Фон
        event.renderer.box(
                new AABB(x - barWidth, y - halfH, z - barWidth, x + barWidth, y + halfH, z + barWidth),
                new Color(0, 0, 0, 180), new Color(0, 0, 0, 180), ShapeMode.Both, 0
        );
        // Заполнение снизу вверх
        double filledTop = y - halfH + barHeight * pct;
        event.renderer.box(
                new AABB(x - barWidth, y - halfH, z - barWidth, x + barWidth, filledTop, z + barWidth),
                hpColor, hpColor, ShapeMode.Both, 0
        );
    }

    private void drawNameMarker(Render3DEvent event, double x, double y, double z, Player p) {
        // Цвет из команды = индикатор донат-статуса на большинстве серверов
        Color nameColor;
        try {
            var team = p.getTeam();
            if (team != null) {
                var c = team.getColor();
                Integer rgb = c.getColorValue();
                if (rgb != null) nameColor = new Color(rgb | 0xFF000000);
                else nameColor = new Color(255, 255, 255);
            } else {
                // Уникальный цвет по хешу имени
                int hash = p.getName().getString().hashCode();
                nameColor = new Color((hash >> 16) & 0xFF, (hash >> 8) & 0xFF, hash & 0xFF);
            }
        } catch (Exception e) {
            nameColor = new Color(255, 255, 255);
        }

        double markSize = 0.16;
        event.renderer.box(
                new AABB(x - markSize, y - markSize, z - markSize, x + markSize, y + markSize, z + markSize),
                nameColor, nameColor, ShapeMode.Both, 0
        );
    }
}
