package zgoly.meteorist.modules;

import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import zgoly.meteorist.Meteorist;

import java.util.Comparator;
import java.util.List;

public class ZSpeed extends Module {
    private final SettingGroup sgGeneral = settings.getDefaultGroup();

    private final Setting<Double> scanRadius = sgGeneral.add(new DoubleSetting.Builder()
            .name("scan-radius").defaultValue(5.0).min(2.0).sliderMax(8.0).build());

    private final Setting<Double> speedBoost = sgGeneral.add(new DoubleSetting.Builder()
            .name("speed-boost").description("Скорость добавки за активный тик.")
            .defaultValue(0.015).min(0.005).sliderMax(0.05).build());

    private final Setting<Double> maxSpeed = sgGeneral.add(new DoubleSetting.Builder()
            .name("max-speed").description("Максимальная скорость лодки.")
            .defaultValue(0.8).min(0.3).sliderMax(1.5).build());

    private final Setting<Integer> oscillationPeriod = sgGeneral.add(new IntSetting.Builder()
            .name("oscillation-period").description("Период oscillation (тики).")
            .defaultValue(4).min(2).sliderMax(10).build());

    private final Setting<Boolean> requireIce = sgGeneral.add(new BoolSetting.Builder()
            .name("require-ice").description("Работать только на льду.")
            .defaultValue(true).build());

    private final Setting<Boolean> autoMount = sgGeneral.add(new BoolSetting.Builder()
            .name("auto-mount").description("Автоматически садиться в лодку.")
            .defaultValue(true).build());

    private int tickCounter = 0;
    private Entity targetBoat = null;

    public ZSpeed() {
        super(Meteorist.CATEGORY, "z-speed", "Ice boat speed with oscillation.");
    }

    @Override
    public void onActivate() {
        tickCounter = 0;
        targetBoat = null;
    }

    @Override
    public void onDeactivate() {
        targetBoat = null;
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.level == null) return;

        // Ищем лодку
        if (targetBoat == null || !targetBoat.isAlive() || mc.player.distanceTo(targetBoat) > scanRadius.get()) {
            targetBoat = findNearestBoat(scanRadius.get());
        }
        if (targetBoat == null) return;

        // Если не в лодке — садимся
        if (!mc.player.isPassenger() || mc.player.getVehicle() != targetBoat) {
            if (autoMount.get() && mc.player.distanceTo(targetBoat) < 3.0) {
                mc.player.startRiding(targetBoat, true, true);
            }
            return;
        }

        // Мы в лодке. Проверяем лёд под лодкой
        BlockPos boatPos = targetBoat.blockPosition();
        BlockPos below = boatPos.below();
        boolean onIce = !requireIce.get()
                || mc.level.getBlockState(below).is(Blocks.ICE)
                || mc.level.getBlockState(below).is(Blocks.PACKED_ICE)
                || mc.level.getBlockState(below).is(Blocks.BLUE_ICE)
                || mc.level.getBlockState(below).is(Blocks.FROSTED_ICE);

        // Автоматически жать вперёд
        mc.options.keyUp.setDown(true);

        // Oscillation: добавляем скорость только половину тиков
        tickCounter++;
        boolean addSpeed = (tickCounter % oscillationPeriod.get()) < (oscillationPeriod.get() / 2);

        if (onIce && addSpeed) {
            Vec3 look = mc.player.getLookAngle();
            double len = Math.sqrt(look.x * look.x + look.z * look.z);
            if (len > 0.01) {
                Vec3 boatVel = targetBoat.getDeltaMovement();
                double currentSpeed = Math.sqrt(boatVel.x * boatVel.x + boatVel.z * boatVel.z);

                if (currentSpeed < maxSpeed.get()) {
                    targetBoat.setDeltaMovement(
                            boatVel.x + (look.x / len) * speedBoost.get(),
                            boatVel.y,
                            boatVel.z + (look.z / len) * speedBoost.get()
                    );
                }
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
