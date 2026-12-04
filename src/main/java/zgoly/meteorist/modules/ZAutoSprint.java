package zgoly.meteorist.modules;

import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.renderer.ShapeMode;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.friends.Friend;
import meteordevelopment.meteorclient.systems.friends.Friends;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import zgoly.meteorist.Meteorist;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.UUID;

public class ZAutoSprint extends Module {
    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgEsp = settings.createGroup("ESP");

    // === Auto-sprint ===
    private final Setting<Boolean> autoSprint = sgGeneral.add(new BoolSetting.Builder()
            .name("auto-sprint").description("Автоматический спринт.").defaultValue(true).build()
    );
    private final Setting<Boolean> wTap = sgGeneral.add(new BoolSetting.Builder()
            .name("w-tap").description("Сброс спринта перед ударом (1-7мс).").defaultValue(true).build()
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

    // === State ===
    public static boolean wTapActive = false;
    private long wTapEndTimeNs = 0;
    private LivingEntity pendingWTapTarget = null;
    private final List<UUID> espTargets = new ArrayList<>();
    private boolean lastPickPressed = false;
    private boolean lastUsePressed = false;
    private final Random random = new Random();

    public ZAutoSprint() {
        super(Meteorist.CATEGORY, "z-auto-sprint", "Автоспринт, W-Tap и ESP.");
    }

    @Override
    public void onActivate() {
        wTapActive = false;
        wTapEndTimeNs = 0;
        pendingWTapTarget = null;
        lastPickPressed = false;
        lastUsePressed = false;
    }

    @Override
    public void onDeactivate() {
        mc.options.keySprint.setDown(false);
        if (mc.player != null) mc.player.setSprinting(false);
        wTapActive = false;
        wTapEndTimeNs = 0;
        pendingWTapTarget = null;
        espTargets.clear();
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.level == null) return;

        // ---- W-Tap Delay Logic ----
        if (wTapActive) {
            if (System.nanoTime() >= wTapEndTimeNs) {
                if (pendingWTapTarget != null && mc.level.getEntity(pendingWTapTarget.getId()) != null) {
                    mc.gameMode.attack(mc.player, pendingWTapTarget);
                    mc.player.swing(InteractionHand.MAIN_HAND,
                            mc.player.getMainHandItem().getAttackAnimation(),
                            false);
                }
                // Возвращаем спринт после удара
                mc.options.keySprint.setDown(true);
                if (mc.player.input.hasForwardImpulse()) {
                    mc.player.setSprinting(true);
                }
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
            // Задержка 1-7 мс для гарантированного сброса спринта
            long delayMs = 1 + random.nextInt(7);
            wTapEndTimeNs = System.nanoTime() + (delayMs * 1_000_000L);
            pendingWTapTarget = target;
        } else {
            mc.gameMode.attack(mc.player, target);
            mc.player.swing(InteractionHand.MAIN_HAND, mc.player.getMainHandItem().getAttackAnimation(), false);
        }
    }

    // ================= ESP RENDERING =================
    @EventHandler
    private void onRender3D(Render3DEvent event) {
        if (!espEnabled.get() || mc.player == null || mc.level == null) return;

        for (UUID uuid : new ArrayList<>(espTargets)) {
            Player p = mc.level.getPlayerByUUID(uuid);
            if (p != null) renderESP(event, p, espColor.get());
        }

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
            case Cube -> event.renderer.box(new AABB(x - s, headY - s, z - s, x + s, headY + s, z + s), color, color, ShapeMode.Both, 0);
            case Diamond -> {
                double w = s * 1.5;
                double d = s * 0.7;
                double h = s * 1.2;
                double topY = headY + h;
                double botY = headY - h;

                event.renderer.line(x - w, headY, z - d, x, topY, z, color);
                event.renderer.line(x + w, headY, z - d, x, topY, z, color);
                event.renderer.line(x - w, headY, z + d, x, topY, z, color);
                event.renderer.line(x + w, headY, z + d, x, topY, z, color);

                event.renderer.line(x - w, headY, z - d, x, botY, z, color);
                event.renderer.line(x + w, headY, z - d, x, botY, z, color);
                event.renderer.line(x - w, headY, z + d, x, botY, z, color);
                event.renderer.line(x + w, headY, z + d, x, botY, z, color);

                event.renderer.line(x - w, headY, z - d, x + w, headY, z - d, color);
                event.renderer.line(x + w, headY, z - d, x + w, headY, z + d, color);
                event.renderer.line(x + w, headY, z + d, x - w, headY, z + d, color);
                event.renderer.line(x - w, headY, z + d, x - w, headY, z - d, color);
            }
            case Beacon -> {
                AABB beam = new AABB(x - s * 0.2, headY, z - s * 0.2, x + s * 0.2, headY + 64, z + s * 0.2);
                event.renderer.box(beam, color, color, ShapeMode.Sides, 0);
            }
        }
    }
}
