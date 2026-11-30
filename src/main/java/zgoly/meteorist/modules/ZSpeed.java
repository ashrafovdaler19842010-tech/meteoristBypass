package zgoly.meteorist.modules;

import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import zgoly.meteorist.Meteorist;

import java.util.List;

public class ZSpeed extends Module {
    private final SettingGroup sgGeneral = settings.getDefaultGroup();

    public enum Mode {
        BoatBuffer,
        BoatOrbit
    }

    private final Setting<Mode> mode = sgGeneral.add(new EnumSetting.Builder<Mode>()
            .name("mode")
            .description("BoatBuffer — буфер над лодкой. BoatOrbit — кручение вокруг лодки.")
            .defaultValue(Mode.BoatOrbit)
            .build()
    );

    // ====== Buffer (BoatBuffer) ======
    private final Setting<Double> bufferRate = sgGeneral.add(new DoubleSetting.Builder()
            .name("buffer-rate").description("Скорость накопления импульса за тик.")
            .defaultValue(0.250).min(0.01).sliderMax(0.5)
            .visible(() -> mode.get() == Mode.BoatBuffer)
            .build()
    );

    private final Setting<Integer> bufferTicks = sgGeneral.add(new IntSetting.Builder()
            .name("buffer-ticks").description("Сколько тиков копить импульс.")
            .defaultValue(5).min(3).sliderMax(10)
            .visible(() -> mode.get() == Mode.BoatBuffer)
            .build()
    );

    private final Setting<Boolean> releaseAtApex = sgGeneral.add(new BoolSetting.Builder()
            .name("release-at-apex").description("Выбрасывать только на пике прыжка.")
            .defaultValue(true)
            .visible(() -> mode.get() == Mode.BoatBuffer)
            .build()
    );

    // ====== Common boat ======
    private final Setting<Double> boatScanRadius = sgGeneral.add(new DoubleSetting.Builder()
            .name("boat-scan-radius").description("Радиус поиска лодок.")
            .defaultValue(4.0).min(1.0).sliderMax(8.0)
            .build()
    );

    private final Setting<Double> jumpTriggerDistance = sgGeneral.add(new DoubleSetting.Builder()
            .name("jump-trigger-distance").description("Дистанция для прыжка к лодке.")
            .defaultValue(2.0).min(0.5).sliderMax(4.0)
            .build()
    );

    private final Setting<Double> bufferBoatRadius = sgGeneral.add(new DoubleSetting.Builder()
            .name("buffer-boat-radius").description("Горизонтальный радиус активации над лодкой.")
            .defaultValue(2.0).min(0.5).sliderMax(4.0)
            .build()
    );

    private final Setting<Boolean> autoPlaceBoat = sgGeneral.add(new BoolSetting.Builder()
            .name("auto-place-boat").description("Авто-установка лодки, если рядом нет.")
            .defaultValue(false)
            .build()
    );

    // ====== Orbit (BoatOrbit) ======
    private final Setting<Double> orbitRadius = sgGeneral.add(new DoubleSetting.Builder()
            .name("orbit-radius").description("Радиус кручения вокруг лодки.")
            .defaultValue(1.5).min(0.8).sliderMax(2.5)
            .visible(() -> mode.get() == Mode.BoatOrbit)
            .build()
    );

    private final Setting<Double> orbitSpeed = sgGeneral.add(new DoubleSetting.Builder()
            .name("orbit-speed").description("Скорость кручения (блоков/тик).")
            .defaultValue(0.35).min(0.1).sliderMax(0.8)
            .visible(() -> mode.get() == Mode.BoatOrbit)
            .build()
    );

    private final Setting<Double> centerPullStrength = sgGeneral.add(new DoubleSetting.Builder()
            .name("center-pull").description("Сила притяжения к центру лодки при падении.")
            .defaultValue(0.7).min(0.1).sliderMax(1.5)
            .visible(() -> mode.get() == Mode.BoatOrbit)
            .build()
    );

    private final Setting<Double> minOrbitRadius = sgGeneral.add(new DoubleSetting.Builder()
            .name("min-orbit-radius").description("Минимальный радиус, ниже которого считаемся в центре и начинаем новый виток.")
            .defaultValue(0.25).min(0.05).sliderMax(0.8)
            .visible(() -> mode.get() == Mode.BoatOrbit)
            .build()
    );

