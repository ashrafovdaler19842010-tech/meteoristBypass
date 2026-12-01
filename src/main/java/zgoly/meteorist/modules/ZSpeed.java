package zgoly.meteorist.modules;

import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.vehicle.Boat;
import net.minecraft.world.phys.Vec3;
import zgoly.meteorist.Meteorist;

import java.util.Random;

public class SpaceBoatBypass extends Module {
    private final SettingGroup sg = settings.getDefaultGroup();

    // --- Настройки ---
    private final Setting<Boolean> requirePassenger = sg.add(new BoolSetting.Builder()
            .name("require-passenger")
            .description("Работать только когда игрок в транспорте.")
            .defaultValue(true)
            .build());

    private final Setting<Boolean> logChat = sg.add(new BoolSetting.Builder()
            .name("log-chat")
            .description("Логировать работу модуля в чат.")
            .defaultValue(true)
            .build());

    private final Setting<Integer> logInterval = sg.add(new IntSetting.Builder()
            .name("log-interval")
            .description("Как часто логировать (тики).")
            .defaultValue(20)
            .min(1)
            .sliderMax(100)
            .build());

    private final Setting<Double> impulseStrength = sg.add(new DoubleSetting.Builder()
            .name("impulse-strength")
            .description("Базовая сила вертикального импульса.")
            .defaultValue(0.08)
            .min(0.0)
            .sliderMax(0.5)
            .build());

    private final Setting<Integer> maxImpulseTicks = sg.add(new IntSetting.Builder()
            .name("max-impulse-ticks")
            .description("Максимальная длительность импульса в тиках.")
            .defaultValue(3)
            .min(1)
            .sliderMax(10)
            .build());

    private final Setting<Integer> minCooldownTicks = sg.add(new IntSetting.Builder()
            .name("min-cooldown-ticks")
            .description("Минимальное время отдыха между импульсами.")
            .defaultValue(5)
            .min(1)
            .sliderMax(50)
            .build());

    private final Setting<Integer> maxCooldownTicks = sg.add(new IntSetting.Builder()
            .name("max-cooldown-ticks")
            .description("Максимальное время отдыха между импульсами.")
            .defaultValue(15)
            .min(1)
            .sliderMax(50)
            .build());

    // --- Переменные состояния ---
    private final Random random = new Random();
    private int impulseTicksLeft = 0;
    private int cooldownTicksLeft = 0;
    private int tickCount = 0;
    private Vec3 lastVel = null;

    public SpaceBoatBypass() {
        super(Meteorist.CATEGORY, "space-boat-bypass", "Bypass для SpaceTime, использующий баг с лодкой.");
    }

    @Override
    public void onActivate() {
        impulseTicksLeft = 0;
        cooldownTicksLeft = 0;
        tickCount = 0;
        lastVel = null;
        if (logChat.get()) info("SpaceBoatBypass активирован.");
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

        // Нам интересны только лодки (можно расширить)
        if (!(vehicle instanceof Boat)) return;

        Vec3 vel = vehicle.getDeltaMovement();

        // --- Логирование для отладки ---
        if (logChat.get() && lastVel != null && tickCount % logInterval.get() == 0) {
            double horiz = Math.sqrt(vel.x * vel.x + vel.z * vel.z);
            info(String.format("Vel: (%.3f, %.3f, %.3f) | HorizSpeed: %.3f | ImpulseLeft: %d | Cooldown: %d",
                    vel.x, vel.y, vel.z, horiz, impulseTicksLeft, cooldownTicksLeft));
        }
        lastVel = vel;

        // --- Логика бупаса ---

        // 1. Проверяем "мертвую зону" (баг из issue #1593)
        // Если игрок не пассажир, но находится очень близко к лодке, считаем это окном.
        boolean inDeadZone = !mc.player.isPassenger() && mc.player.distanceTo(vehicle) < 3.0;

        if (inDeadZone) {
            // В "мертвой зоне" можно применять более агрессивный импульс
            applyAggressiveImpulse(vehicle, vel);
            return;
        }

        // 2. Основной цикл импульсов (только если мы пассажир)
        if (mc.player.isPassenger()) {
            if (impulseTicksLeft > 0) {
                // Активная фаза: добавляем вертикальную скорость
                double yImpulse = impulseStrength.get() * (0.5 + random.nextDouble()); // Рандомизация
                vehicle.setDeltaMovement(vel.x, vel.y + yImpulse, vel.z);
                impulseTicksLeft--;
            } else if (cooldownTicksLeft > 0) {
                // Фаза отдыха: ничего не делаем, чтобы сбросить паттерн
                cooldownTicksLeft--;
            } else {
                // Принимаем решение о новом импульсе
                if (random.nextFloat() < 0.15) { // 15% шанс каждый тик
                    impulseTicksLeft = random.nextInt(maxImpulseTicks.get()) + 1;
                    cooldownTicksLeft = random.nextInt(maxCooldownTicks.get() - minCooldownTicks.get() + 1) + minCooldownTicks.get();
                }
            }
        }
    }

    private void applyAggressiveImpulse(Entity vehicle, Vec3 vel) {
        // В "мертвой зоне" можно попробовать более сильный импульс,
        // так как античит может не проверять движение.
        // Например, имитация прыжка или сильного толчка.
        if (random.nextFloat() < 0.05) { // 5% шанс
            double boost = 0.2 + random.nextDouble() * 0.3;
            vehicle.setDeltaMovement(vel.x, vel.y + boost, vel.z);
            if (logChat.get()) info("Агрессивный импульс в мертвой зоне: +" + String.format("%.3f", boost));
        }
    }
}
