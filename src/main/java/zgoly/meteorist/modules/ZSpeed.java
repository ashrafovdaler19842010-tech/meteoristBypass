package zgoly.meteorist.modules;

import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import zgoly.meteorist.Meteorist;

import java.util.Comparator;
import java.util.List;

public class ZSpeed extends Module {
    private final SettingGroup sgGeneral = settings.getDefaultGroup();

    private final Setting<Double> scanRadius = sgGeneral.add(new DoubleSetting.Builder()
            .name("scan-radius").description("Радиус поиска лодки.")
            .defaultValue(3.0).min(1.0).sliderMax(5.0).build());

    private final Setting<Double> flySpeed = sgGeneral.add(new DoubleSetting.Builder()
            .name("fly-speed").description("Скорость полета.")
            .defaultValue(0.5).min(0.1).sliderMax(1.0).build());

    private final Setting<Boolean> carryBoat = sgGeneral.add(new BoolSetting.Builder()
            .name("carry-boat").description("Принудительно тащить лодку за собой (на голове).")
            .defaultValue(true).build());

    private final Setting<Double> carryHeight = sgGeneral.add(new DoubleSetting.Builder()
            .name("carry-height").description("Высота, на которой лодка держится над головой.")
            .defaultValue(2.0).min(1.0).sliderMax(3.0)
            .visible(carryBoat::get).build());

    private Entity shieldBoat = null;

    public ZSpeed() {
        super(Meteorist.CATEGORY, "z-speed", "Boat carry fly / head-bump bypass.");
    }

    @Override
    public void onActivate() {
        shieldBoat = null;
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.level == null) return;

        // Если мы сидим в лодке — молчим (чтобы не спалиться)
        if (mc.player.isPassenger()) return;

        // Ищем лодку
        if (shieldBoat == null || !shieldBoat.isAlive() || mc.player.distanceTo(shieldBoat) > 5.0) {
            shieldBoat = findNearestBoat(scanRadius.get());
        }

        if (shieldBoat == null) return; // Нет лодки — не летим

        // Включаем полет только если мы держим Space или просто находимся рядом
        boolean isFlying = mc.options.keyJump.isDown();

        if (isFlying) {
            // ===== ПОЛЕТ ИГРОКА =====
            Vec3 playerVel = mc.player.getDeltaMovement();
            
            // Горизонтальный полет (WASD)
            double forward = 0;
            double strafe = 0;
            if (mc.options.keyUp.isDown()) forward += 1;
            if (mc.options.keyDown.isDown()) forward -= 1;
            if (mc.options.keyLeft.isDown()) strafe -= 1;
            if (mc.options.keyRight.isDown()) strafe += 1;

            double yaw = Math.toRadians(mc.player.getYRot());
            double sin = Math.sin(yaw);
            double cos = Math.cos(yaw);

            double xVel = (forward * -sin + strafe * cos) * flySpeed.get();
            double zVel = (forward * cos + strafe * sin) * flySpeed.get();

            // Применяем скорость к игроку (поднимаем вверх, если зажат Space)
            mc.player.setDeltaMovement(xVel, flySpeed.get(), zVel);

            // ===== ТАЩИМ ЛОДКУ ЗА СОБОЙ =====
            if (carryBoat.get()) {
                // Жестко ставим лодку над головой игрока
                double targetX = mc.player.getX();
                double targetY = mc.player.getY() + carryHeight.get();
                double targetZ = mc.player.getZ();

                // Двигаем лодку к целевой точке, чтобы она "толкалась" нами
                shieldBoat.setPos(targetX, targetY, targetZ);
                
                // Обнуляем скорость лодки, чтобы она не улетела от нас по инерции
                shieldBoat.setDeltaMovement(0, 0, 0);
            }
        } else {
            // Если не летим, лодка просто падает вниз (или висит рядом)
            Vec3 boatVel = shieldBoat.getDeltaMovement();
            if (boatVel.y < 0) {
                shieldBoat.setDeltaMovement(boatVel.x, 0, boatVel.z);
            }
        }
    }

    private Entity findNearestBoat(double radius) {
        AABB aabb = mc.player.getBoundingBox().inflate(radius);
        List<Entity> boats = mc.level.getEntitiesOfClass(Entity.class, aabb, this::isBoatEntity);
        if (boats.isEmpty()) return null;
        boats.sort(Comparator.comparingDouble(e -> e.distanceToSqr(mc.player)));
        return boats.get(0);
    }

    private boolean isBoatEntity(Entity e) {
        String n = e.getClass().getSimpleName().toLowerCase();
        return n.contains("boat") || n.contains("raft");
    }
}
