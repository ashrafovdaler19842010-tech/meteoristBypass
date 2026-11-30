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

import java.util.List;

public class ZSpeed extends Module {
    private final SettingGroup sgBoat = settings.createGroup("Boat Inertia");
    private final SettingGroup sgTeleport = settings.createGroup("Teleport Save");

    // ===== Boat Inertia =====
    private final Setting<Boolean> boatInertia = sgBoat.add(new BoolSetting.Builder()
            .name("boat-inertia").description("Накапливать скорость на лодке / над ней.")
            .defaultValue(true).build());

    private final Setting<Double> boatScanRadius = sgBoat.add(new DoubleSetting.Builder()
            .name("boat-scan-radius").description("Радиус поиска лодки.")
            .defaultValue(4.0).min(1.0).sliderMax(8.0)
            .visible(boatInertia::get).build());

    private final Setting<Double> inertiaGain = sgBoat.add(new DoubleSetting.Builder()
            .name("inertia-gain").description("Скорость накопления импульса за тик (блоков/тик).")
            .defaultValue(0.02).min(0.005).sliderMax(0.05)
            .visible(boatInertia::get).build());

    private final Setting<Double> maxInertia = sgBoat.add(new DoubleSetting.Builder()
            .name("max-inertia").description("Максимальная накопленная скорость (блоков/тик).")
            .defaultValue(0.8).min(0.2).sliderMax(1.5)
            .visible(boatInertia::get).build());

    // ===== Teleport Save =====
    private final Setting<Boolean> teleportSave = sgTeleport.add(new BoolSetting.Builder()
            .name("teleport-save").description("Сохранять скорость и прыжок при телепортации.")
            .defaultValue(true).build());

    private final Setting<Boolean> onlyInVehicle = sgTeleport.add(new BoolSetting.Builder()
            .name("only-in-vehicle").description("Работать только если телепорт происходит в лодке (Grim не ресетит velocity транспорта).")
            .defaultValue(false)
            .visible(teleportSave::get).build());

    private final Setting<Integer> restoreDelay = sgTeleport.add(new IntSetting.Builder()
            .name("restore-delay").description("Задержка перед восстановлением скорости (тики). 0 = сразу.")
            .defaultValue(1).min(0).sliderMax(10)
            .visible(teleportSave::get).build());

    // ===== State =====
    private double boatBufferX = 0, boatBufferZ = 0;
    private double savedX = 0, savedY = 0, savedZ = 0;
    private boolean savedOnGround = false;
    private boolean hasSaved = false;
    private int restoreTimer = 0;

    public ZSpeed() {
        super(Meteorist.CATEGORY, "z-speed", "Сохранение скорости/прыжка + инерция на лодке.");
    }

    @Override
    public void onActivate() {
        boatBufferX = 0; boatBufferZ = 0;
        savedX = 0; savedY = 0; savedZ = 0;
        savedOnGround = false;
        hasSaved = false;
        restoreTimer = 0;
    }

    @Override
    public void onDeactivate() {
        boatBufferX = 0; boatBufferZ = 0;
        hasSaved = false;
        restoreTimer = 0;
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.level == null) return;

        // 1. Телепорт: если есть сохранение и таймер отработал — восстанавливаем
        if (hasSaved) {
            if (restoreTimer > 0) {
                restoreTimer--;
            } else {
                applySavedVelocity();
                hasSaved = false;
            }
        }

        // 2. Инерция на лодке
        if (boatInertia.get()) handleBoatInertia();
    }

    /**
     * Перехватываем пакет телепортации ДО того, как клиент применит новую позицию.
     * В этот момент у игрока ещё старая скорость и состояние onGround.
     */
    @EventHandler
    private void onPacketReceive(PacketEvent.Receive event) {
        if (!teleportSave.get()) return;
        if (mc.player == null) return;
        if (!(event.packet instanceof ClientboundPlayerPositionPacket)) return;

        // Если нужно — проверяем, что мы в транспорте
        if (onlyInVehicle.get() && !mc.player.isPassenger()) return;

        // Сохраняем текущее состояние
        Vec3 v = mc.player.getDeltaMovement();
        savedX = v.x;
        savedY = v.y;
        savedZ = v.z;
        savedOnGround = mc.player.onGround();
        hasSaved = true;
        restoreTimer = restoreDelay.get();

        // Сбрасываем накопленную инерцию лодки, чтобы не удвоить скорость после ТП
        boatBufferX = 0;
        boatBufferZ = 0;
    }

    private void applySavedVelocity() {
        if (mc.player == null) return;

        // Восстанавливаем скорость
        mc.player.setDeltaMovement(savedX, savedY, savedZ);

        // Восстанавливаем "прыжок", если игрок был на земле
        if (savedOnGround) {
            // Принудительно ставим onGround = true, чтобы клиент считал, что можно прыгать
            mc.player.setOnGround(true);
        }
    }

    // ==========================================================
    // BOAT INERTIA
    // ==========================================================
    private void handleBoatInertia() {
        Entity boat = findBoatNearby(boatScanRadius.get());
        if (boat == null) return;

        // Накапливаем инерцию, пока игрок в лодке или над ней
        boolean inBoat = mc.player.isPassenger() && mc.player.getVehicle() == boat;
        boolean aboveBoat = !mc.player.isPassenger() && isPlayerAboveBoat(boat);

        if (!inBoat && !aboveBoat) return;

        // Направление взгляда (горизонтальное)
        Vec3 look = mc.player.getLookAngle();
        double len = Math.sqrt(look.x * look.x + look.z * look.z);
        if (len < 0.01) return;

        double dirX = look.x / len;
        double dirZ = look.z / len;

        // Накапливаем импульс
        boatBufferX += dirX * inertiaGain.get();
        boatBufferZ += dirZ * inertiaGain.get();

        // Ограничиваем максимальную накопленную скорость
        double bufferedSpeed = Math.sqrt(boatBufferX * boatBufferX + boatBufferZ * boatBufferZ);
        if (bufferedSpeed > maxInertia.get()) {
            double scale = maxInertia.get() / bufferedSpeed;
            boatBufferX *= scale;
            boatBufferZ *= scale;
        }

        // Применяем к игроку (или к лодке, если сидим в ней)
        if (inBoat) {
            // Если сидим в лодке — ускоряем саму лодку
            Vec3 boatVel = boat.getDeltaMovement();
            boat.setDeltaMovement(
                    boatVel.x + boatBufferX * 0.1,
                    boatVel.y,
                    boatVel.z + boatBufferZ * 0.1
            );
        } else {
            // Если над лодкой — ускоряем игрока
            Vec3 pv = mc.player.getDeltaMovement();
            mc.player.setDeltaMovement(pv.x + boatBufferX * 0.1, pv.y, pv.z + boatBufferZ * 0.1);
        }
    }

    private Entity findBoatNearby(double radius) {
        AABB aabb = mc.player.getBoundingBox().inflate(radius);
        List<Entity> boats = mc.level.getEntitiesOfClass(Entity.class, aabb, this::isBoatEntity);
        return boats.isEmpty() ? null : boats.get(0);
    }

    private boolean isBoatEntity(Entity e) {
        String n = e.getClass().getSimpleName().toLowerCase();
        return n.contains("boat") || n.contains("raft");
    }

    private boolean isPlayerAboveBoat(Entity boat) {
        double dx = mc.player.getX() - boat.getX();
        double dz = mc.player.getZ() - boat.getZ();
        double horiz = Math.sqrt(dx * dx + dz * dz);
        return horiz < 2.0 && mc.player.getY() > boat.getY() + 0.2;
    }
}
