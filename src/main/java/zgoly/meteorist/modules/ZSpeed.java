package zgoly.meteorist.modules;

import meteordevelopment.meteorclient.events.packets.PacketEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import zgoly.meteorist.Meteorist;

import java.util.Comparator;
import java.util.List;

public class ZSpeed extends Module {
    private final SettingGroup sgOrbit = settings.createGroup("Orbit & Charge");
    private final SettingGroup sgTeleport = settings.createGroup("Teleport");
    private final SettingGroup sgFly = settings.createGroup("Boat Fly");

    // ===== Orbit & Charge =====
    private final Setting<Boolean> enabled = sgOrbit.add(new BoolSetting.Builder()
            .name("enabled")
            .description("Включить орбитальный разгон лодки.")
            .defaultValue(true)
            .build());

    private final Setting<Double> scanRadius = sgOrbit.add(new DoubleSetting.Builder()
            .name("scan-radius")
            .description("Радиус поиска лодки.")
            .defaultValue(5.0)
            .min(2.0)
            .sliderMax(8.0)
            .build());

    private final Setting<Double> orbitRadius = sgOrbit.add(new DoubleSetting.Builder()
            .name("orbit-radius")
            .description("Радиус кручения вокруг лодки.")
            .defaultValue(1.8)
            .min(0.8)
            .sliderMax(3.0)
            .build());

    private final Setting<Double> orbitSpeed = sgOrbit.add(new DoubleSetting.Builder()
            .name("orbit-speed")
            .description("Скорость движения по орбите (блоков/тик).")
            .defaultValue(0.35)
            .min(0.15)
            .sliderMax(0.7)
            .build());

    private final Setting<Double> chargePerTick = sgOrbit.add(new DoubleSetting.Builder()
            .name("charge-per-tick")
            .description("Сколько скорости накапливается за тик на орбите.")
            .defaultValue(0.04)
            .min(0.01)
            .sliderMax(0.1)
            .build());

    private final Setting<Double> maxCharge = sgOrbit.add(new DoubleSetting.Builder()
            .name("max-charge")
            .description("Максимальный накопленный горизонтальный импульс (блоков/тик).")
            .defaultValue(0.9)
            .min(0.3)
            .sliderMax(1.5)
            .build());

    // ===== Teleport =====
    private final Setting<Boolean> autoTeleport = sgTeleport.add(new BoolSetting.Builder()
            .name("auto-teleport")
            .description("Автоматически выполнять /warp warden при полном заряде.")
            .defaultValue(true)
            .build());

    private final Setting<String> teleportCommand = sgTeleport.add(new StringSetting.Builder()
            .name("teleport-command")
            .description("Команда телепортации (без слэша).")
            .defaultValue("warp warden")
            .visible(autoTeleport::get)
            .build());

    private final Setting<Integer> teleportDelay = sgTeleport.add(new IntSetting.Builder()
            .name("teleport-delay")
            .description("Задержка перед телепортацией (тики).")
            .defaultValue(2)
            .min(0)
            .sliderMax(10)
            .visible(autoTeleport::get)
            .build());

    private final Setting<Double> mountThreshold = sgTeleport.add(new DoubleSetting.Builder()
            .name("mount-threshold")
            .description("Порог заряда (0–1), после которого телепортируемся.")
            .defaultValue(0.9)
            .min(0.5)
            .sliderMax(1.0)
            .visible(autoTeleport::get)
            .build());

    // ===== Fly =====
    private final Setting<Boolean> boatFly = sgFly.add(new BoolSetting.Builder()
            .name("boat-fly")
            .description("Позволяет лодке летать вверх при нажатии пробела.")
            .defaultValue(false)
            .build());

    private final Setting<Double> flySpeed = sgFly.add(new DoubleSetting.Builder()
            .name("fly-speed")
            .description("Вертикальная скорость полёта (блоков/тик).")
            .defaultValue(0.4)
            .min(0.1)
            .sliderMax(1.0)
            .visible(boatFly::get)
            .build());

