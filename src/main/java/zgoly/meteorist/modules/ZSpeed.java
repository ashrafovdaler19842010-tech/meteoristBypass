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
    private final SettingGroup sgOrbit = settings.createGroup("Orbit & Charge");
    private final SettingGroup sgMount = settings.createGroup("Auto Mount");
    private final SettingGroup sgFly = settings.createGroup("Boat Fly (Vertical)");

    // ===== Orbit & Charge =====
    private final Setting<Boolean> enabled = sgOrbit.add(new BoolSetting.Builder()
            .name("enabled").description("Включить орбитальный разгон лодки.")
            .defaultValue(true).build());

    private final Setting<Double> scanRadius = sgOrbit.add(new DoubleSetting.Builder()
            .name("scan-radius").description("Радиус поиска лодки.")
            .defaultValue(5.0).min(2.0).sliderMax(8.0).build());

    private final Setting<Double> orbitRadius = sgOrbit.add(new DoubleSetting.Builder()
            .name("orbit-radius").description("Радиус кручения вокруг лодки.")
            .defaultValue(1.8).min(0.8).sliderMax(3.0).build());

    private final Setting<Double> orbitSpeed = sgOrbit.add(new DoubleSetting.Builder()
            .name("orbit-speed").description("Скорость движения по орбите (блоков/тик).")
            .defaultValue(0.35).min(0.15).sliderMax(0.7).build());

    private final Setting<Double> chargePerTick = sgOrbit.add(new DoubleSetting.Builder()
            .name("charge-per-tick").description("Сколько скорости накапливается за тик на орбите.")
            .defaultValue(0.04).min(0.01).sliderMax(0.1).build());

    private final Setting<Double> maxCharge = sgOrbit.add(new DoubleSetting.Builder()
            .name("max-charge").description("Максимальный накопленный горизонтальный импульс (блоков/тик).")
            .defaultValue(0.9).min(0.3).sliderMax(1.5).build());

    // ===== Auto Mount =====
    private final Setting<Boolean> autoMount = sgMount.add(new BoolSetting.Builder()
            .name("auto-mount").description("Автоматически садиться в лодку, когда заряд полон.")
            .defaultValue(true).build());

    private final Setting<Double> mountThreshold = sgMount.add(new DoubleSetting.Builder()
            .name("mount-threshold").description("Порог заряда (0–1), после которого садимся в лодку.")
            .defaultValue(0.9).min(0.5).sliderMax(1.0)
            .visible(autoMount::get).build());

    private final Setting<Integer> mountDelay = sgMount.add(new IntSetting.Builder()
            .name("mount-delay").description("Задержка перед посадкой после достижения порога (тики).")
            .defaultValue(2).min(0).sliderMax(10)
            .visible(autoMount::get).build());

    // ===== Fly =====
    private final Setting<Boolean> boatFly = sgFly.add(new BoolSetting.Builder()
            .name("boat-fly").description("Позволяет лодке летать вверх при нажатии пробела.")
            .defaultValue(false).build());

    private final Setting<Double> flySpeed = sgFly.add(new DoubleSetting.Builder()
            .name("fly-speed").description("Вертикальная скорость полёта (блоков/тик).")
            .defaultValue(0.4).min(0.1).sliderMax(1.0)
            .visible(boatFly::get).build());

    private final Setting<Boolean> slowFalling = sgFly.add(new BoolSetting.Builder()
            .name("slow-falling").description("Не падать, когда не летишь вверх.")
            .defaultValue(true).visible(boatFly::get).build());

    // ===== State =====
    private double chargeX = 0, chargeZ = 0;
    private double orbitAngle = 0;
    private boolean orbitInit = false;
    private int mountTimer = 0;
    private boolean pendingMount = false;
    private boolean pendingVelocityApply = false;

    public ZSpeed() {
        super(Meteorist.CATEGORY, "z-speed", "Boat orbit charge → auto-mount → boat fly.");
    }

    @Override
    public void onActivate() {
        reset();
    }

    @Override
    public void onDeactivate() {
        reset();
    }

    private void reset() {
        chargeX = 0; chargeZ = 0;
        orbitAngle = 0;
        orbitInit = false;
        mountTimer = 0;
        pendingMount = false;
        pendingVelocityApply = false;
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.level == null) return;
        if (!enabled.get()) return;

        // ===== Отложенное применение скорости после посадки =====
        // Ждём один тик, чтобы сервер подтвердил посадку и Grim обновил своё состояние.
        if (pendingVelocityApply) {
            if (mc.player.isPassenger()) {
                Entity vehicle = mc.player.getVehicle();
                if (vehicle != null) {
                    Vec3 boatVel = vehicle.getDeltaMovement();
                    vehicle.setDeltaMovement(
                            boatVel.x + chargeX,
                            boatVel.y,
                            boatVel.z + chargeZ
                    );
                }
            }
            pendingVelocityApply = false;
            chargeX = 0;
            chargeZ = 0;
        }

        // Если уже сидим в лодке — только опциональный флай
        if (mc.player.isPassenger()) {
            if (boatFly.get()) handleBoatFly();
            return;
        }

        // Ищем лодку
        Entity boat = findNearestBoat(scanRadius.get());
        if (boat == null) return;

        // Если заряд полон и авто-посадка включена — планируем посадку
        double chargeLevel = getChargeLevel();
        if (autoMount.get() && chargeLevel >= mountThreshold.get()) {
            if (!pendingMount) {
                pendingMount = true;
                mountTimer = mountDelay.get();
            } else if (mountTimer > 0) {
                mountTimer--;
            } else {
                tryMount(boat);
                return;
            }
        } else {
            pendingMount = false;
        }

        // Крутимся вокруг лодки и накапливаем заряд
        if (mc.player.onGround()) {
            // На земле — инициализируем угол и прыгаем, если движемся вперёд
            if (mc.player.input.hasForwardImpulse() && isBoatInFront(boat)) {
                initOrbitAngle(boat);
                mc.player.jumpFromGround();
            }
            return;
        }

        // В воздухе — орбита
        orbitAroundBoat(boat);
    }

    // ==========================================================
    // ORBIT & CHARGE
    // ==========================================================
    private void initOrbitAngle(Entity boat) {
        Vec3 bp = boat.position();
        Vec3 pp = mc.player.position();
        double dx = pp.x - bp.x;
        double dz = pp.z - bp.z;
        if (Math.sqrt(dx * dx + dz * dz) < 0.2) {
            Vec3 look = mc.player.getLookAngle();
            orbitAngle = Math.atan2(look.z, look.x);
        } else {
            orbitAngle = Math.atan2(dz, dx);
        }
        orbitInit = true;
    }

    private void orbitAroundBoat(Entity boat) {
        if (!orbitInit) initOrbitAngle(boat);

        Vec3 bp = boat.position();
        Vec3 pp = mc.player.position();
        double dx = pp.x - bp.x;
        double dz = pp.z - bp.z;
        double dist = Math.sqrt(dx * dx + dz * dz);

        // Продвигаем угол по орбите
        double angularSpeed = orbitSpeed.get() / Math.max(orbitRadius.get(), 0.5);
        orbitAngle += angularSpeed;

        // Целевая точка на орбите
        double targetX = bp.x + Math.cos(orbitAngle) * orbitRadius.get();
        double targetZ = bp.z + Math.sin(orbitAngle) * orbitRadius.get();

        // Вектор к целевой точке
        double vx = targetX - pp.x;
        double vz = targetZ - pp.z;

        // Ограничиваем шаг
        double stepLen = Math.sqrt(vx * vx + vz * vz);
        double maxStep = orbitSpeed.get();
        if (stepLen > maxStep && stepLen > 1e-6) {
            vx = vx / stepLen * maxStep;
            vz = vz / stepLen * maxStep;
        }

        // Мягкая коррекция радиуса
        if (dist > 0.01) {
            double radialError = dist - orbitRadius.get();
            vx += (dx / dist) * radialError * -0.3;
            vz += (dz / dist) * radialError * -0.3;
        }

        // Применяем движение
        Vec3 vel = mc.player.getDeltaMovement();
        mc.player.setDeltaMovement(vx, vel.y, vz);

        // Накапливаем заряд в направлении текущего движения
        double moveLen = Math.sqrt(vx * vx + vz * vz);
        if (moveLen > 0.01) {
            chargeX += (vx / moveLen) * chargePerTick.get();
            chargeZ += (vz / moveLen) * chargePerTick.get();
        }

        // Ограничиваем максимальный заряд
        double chargeMag = Math.sqrt(chargeX * chargeX + chargeZ * chargeZ);
        if (chargeMag > maxCharge.get()) {
            double scale = maxCharge.get() / chargeMag;
            chargeX *= scale;
            chargeZ *= scale;
        }
    }

    private double getChargeLevel() {
        double mag = Math.sqrt(chargeX * chargeX + chargeZ * chargeZ);
        return mag / maxCharge.get();
    }

    // ==========================================================
    // AUTO MOUNT
    // ==========================================================
    private void tryMount(Entity boat) {
        // Проверяем дистанцию — садиться можно только в пределах досягаемости
        if (mc.player.distanceTo(boat) > 3.5) return;

        // Садимся. Пакет посадки уходит на сервер.
        // Скорость НЕ трогаем здесь — иначе BadPacket (Grim видит управление
        // транспортом до подтверждения посадки).
        mc.player.startRiding(boat, true, true);

        // Откладываем применение заряда на следующий тик,
        // когда сервер подтвердит посадку и Grim обновит состояние.
        pendingVelocityApply = true;

        // Сбрасываем орбиту, но НЕ заряд — он применится на следующем тике.
        pendingMount = false;
        orbitInit = false;
    }

    // ==========================================================
    // BOAT FLY
    // ==========================================================
    private void handleBoatFly() {
        Entity vehicle = mc.player.getVehicle();
        if (vehicle == null) return;

        Vec3 vel = vehicle.getDeltaMovement();
        if (mc.options.keyJump.isDown()) {
            vehicle.setDeltaMovement(vel.x, flySpeed.get(), vel.z);
        } else if (slowFalling.get() && vel.y < 0) {
            vehicle.setDeltaMovement(vel.x, 0, vel.z);
        }
    }

    // ==========================================================
    // HELPERS
    // ==========================================================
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

    private boolean isBoatInFront(Entity boat) {
        Vec3 look = mc.player.getLookAngle();
        Vec3 to = boat.position().subtract(mc.player.position());
        return (look.x * to.x + look.z * to.z) > 0;
    }
}