    // ====== State ======
    private double bufferedX = 0, bufferedZ = 0;
    private int bufferTickCounter = 0;
    private boolean bufferReleased = false;
    private int boatPlaceCooldown = 0;

    // для орбиты
    private double orbitAngle = 0.0;       // сохранённый угол вращения
    private double orbitDir = 1.0;         // направление вращения (+/-)
    private boolean orbitInit = false;
    private boolean orbitLanded = false;

    public ZSpeed() {
        super(Meteorist.CATEGORY, "z-speed", "Grim speed bypass (BoatBuffer / BoatOrbit).");
    }

    @Override
    public void onActivate() {
        resetAll();
    }

    @Override
    public void onDeactivate() {
        if (mc.player != null) {
            try { mc.player.closeContainer(); } catch (Exception ignored) {}
        }
        resetAll();
    }

    private void resetAll() {
        bufferedX = 0; bufferedZ = 0;
        bufferTickCounter = 0;
        bufferReleased = false;
        boatPlaceCooldown = 0;
        orbitAngle = 0.0;
        orbitDir = 1.0;
        orbitInit = false;
        orbitLanded = false;
    }

    private void resetBuffer() {
        bufferedX = 0; bufferedZ = 0;
        bufferTickCounter = 0;
        bufferReleased = false;
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.level == null) return;