    private final Setting<Boolean> slowFalling = sgFly.add(new BoolSetting.Builder()
            .name("slow-falling")
            .description("Не падать, когда не летишь вверх.")
            .defaultValue(true)
            .visible(boatFly::get)
            .build());

    // ===== State =====
    private double chargeX = 0, chargeZ = 0;
    private double orbitAngle = 0;
    private boolean orbitInit = false;
    private int teleportTimer = 0;
    private boolean pendingTeleport = false;
    private boolean pendingVelocityApply = false;
    private double savedChargeX = 0, savedChargeZ = 0;
    private int postTeleportTicks = 0;
    private static final int POST_TELEPORT_APPLY_TICKS = 4;

    public ZSpeed() {
        super(Meteorist.CATEGORY, "z-speed", "Boat orbit charge → auto teleport → continue speed.");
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
        teleportTimer = 0;
        pendingTeleport = false;
        pendingVelocityApply = false;
        savedChargeX = 0; savedChargeZ = 0;
        postTeleportTicks = 0;
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.level == null) return;
        if (!enabled.get()) return;

        // ===== Пост-телепорт: плавное применение сохранённой скорости к лодке =====
        if (postTeleportTicks > 0) {
            postTeleportTicks--;
            applySavedVelocityGradually();
            if (postTeleportTicks == 0) {
                savedChargeX = 0;
                savedChargeZ = 0;
            }
        }

        // ===== Отложенное применение скорости после посадки (если без телепорта) =====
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

        // ===== Если уже в лодке — только опциональный флай =====
        if (mc.player.isPassenger()) {
            if (boatFly.get()) handleBoatFly();
            return;
        }

        // ===== Ищем лодку =====
        Entity boat = findNearestBoat(scanRadius.get());
        if (boat == null) return;

        // ===== Планируем телепорт при полном заряде =====
        double chargeLevel = getChargeLevel();
        if (autoTeleport.get() && chargeLevel >= mountThreshold.get()) {
            if (!pendingTeleport) {
                pendingTeleport = true;
                teleportTimer = teleportDelay.get();
            } else if (teleportTimer > 0) {
                teleportTimer--;
            } else {
                // Сохраняем заряд перед телепортом
                savedChargeX = chargeX;
                savedChargeZ = chargeZ;

                // Выполняем команду телепортации
                if (mc.player.connection != null) {
                    mc.player.connection.sendCommand(teleportCommand.get());
                }

                // Сбрасываем заряд и орбиту
                chargeX = 0;
                chargeZ = 0;
                pendingTeleport = false;
                orbitInit = false;
                return;
            }
        } else {
            pendingTeleport = false;
        }

        // ===== Орбита =====
        if (mc.player.onGround()) {
            if (mc.player.input.hasForwardImpulse() && isBoatInFront(boat)) {
                initOrbitAngle(boat);
                mc.player.jumpFromGround();
            }
            return;
        }

        orbitAroundBoat(boat);
    }

    /**
     * Перехватываем пакет телепортации. В этот момент скорость лодки ещё не сброшена
     * (Grim не ресетит velocity транспорта при телепортации).
     */
    @EventHandler
    private void onPacketReceive(PacketEvent.Receive event) {
        if (!(event.packet instanceof ClientboundPlayerPositionPacket)) return;
        if (mc.player == null) return;

        // Активируем пост-телепорт применение скорости
        if (savedChargeX != 0 || savedChargeZ != 0) {
            postTeleportTicks = POST_TELEPORT_APPLY_TICKS;
        }
    }

    private void applySavedVelocityGradually() {
        if (mc.player == null || !mc.player.isPassenger()) return;
        Entity vehicle = mc.player.getVehicle();
        if (vehicle == null) return;

        // Плавно добавляем сохранённую скорость частями
        double fraction = 1.0 / POST_TELEPORT_APPLY_TICKS;
        Vec3 boatVel = vehicle.getDeltaMovement();
        vehicle.setDeltaMovement(
                boatVel.x + savedChargeX * fraction,
                boatVel.y,
                boatVel.z + savedChargeZ * fraction
        );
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
