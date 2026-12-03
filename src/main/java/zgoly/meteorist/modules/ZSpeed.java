package zgoly.meteorist.modules;

import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import zgoly.meteorist.Meteorist;

import java.util.List;

public class ZSpeed extends Module {
    private final SettingGroup sgGeneral = settings.getDefaultGroup();

    public enum Mode {
        ShulkerOpenSpeed,
        ShulkerJumpStrafe,
        AirBuffer,
        BoatBuffer,
        BoatOrbit
    }

    private final Setting<Mode> mode = sgGeneral.add(new EnumSetting.Builder<Mode>()
            .name("mode")
            .description("BoatBuffer — AirBuffer с активацией над лодкой (рабочий метод). BoatOrbit — кручение вокруг лодки.")
            .defaultValue(Mode.BoatBuffer)
            .build()
    );

    // ====== Shulker ======
    private final Setting<Double> speedMultiplier = sgGeneral.add(new DoubleSetting.Builder()
            .name("speed-multiplier").description("Множитель скорости (Shulker).")
            .defaultValue(1.2).min(1.0).sliderMax(1.5)
            .visible(() -> mode.get() == Mode.ShulkerOpenSpeed || mode.get() == Mode.ShulkerJumpStrafe)
            .build()
    );

    private final Setting<Integer> openDelay = sgGeneral.add(new IntSetting.Builder()
            .name("open-delay").description("Задержка после открытия шалкера.")
            .defaultValue(2).min(0).sliderMax(10)
            .visible(() -> mode.get() == Mode.ShulkerOpenSpeed || mode.get() == Mode.ShulkerJumpStrafe)
            .build()
    );

    // ====== AirBuffer / BoatBuffer ======
    private final Setting<Double> bufferRate = sgGeneral.add(new DoubleSetting.Builder()
            .name("buffer-rate").description("Скорость накопления импульса за тик.")
            .defaultValue(0.250).min(0.01).sliderMax(0.5)
            .visible(() -> mode.get() == Mode.AirBuffer || mode.get() == Mode.BoatBuffer)
            .build()
    );

    private final Setting<Integer> bufferTicks = sgGeneral.add(new IntSetting.Builder()
            .name("buffer-ticks").description("Сколько тиков копить импульс.")
            .defaultValue(5).min(3).sliderMax(10)
            .visible(() -> mode.get() == Mode.AirBuffer || mode.get() == Mode.BoatBuffer)
            .build()
    );

    private final Setting<Boolean> releaseAtApex = sgGeneral.add(new BoolSetting.Builder()
            .name("release-at-apex").description("Выбрасывать только на пике прыжка.")
            .defaultValue(true)
            .visible(() -> mode.get() == Mode.AirBuffer || mode.get() == Mode.BoatBuffer)
            .build()
    );

    // ====== Boat-specific ======
    private final Setting<Double> boatScanRadius = sgGeneral.add(new DoubleSetting.Builder()
            .name("boat-scan-radius").description("Радиус поиска лодок.")
            .defaultValue(4.0).min(1.0).sliderMax(8.0)
            .visible(() -> mode.get() == Mode.BoatBuffer || mode.get() == Mode.BoatOrbit)
            .build()
    );

    private final Setting<Double> jumpTriggerDistance = sgGeneral.add(new DoubleSetting.Builder()
            .name("jump-trigger-distance").description("Дистанция для прыжка к лодке.")
            .defaultValue(2.0).min(0.5).sliderMax(4.0)
            .visible(() -> mode.get() == Mode.BoatBuffer || mode.get() == Mode.BoatOrbit)
            .build()
    );

    private final Setting<Double> bufferBoatRadius = sgGeneral.add(new DoubleSetting.Builder()
            .name("buffer-boat-radius").description("Горизонтальный радиус активации буфера над лодкой.")
            .defaultValue(2.0).min(0.5).sliderMax(4.0)
            .visible(() -> mode.get() == Mode.BoatBuffer || mode.get() == Mode.BoatOrbit)
            .build()
    );

    private final Setting<Boolean> autoPlaceBoat = sgGeneral.add(new BoolSetting.Builder()
            .name("auto-place-boat").description("Авто-установка лодки, если рядом нет.")
            .defaultValue(false)
            .visible(() -> mode.get() == Mode.BoatBuffer || mode.get() == Mode.BoatOrbit)
            .build()
    );

