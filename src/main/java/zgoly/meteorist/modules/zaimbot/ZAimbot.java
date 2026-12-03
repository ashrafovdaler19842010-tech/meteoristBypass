package zgoly.meteorist.modules.zaimbot;

import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.friends.Friends;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.entity.Target;
import meteordevelopment.meteorclient.utils.player.PlayerUtils;
import meteordevelopment.meteorclient.utils.player.Rotations;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import zgoly.meteorist.Meteorist;

import java.util.Random;
import java.util.Set;

public class ZAimbot extends Module {
    private final SettingGroup sgFilter = settings.createGroup("1. Target Filter");
    private final SettingGroup sgAI = settings.createGroup("2. AI Rotation & Memory");
    private final SettingGroup sgAim = settings.createGroup("3. Aim Assist");

    // ==========================================================
    // 1. TARGET FILTER
    // ==========================================================
    private final Setting<Set<EntityType<?>>> entities = sgFilter.add(new EntityTypeListSetting.Builder()
            .name("entities").description("Entities to aim at.").onlyAttackable().defaultValue(EntityTypes.PLAYER).build());
    private final Setting<Double> range = sgFilter.add(new DoubleSetting.Builder()
            .name("range").description("Targeting range.").defaultValue(4.5).min(0).sliderMax(6).build());
    private final Setting<Boolean> ignoreFriends = sgFilter.add(new BoolSetting.Builder()
            .name("ignore-friends").description("Don't aim at friends.").defaultValue(true).build());
    private final Setting<Boolean> ignoreWalls = sgFilter.add(new BoolSetting.Builder()
            .name("ignore-walls").description("Aim through walls.").defaultValue(false).build());

    // ==========================================================
    // 2. AI ROTATION & MEMORY
    // ==========================================================
    private final Setting<Boolean> aiEnabled = sgAI.add(new BoolSetting.Builder()
            .name("enabled-rotation").description("Enable AI rotation. Disable to teach the AI your aim.").defaultValue(true).build());
    
    private final Setting<Double> aiJitter = sgAI.add(new DoubleSetting.Builder()
            .name("jitter").description("Randomization to make AI look human.").defaultValue(0.2).min(0.0).sliderMax(1.0).build());

    // ==========================================================
    // 3. AIM ASSIST (MICRO-SNAP)
    // ==========================================================
    private final Setting<Boolean> snapEnabled = sgAim.add(new BoolSetting.Builder()
            .name("micro-snap").description("Snap to target when attack cooldown is ready to guarantee hit.").defaultValue(true).build());
    private final Setting<Double> snapAngle = sgAim.add(new DoubleSetting.Builder()
            .name("snap-angle").description("If crosshair is within X degrees, snap instantly.").defaultValue(10.0).min(1.0).sliderMax(30.0).visible(snapEnabled::get).build());

    // ==========================================================
    // STATE & MEMORY
    // ==========================================================
    private LivingEntity target = null;
    private final Random random = new Random();

    private static class RotationSample {
        float deltaYaw;
        float deltaPitch;
    }
    
    private final int MEMORY_CAPACITY = 10000;
    private final RotationSample[] memory = new RotationSample[MEMORY_CAPACITY];
    private int memoryIndex = 0;
    private int memorySize = 0;
    private float lastYaw = 0;
    private float lastPitch = 0;

    public ZAimbot() {
        super(Meteorist.CATEGORY, "z-aimbot", "AI Aim Assist. Learns your mouse speed and replicates it.");
        for (int i = 0; i < MEMORY_CAPACITY; i++) {
            memory[i] = new RotationSample();
        }
    }

    @Override
    public void onActivate() {
        target = null;
        if (mc.player != null) {
            lastYaw = mc.player.getYRot();
            lastPitch = mc.player.getXRot();
        }
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.level == null || mc.player.isDeadOrDying()) return;

        // ЗАПИСЬ: Учимся только когда ИИ выключен, чтобы не записывать движения аимбота
        if (!aiEnabled.get()) {
            recordMovement();
        } else {
            // Если ИИ включен, обновляем lastYaw, чтобы при выключении не было резкого скачка
            lastYaw = mc.player.getYRot();
            lastPitch = mc.player.getXRot();
        }