        switch (mode.get()) {
            case BoatBuffer -> handleBoatBuffer();
            case BoatOrbit -> handleBoatOrbit();
        }
    }

    // ==========================================================
    // BOAT BUFFER (без изменений по сути)
    // ==========================================================
    private void handleBoatBuffer() {
        if (boatPlaceCooldown > 0) { boatPlaceCooldown--; return; }

        Entity boat = findBoatNearby(boatScanRadius.get());

        if (boat == null) {
            if (autoPlaceBoat.get()) tryPlaceBoat();
            if (mc.player.onGround()) resetBuffer();
            return;
        }

        if (mc.player.onGround() && mc.player.input.hasForwardImpulse() && isBoatInFront(boat)) {
            if (horizontalDistance(mc.player.position(), boat.position()) < jumpTriggerDistance.get()) {
                mc.player.jumpFromGround();
            }
        }

        if (!mc.player.onGround() && isPlayerOverBoat(boat)) {
            applyBufferLogic();
        } else if (mc.player.onGround()) {
            resetBuffer();
        }
    }

    private void applyBufferLogic() {
        if (mc.player.getDeltaMovement().y > 0 && !bufferReleased) {
            bufferTickCounter++;
            Vec3 look = mc.player.getLookAngle();
            bufferedX += look.x * bufferRate.get();
            bufferedZ += look.z * bufferRate.get();

            boolean release = releaseAtApex.get()
                    ? bufferTickCounter >= bufferTicks.get() && Math.abs(mc.player.getDeltaMovement().y) < 0.05
                    : bufferTickCounter >= bufferTicks.get();

            if (release) {
                Vec3 d = mc.player.getDeltaMovement();
                mc.player.setDeltaMovement(d.x + bufferedX, d.y, d.z + bufferedZ);
                bufferReleased = true;
            }
        }
    }

    // ==========================================================
    // BOAT ORBIT
    // На подъёме — крутим по орбите вокруг лодки.
    // При падении (y < 0) — тянем к центру лодки, чтобы приземлиться на неё.
    // Приземлились — прыгаем снова, цикл продолжается с сохранённым углом.
    // ==========================================================
    private void handleBoatOrbit() {
        if (boatPlaceCooldown > 0) { boatPlaceCooldown--; return; }

        // Не крутимся, если сидим в лодке
        if (mc.player.isPassenger()) return;

        Entity boat = findBoatNearby(boatScanRadius.get());
        if (boat == null) {
            if (autoPlaceBoat.get()) tryPlaceBoat();
            orbitInit = false;
            return;
        }

        Vec3 boatPos = boat.position();
        Vec3 playerPos = mc.player.position();

        // ===== На земле =====
        if (mc.player.onGround()) {
            // Сброс флага приземления, чтобы при следующем прыжке снова включилась логика
            orbitLanded = false;

            // Прыгаем к лодке, если движемся вперёд и лодка впереди/близко
            if (mc.player.input.hasForwardImpulse() && isBoatInFront(boat)
                    && horizontalDistance(playerPos, boatPos) < jumpTriggerDistance.get()) {

                // Инициализация угла: если стоим почти в центре — стартуем от направления взгляда,
                // иначе от текущего положения вокруг лодки
                double dx0 = playerPos.x - boatPos.x;
                double dz0 = playerPos.z - boatPos.z;
                double d0 = Math.sqrt(dx0 * dx0 + dz0 * dz0);
                if (d0 < minOrbitRadius.get()) {
                    Vec3 look = mc.player.getLookAngle();
                    orbitAngle = Math.atan2(look.z, look.x);
                } else {
                    orbitAngle = Math.atan2(dz0, dx0);
                }
                orbitInit = true;
                mc.player.jumpFromGround();
            }
            return;
        }

        // ===== В воздухе =====
        if (!isPlayerOverBoat(boat)) return;

        double dx = playerPos.x - boatPos.x;
        double dz = playerPos.z - boatPos.z;
        double dist = Math.sqrt(dx * dx + dz * dz);

        // Если угол не инициализирован — берём текущий
        if (!orbitInit) {
            if (dist < minOrbitRadius.get()) {
                Vec3 look = mc.player.getLookAngle();
                orbitAngle = Math.atan2(look.z, look.x);
            } else {
                orbitAngle = Math.atan2(dz, dx);
            }
            orbitInit = true;
        }

        Vec3 vel = mc.player.getDeltaMovement();
        boolean falling = vel.y < 0.0;

        if (falling) {
            // ===== Почти упал — тянем к центру лодки =====
            if (dist > 0.01) {
                double pull = centerPullStrength.get();
                double nx = -(dx / dist) * pull;
                double nz = -(dz / dist) * pull;
                // Гасим горизонталь, оставляем только притяжение к центру + вертикаль
                mc.player.setDeltaMovement(nx, vel.y, nz);
            }
            // Если почти в центре — просто падаем, дальше приземление на лодку
        } else {
            // ===== Подъём — крутим по орбите =====
            // Продвигаем сохранённый угол
            double angSpeed = orbitSpeed.get() / Math.max(orbitRadius.get(), 0.5);
            orbitAngle += angSpeed * orbitDir;

            // Целевая точка на орбите
            double targetX = boatPos.x + Math.cos(orbitAngle) * orbitRadius.get();
            double targetZ = boatPos.z + Math.sin(orbitAngle) * orbitRadius.get();

            // Вектор к целевой точке
            double vx = targetX - playerPos.x;
            double vz = targetZ - playerPos.z;

            // Ограничиваем скорость шага
            double stepLen = Math.sqrt(vx * vx + vz * vz);
            double maxStep = orbitSpeed.get();
            if (stepLen > maxStep && stepLen > 1e-6) {
                vx = vx / stepLen * maxStep;
                vz = vz / stepLen * maxStep;
            }

            // Мягкая коррекция радиуса (на случай если отклонились)
            if (dist > 0.01) {
                double radialError = dist - orbitRadius.get();
                vx += (dx / dist) * radialError * -0.3;
                vz += (dz / dist) * radialError * -0.3;
            }

            mc.player.setDeltaMovement(vx, vel.y, vz);

            // Если ушли слишком далеко от орбиты по вертикали — не трогаем
        }
    }

    // ==========================================================
    // HELPERS
    // ==========================================================
    private Entity findBoatNearby(double radius) {
        AABB aabb = mc.player.getBoundingBox().inflate(radius);
        List<Entity> boats = mc.level.getEntitiesOfClass(Entity.class, aabb, this::isBoatEntity);
        return boats.isEmpty() ? null : boats.get(0);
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

    private boolean isPlayerOverBoat(Entity boat) {
        double dx = mc.player.getX() - boat.getX();
        double dz = mc.player.getZ() - boat.getZ();
        double horiz = Math.sqrt(dx * dx + dz * dz);
        boolean above = mc.player.getY() > boat.getY() + 0.2;
        return horiz < bufferBoatRadius.get() && above;
    }

    private double horizontalDistance(Vec3 a, Vec3 b) {
        double dx = a.x - b.x, dz = a.z - b.z;
        return Math.sqrt(dx * dx + dz * dz);
    }

    private void tryPlaceBoat() {
        if (mc.player.getLookAngle().y > 0.5) return;

        int slot = InvUtils.findInHotbar(s -> {
            String n = s.getItem().toString().toLowerCase();
            return n.contains("boat") || n.contains("raft");
        }).slot();
        if (slot == -1) return;

        InvUtils.swap(slot, true);
        mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND);
        InvUtils.swapBack();
        boatPlaceCooldown = 3;
    }
}