    // ====== BoatOrbit ======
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

    // ====== State ======
    private boolean shulkerOpen = false;
    private int delayTicks = 0;
    private double bufferedX = 0, bufferedZ = 0;
    private int bufferTickCounter = 0;
    private boolean bufferReleased = false;
    private int boatPlaceCooldown = 0;

    public ZSpeed() {
        super(Meteorist.CATEGORY, "z-speed", "Grim speed bypass (AirBuffer / BoatBuffer / BoatOrbit).");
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
        shulkerOpen = false;
        delayTicks = 0;
        bufferedX = 0; bufferedZ = 0;
        bufferTickCounter = 0;
        bufferReleased = false;
        boatPlaceCooldown = 0;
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
            case ShulkerOpenSpeed -> handleShulkerOpenSpeed();
            case ShulkerJumpStrafe -> handleShulkerJumpStrafe();
            case AirBuffer -> handleAirBuffer();
            case BoatBuffer -> handleBoatBuffer();
            case BoatOrbit -> handleBoatOrbit();
        }
    }

    // ==========================================================
    // SHULKER
    // ==========================================================
    private void handleShulkerOpenSpeed() {
        if (!shulkerOpen) { tryOpenShulker(); return; }
        if (delayTicks > 0) { delayTicks--; return; }
        if (!mc.player.input.hasForwardImpulse()) return;
        double mult = speedMultiplier.get();
        Vec3 d = mc.player.getDeltaMovement();
        mc.player.setDeltaMovement(d.x * mult, d.y, d.z * mult);
    }

    private void handleShulkerJumpStrafe() {
        if (!shulkerOpen) { tryOpenShulker(); return; }
        if (delayTicks > 0) { delayTicks--; return; }
        if (mc.player.onGround() && mc.player.input.hasForwardImpulse()) {
            mc.player.jumpFromGround();
        }
        if (!mc.player.onGround() && mc.player.getDeltaMovement().y < 0) {
            double mult = speedMultiplier.get();
            Vec3 d = mc.player.getDeltaMovement();
            mc.player.setDeltaMovement(d.x * mult, d.y, d.z * mult);
        }
    }

    private void tryOpenShulker() {
        int slot = InvUtils.findInHotbar(s -> s.is(Items.SHULKER_BOX)).slot();
        if (slot == -1) return;
        InvUtils.swap(slot, true);
        mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND);
        InvUtils.swapBack();
        shulkerOpen = true;
        delayTicks = openDelay.get();
    }

    // ==========================================================
    // AIR BUFFER
    // ==========================================================
    private void handleAirBuffer() {
        if (mc.player.onGround()) { resetBuffer(); return; }
        applyBufferLogic();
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
    // BOAT BUFFER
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

    // ==========================================================
    // BOAT ORBIT
    // ==========================================================
    private void handleBoatOrbit() {
        if (boatPlaceCooldown > 0) { boatPlaceCooldown--; return; }

        Entity boat = findBoatNearby(boatScanRadius.get());
        if (boat == null) {
            if (autoPlaceBoat.get()) tryPlaceBoat();
            return;
        }

        if (mc.player.onGround()) {
            mc.player.jumpFromGround();
            return;
        }

        if (!isPlayerOverBoat(boat)) return;

        Vec3 boatPos = boat.position();
        Vec3 playerPos = mc.player.position();
        double dx = playerPos.x - boatPos.x;
        double dz = playerPos.z - boatPos.z;
        double dist = Math.sqrt(dx * dx + dz * dz);
        if (dist < 0.01) return;

        double tx = -dz / dist;
        double tz =  dx / dist;

        double radialError = dist - orbitRadius.get();
        double rx = (dx / dist) * radialError * -0.5;
        double rz = (dz / dist) * radialError * -0.5;

        double speed = orbitSpeed.get();
        mc.player.setDeltaMovement(
                tx * speed + rx,
                mc.player.getDeltaMovement().y,
                tz * speed + rz
        );
    }

    // ==========================================================
    // УТИЛИТЫ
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
