package zgoly.meteorist.modules;

import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import zgoly.meteorist.Meteorist;

public class ZSpeedProbe extends Module {
    private final SettingGroup sg = settings.getDefaultGroup();

    public enum ProbeMode {
        Hover,       // держим Y=0 у лодки — тест на fly
        SlowBoost,   // +0.01 бл/тик в направлении взгляда — тест на speed
        Ice,         // *1.01 на скорость — тест на friction
        Knockback,   // ничего не делаем — тест на baseline
        Vanilla      // обычная езда, для сравнения
    }

    private final Setting<ProbeMode> probeMode = sg.add(new EnumSetting.Builder<ProbeMode>()
            .name("probe-mode")
            .description("Что именно тестируем.")
            .defaultValue(ProbeMode.Hover)
            .build());

    private final Setting<Boolean> requirePassenger = sg.add(new BoolSetting.Builder()
            .name("require-passenger")
            .description("Работать только в транспорте.")
            .defaultValue(true)
            .build());

    private final Setting<Boolean> logChat = sg.add(new BoolSetting.Builder()
            .name("log-chat")
            .description("Логировать изменение velocity в чат.")
            .defaultValue(true)
            .build());

    private final Setting<Integer> logInterval = sg.add(new IntSetting.Builder()
            .name("log-interval")
            .description("Как часто логировать (тики).")
            .defaultValue(10)
            .min(1)
            .sliderMax(40)
            .build());

    private int tickCount = 0;
    private Vec3 lastVel = null;

    public ZSpeedProbe() {
        super(Meteorist.CATEGORY, "z-speed-probe", "Диагностика boat-эксплойтов.");
    }

    @Override
    public void onActivate() {
        tickCount = 0;
        lastVel = null;
        if (logChat.get()) info("Probe mode: " + probeMode.get());
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null) return;
        tickCount++;

        Entity vehicle;
        if (requirePassenger.get()) {
            if (!mc.player.isPassenger()) return;
            vehicle = mc.player.getVehicle();
            if (vehicle == null) return;
        } else {
            vehicle = mc.player;
        }

        Vec3 vel = vehicle.getDeltaMovement();

        // Логирование раз в logInterval тиков
        if (logChat.get() && lastVel != null && tickCount % logInterval.get() == 0) {
            double dx = vel.x - lastVel.x;
            double dy = vel.y - lastVel.y;
            double dz = vel.z - lastVel.z;
            double horiz = Math.sqrt(vel.x * vel.x + vel.z * vel.z);
            info(String.format("dv=(%.4f, %.4f, %.4f) speed=%.3f",
                    dx, dy, dz, horiz));
        }
        lastVel = vel;

        switch (probeMode.get()) {
            case Hover -> {
                // Зависание: обнуляем вертикаль каждый тик
                if (Math.abs(vel.y) > 0.0001) {
                    vehicle.setDeltaMovement(vel.x, 0, vel.z);
                }
            }
            case SlowBoost -> {
                Vec3 look = mc.player.getLookAngle();
                double len = Math.sqrt(look.x * look.x + look.z * look.z);
                if (len > 0.01) {
                    vehicle.setDeltaMovement(
                            vel.x + (look.x / len) * 0.01,
                            vel.y,
                            vel.z + (look.z / len) * 0.01
                    );
                }
            }
            case Ice -> {
                // Тест на friction: умножаем скорость, как будто она не затухает
                vehicle.setDeltaMovement(vel.x * 1.01, vel.y, vel.z * 1.01);
            }
            case Knockback -> {
                // Ничего не делаем — baseline, чтобы видеть, что сервер шлёт сам
            }
            case Vanilla -> {
                // Тоже ничего — для сравнения с Knockback
            }
        }
    }
}
