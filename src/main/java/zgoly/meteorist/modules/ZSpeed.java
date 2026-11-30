package zgoly.meteorist.modules;

import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.meteorclient.utils.world.BlockUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import zgoly.meteorist.Meteorist;

public class ZSpeed extends Module {
    private final SettingGroup sgGeneral = settings.getDefaultGroup();

    public enum Mode {
        VanillaSpeed,
        LowHop,
        Strafe
    }

    private final Setting<Mode> mode = sgGeneral.add(new EnumSetting.Builder<Mode>()
            .name("mode")
            .description("VanillaSpeed — пакетный спид. LowHop — низкие прыжки. Strafe — ускорение в воздухе.")
            .defaultValue(Mode.VanillaSpeed)
            .build()
    );

    // --- VanillaSpeed ---
    private final Setting<Double> distancePerPacket = sgGeneral.add(new DoubleSetting.Builder()
            .name("distance-per-packet")
            .description("Дистанция за один пакет (VanillaSpeed).")
            .defaultValue(10.0)
            .min(1.0)
            .sliderMax(20.0)
            .visible(() -> mode.get() == Mode.VanillaSpeed)
            .build()
    );

    private final Setting<Integer> packetInterval = sgGeneral.add(new IntSetting.Builder()
            .name("packet-interval")
            .description("Слать пакет каждый N-й тик (VanillaSpeed). 1 = каждый тик.")
            .defaultValue(1)
            .min(1)
            .sliderMax(5)
            .visible(() -> mode.get() == Mode.VanillaSpeed)
            .build()
    );

    // --- LowHop ---
    private final Setting<Double> hopHeight = sgGeneral.add(new DoubleSetting.Builder()
            .name("hop-height")
            .description("Высота низкого прыжка (LowHop). 0.0 = без прыжка, 0.42 = ванильный прыжок.")
            .defaultValue(0.12)
            .min(0.0)
            .sliderMax(0.42)
            .visible(() -> mode.get() == Mode.LowHop)
            .build()
    );

    // --- Strafe ---
    private final Setting<Double> strafeBoost = sgGeneral.add(new DoubleSetting.Builder()
            .name("strafe-boost")
            .description("Множитель ускорения в воздухе (Strafe).")
            .defaultValue(1.08)
            .min(1.0)
            .sliderMax(1.3)
            .visible(() -> mode.get() == Mode.Strafe)
            .build()
    );

    private int tickCounter = 0;

    public ZSpeed() {
        super(Meteorist.CATEGORY, "z-speed", "Speed bypass for Grim/SpaceTime (VanillaSpeed / LowHop / Strafe).");
    }

    @Override
    public void onActivate() {
        tickCounter = 0;
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.level == null) return;

        switch (mode.get()) {
            case VanillaSpeed -> handleVanillaSpeed();
            case LowHop -> handleLowHop();
            case Strafe -> handleStrafe();
        }
    }

    // ==========================================================
    // РЕЖИМ 1: VANILLA SPEED (пакетный спид из Disabler)
    // ==========================================================
    private void handleVanillaSpeed() {
        tickCounter++;
        if (tickCounter < packetInterval.get()) return;
        tickCounter = 0;

        if (!mc.player.onGround() || !mc.player.input.hasForwardImpulse()) return;

        double dx = mc.player.getX() + mc.player.getDeltaMovement().x * distancePerPacket.get();
        double dy = mc.player.getY();
        double dz = mc.player.getZ() + mc.player.getDeltaMovement().z * distancePerPacket.get();

        mc.getConnection().send(new ServerboundMovePlayerPacket.Pos(
                dx, dy, dz,
                mc.player.onGround(),
                mc.player.horizontalCollision
        ));
    }

    // ==========================================================
    // РЕЖИМ 2: LOW HOP (низкие прыжки — меньше время в воздухе)
    // ==========================================================
    private void handleLowHop() {
        if (!mc.player.onGround() || !mc.player.input.hasForwardImpulse()) return;

        // Вместо полноценного прыжка (0.42) задаём меньшую вертикальную скорость
        mc.player.setDeltaMovement(
                mc.player.getDeltaMovement().x,
                hopHeight.get(),
                mc.player.getDeltaMovement().z
        );
        mc.player.hasImpulse = true; // заставляем физику применить изменение
    }

    // ==========================================================
    // РЕЖИМ 3: STRAFE (ускорение в воздухе, не ломает ванильную физику)
    // ==========================================================
    private void handleStrafe() {
        if (mc.player.onGround()) return;
        if (mc.player.getDeltaMovement().y >= 0) return; // только на падении

        // Ускоряем горизонтальное движение, сохраняя ванильное вертикальное
        double boost = strafeBoost.get();
        mc.player.setDeltaMovement(
                mc.player.getDeltaMovement().x * boost,
                mc.player.getDeltaMovement().y,
                mc.player.getDeltaMovement().z * boost
        );
        mc.player.hasImpulse = true;
    }
}
