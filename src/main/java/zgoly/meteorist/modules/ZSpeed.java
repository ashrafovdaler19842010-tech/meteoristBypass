package zgoly.meteorist.modules;

import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import zgoly.meteorist.Meteorist;

import java.util.Comparator;
import java.util.List;

public class ZSpeed extends Module {
    private final SettingGroup sgFly = settings.createGroup("Boat Fly (Velocity)");
    private final SettingGroup sgSpider = settings.createGroup("Offhand Spider");

    // ===== Boat Fly =====
    private final Setting<Boolean> flyEnabled = sgFly.add(new BoolSetting.Builder()
            .name("fly-enabled").description("Включить полет с лодкой.")
            .defaultValue(true).build());

    private final Setting<Double> flySpeed = sgFly.add(new DoubleSetting.Builder()
            .name("fly-speed").description("Скорость полета вверх.")
            .defaultValue(0.4).min(0.1).sliderMax(1.0)
            .visible(flyEnabled::get).build());

    private final Setting<Double> pullStrength = sgFly.add(new DoubleSetting.Builder()
            .name("pull-strength").description("Сила притяжения лодки к игроку (чтобы не отставала).")
            .defaultValue(0.5).min(0.1).sliderMax(1.0)
            .visible(flyEnabled::get).build());

    private final Setting<Double> scanRadius = sgFly.add(new DoubleSetting.Builder()
            .name("scan-radius").description("Радиус поиска лодки.")
            .defaultValue(3.0).min(1.0).sliderMax(5.0)
            .visible(flyEnabled::get).build());

    // ===== Spider =====
    private final Setting<Boolean> spiderEnabled = sgSpider.add(new BoolSetting.Builder()
            .name("spider-enabled").description("Спайдер по стенам с лодкой во второй руке.")
            .defaultValue(true).build());

    private final Setting<Double> spiderSpeed = sgSpider.add(new DoubleSetting.Builder()
            .name("spider-speed").description("Скорость ползания по стене.")
            .defaultValue(0.35).min(0.1).sliderMax(0.8)
            .visible(spiderEnabled::get).build());

    private Entity shieldBoat = null;
    private int spiderTimer = 0;

    public ZSpeed() {
        super(Meteorist.CATEGORY, "z-speed", "Boat velocity fly + offhand boat spider.");
    }

    @Override
    public void onActivate() {
        shieldBoat = null;
        spiderTimer = 0;
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.level == null) return;

        // Если сидим в лодке — выходим, чтобы не спалиться на BadPackets
        if (mc.player.isPassenger()) return;

        boolean isJumping = mc.options.keyJump.isDown();

        // ==========================================
        // 1. OFFHAND SPIDER (Лодка во второй руке)
        // ==========================================
        if (spiderEnabled.get() && isJumping) {
            // Проверяем, есть ли лодка во второй руке
            boolean hasOffhandBoat = mc.player.getOffhandItem().is(Items.OAK_BOAT) 
                                  || mc.player.getOffhandItem().is(Items.DARK_OAK_BOAT)
                                  || mc.player.getOffhandItem().is(Items.SPRUCE_BOAT)
                                  || mc.player.getOffhandItem().is(Items.BIRCH_BOAT)
                                  || mc.player.getOffhandItem().is(Items.JUNGLE_BOAT)
                                  || mc.player.getOffhandItem().is(Items.ACACIA_BOAT)
                                  || mc.player.getOffhandItem().is(Items.MANGROVE_BOAT)
                                  || mc.player.getOffhandItem().is(Items.CHERRY_BOAT);

            if (hasOffhandBoat && mc.player.horizontalCollision) {
                if (spiderTimer > 0) {
                    spiderTimer--;
                } else {
                    // Ставим лодку из офф-хенда прямо в стену для создания коллизии
                    mc.gameMode.useItem(mc.player, InteractionHand.OFF_HAND);
                    spiderTimer = 2; // Задержка, чтобы не спамить пакетами
                }
                
                // Толкаем игрока вверх
                Vec3 vel = mc.player.getDeltaMovement();
                mc.player.setDeltaMovement(vel.x, spiderSpeed.get(), vel.z);
                return; // Спайдер имеет приоритет
            }
        }

        // ==========================================
        // 2. BOAT FLY (Толкаем лодку скоростью)
        // ==========================================
        if (flyEnabled.get() && isJumping) {
            if (shieldBoat == null || !shieldBoat.isAlive() || mc.player.distanceTo(shieldBoat) > 6.0) {
                shieldBoat = findNearestBoat(scanRadius.get());
            }

            if (shieldBoat != null) {
                // Вычисляем вектор от лодки к игроку (чтобы притянуть её)
                double dx = mc.player.getX() - shieldBoat.getX();
                double dz = mc.player.getZ() - shieldBoat.getZ();

                // Вместо setPos (который откатывает сервер), мы даем лодке СКОРОСТЬ.
                // Она будет плавно подлетать к нам.
                double boatVx = dx * pullStrength.get();
                double boatVz = dz * pullStrength.get();

                // Лодка летит вверх вместе с нами
                shieldBoat.setDeltaMovement(boatVx, flySpeed.get(), boatVz);

                // Игрок тоже летит вверх
                Vec3 playerVel = mc.player.getDeltaMovement();
                mc.player.setDeltaMovement(playerVel.x, flySpeed.get(), playerVel.z);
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