        updateTarget();
    }

    private void recordMovement() {
        float currentYaw = mc.player.getYRot();
        float currentPitch = mc.player.getXRot();
        float deltaYaw = Mth.wrapDegrees(currentYaw - lastYaw);
        float deltaPitch = currentPitch - lastPitch;

        lastYaw = currentYaw;
        lastPitch = currentPitch;

        // Игнорируем слишком большие рывки (телепорты, лаги), записываем только плавные движения
        if (Math.abs(deltaYaw) > 45.0f || Math.abs(deltaPitch) > 45.0f) return;

        RotationSample sample = memory[memoryIndex];
        sample.deltaYaw = deltaYaw;
        sample.deltaPitch = deltaPitch;

        memoryIndex = (memoryIndex + 1) % MEMORY_CAPACITY;
        if (memorySize < MEMORY_CAPACITY) memorySize++;
    }

    @EventHandler
    private void onRender3D(Render3DEvent event) {
        if (mc.player == null || mc.level == null || target == null) return;
        if (!aiEnabled.get()) return;

        // Вычисляем идеальный угол до центра хитбокса цели
        Vec3 targetPos = target.getBoundingBox().getCenter();
        float targetYaw = (float) Rotations.getYaw(targetPos);
        float targetPitch = (float) Rotations.getPitch(target, Target.Head);

        float yawDiff = Mth.wrapDegrees(targetYaw - mc.player.getYRot());
        float pitchDiff = Mth.wrapDegrees(targetPitch - mc.player.getXRot());

        // Получаем среднюю скорость из памяти
        float baseSpeedYaw = 8.0f; // Дефолт, если память пуста
        float baseSpeedPitch = 5.0f;

        if (memorySize > 50) {
            float totalYaw = 0, totalPitch = 0;
            int count = 0;
            for (int i = 0; i < memorySize; i++) {
                if (Math.abs(memory[i].deltaYaw) > 0.1f) {
                    totalYaw += Math.abs(memory[i].deltaYaw);
                    count++;
                }
                if (Math.abs(memory[i].deltaPitch) > 0.1f) {
                    totalPitch += Math.abs(memory[i].deltaPitch);
                }
            }
            if (count > 0) {
                baseSpeedYaw = totalYaw / count;
                baseSpeedPitch = totalPitch / count;
            }
        }

        // Добавляем Jitter (рандом), чтобы не было паттернов
        double jitterMult = 1.0 + (random.nextGaussian() * aiJitter.get());
        float speedYaw = (float) (baseSpeedYaw * jitterMult);
        float speedPitch = (float) (baseSpeedPitch * jitterMult);

        // Ограничиваем скорость (защита от вылетов)
        speedYaw = Mth.clamp(speedYaw, 0.5f, 35.0f);
        speedPitch = Mth.clamp(speedPitch, 0.5f, 20.0f);

        // МИКРО-СНАП (Доводка): Если кулдаун готов и цель близко - резко доводим камеру
        boolean isCooldownReady = mc.player.getAttackStrengthScale(0.5f) > 0.9f;
        boolean isClose = Math.abs(yawDiff) < snapAngle.get() && Math.abs(pitchDiff) < snapAngle.get();
        
        if (snapEnabled.get() && isCooldownReady && isClose) {
            // Делаем мгновенный снап, чтобы ZKillaura 100% ударила
            mc.player.setYRot(targetYaw);
            mc.player.setXRot(targetPitch);
            return; 
        }

        // Плавная ИИ-ротация
        float stepYaw = Math.signum(yawDiff) * Math.min(Math.abs(yawDiff), speedYaw);
        float stepPitch = Math.signum(pitchDiff) * Math.min(Math.abs(pitchDiff), speedPitch);

        mc.player.setYRot(mc.player.getYRot() + stepYaw);
        mc.player.setXRot(mc.player.getXRot() + stepPitch);
    }

    private void updateTarget() {
        if (target != null && target.isAlive() && mc.player.distanceTo(target) <= range.get() && PlayerUtils.canSeeEntity(target)) {
            return; // Держим текущую цель
        }

        target = null;
        double bestDist = range.get() * range.get();

        for (Player p : mc.level.players()) {
            if (p == mc.player || !p.isAlive()) continue;
            if (ignoreFriends.get() && !Friends.get().shouldAttack(p)) continue;
            if (!entities.get().contains(p.getType())) continue;
            
            double dist = mc.player.distanceToSqr(p);
            if (dist < bestDist && (ignoreWalls.get() || PlayerUtils.canSeeEntity(p))) {
                bestDist = dist;
                target = p;
            }
        }
    }

    private boolean entityCheck(Entity entity) {
        if (entity.equals(mc.player) || entity.equals(mc.getCameraEntity())) return false;
        if (!entity.isAlive()) return false;
        if (!entities.get().contains(entity.getType())) return false;
        return true;
    }
}
