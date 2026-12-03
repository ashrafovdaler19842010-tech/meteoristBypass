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
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import zgoly.meteorist.Meteorist;

import java.util.*;

public class ZAimbot extends Module {
    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgNeuro = settings.createGroup("Neuro Rotation");

    // ==========================================================
    // НАСТРОЙКИ ЦЕЛИ
    // ==========================================================
    private final Setting<Set<EntityType<?>>> entities = sgGeneral.add(new EntityTypeListSetting.Builder()
            .name("entities").description("Entities to aim at.").onlyAttackable().defaultValue(EntityTypes.PLAYER).build());
    private final Setting<Double> range = sgGeneral.add(new DoubleSetting.Builder()
            .name("range").description("Targeting range.").defaultValue(4.5).min(0).sliderMax(6).build());
    private final Setting<Boolean> ignoreFriends = sgGeneral.add(new BoolSetting.Builder()
            .name("ignore-friends").description("Don't aim at friends.").defaultValue(true).build());
    
    // ==========================================================
    // НАСТРОЙКИ NEURO ROTATION (ИЗ ПРОМПТА)
    // ==========================================================
    private final Setting<Boolean> neuroEnabled = sgNeuro.add(new BoolSetting.Builder()
            .name("enabled").description("Enable Neuro Rotation (Stateful Controller).").defaultValue(true).build());
    private final Setting<Double> baseYawSpeed = sgNeuro.add(new DoubleSetting.Builder()
            .name("base-yaw-speed").description("Base speed for Yaw (case 'RW').").defaultValue(52.0).min(1.0).sliderMax(100.0).build());
    private final Setting<Double> basePitchSpeed = sgNeuro.add(new DoubleSetting.Builder()
            .name("base-pitch-speed").description("Base speed for Pitch (case 'RW').").defaultValue(44.0).min(1.0).sliderMax(100.0).build());
    private final Setting<Double> maxChangeAttack = sgNeuro.add(new DoubleSetting.Builder()
            .name("max-change-attack").description("Maximum rotation change per tick while attacking.").defaultValue(38.0).min(1.0).sliderMax(50.0).build());
    private final Setting<Double> maxChangeNormal = sgNeuro.add(new DoubleSetting.Builder()
            .name("max-change-normal").description("Maximum rotation change per tick normally.").defaultValue(28.0).min(1.0).sliderMax(50.0).build());
    private final Setting<Double> baseSmoothFactor = sgNeuro.add(new DoubleSetting.Builder()
            .name("smooth-factor").description("Base smoothing factor (0.78 - 1.0).").defaultValue(0.78).min(0.1).sliderMax(1.0).build());
    
    private final Setting<Boolean> triggerbotEnabled = sgNeuro.add(new BoolSetting.Builder()
            .name("triggerbot").description("Attack automatically when Current Aim is inside hitbox.").defaultValue(true).build());

    // ==========================================================
    // СОСТОЯНИЕ (STATE)
    // ==========================================================
    private LivingEntity target = null;
    private final Random random = new Random();

    // Уровни контроллера
    private enum RotationState { TRACKING, STABILIZING, ATTACKING, CORRECTING, RECOVERING }
    private RotationState currentState = RotationState.TRACKING;
    
    // Multipoint память
    private static class Multipoint {
        Vec3 offset;
        double weight;
        long lastUsed;
        Multipoint(Vec3 offset, double weight) { this.offset = offset; this.weight = weight; this.lastUsed = 0; }
    }
    private final List<Multipoint> availablePoints = new ArrayList<>();
    private Multipoint currentMultipoint;
    private final LinkedList<Vec3> pointHistory = new LinkedList<>();
    
    // Perception (История цели)
    private final LinkedList<Vec3> targetPosHistory = new LinkedList<>();
    
    // Motor Control & Correction
    private float currentYaw = 0;
    private float currentPitch = 0;
    private float currentYawSpeed = 0;
    private float currentPitchSpeed = 0;
    private float yawAccel = 0;
    private float pitchAccel = 0;
    private float aimError = 0;
    
    // Attention & Hold Time
    private long lastSwitchTime = 0;
    private long currentHoldTime = 0;
    private float attentionStability = 1.0f;
    
    // GCD (Имитация коррекции)
    private final float gcd = 0.15f;

    public ZAimbot() {
        super(Meteorist.CATEGORY, "z-aimbot", "Neuro Rotation: Stateful human-like aim controller.");
    }

    @Override
    public void onActivate() {
        target = null;
        currentState = RotationState.TRACKING;
        pointHistory.clear();
        targetPosHistory.clear();
        if (mc.player != null) {
            currentYaw = mc.player.getYRot();
            currentPitch = mc.player.getXRot();
        }
    }

    // ==========================================================
    // 10. PIPELINE ВЫЧИСЛЕНИЙ (Tick)
    // ==========================================================
    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.level == null) return;

        // 1. Update target history
        updateTarget();
        if (target == null) {
            currentState = RotationState.TRACKING;
            return;
        }

        // 2. Estimate target movement (Perception)
        updateTargetHistory();

        // 3. Generate/Select Multipoint (Intent)
        updateMultipoint();

        // 4. Calculate predicted target point
        Vec3 predictedPos = getPredictedTargetPos();
        
        // 5. Calculate desired yaw/pitch
        Vec3 aimPos = predictedPos.add(currentMultipoint.offset);
        float desiredYaw = (float) Rotations.getYaw(aimPos);
        float desiredPitch = (float) Rotations.getPitch(target, Target.Head); // Базовая точка
        // Корректировка Pitch под выбранный Multipoint
        desiredPitch = calculatePitchToPoint(predictedPos, currentMultipoint.offset);

        // 6. Measure Current Aim error
        aimError = Math.abs(Mth.wrapDegrees(desiredYaw - currentYaw)) + Math.abs(desiredPitch - currentPitch);

        // 7. Check Current Aim against hitbox
        boolean inHitbox = isAimInHitbox();

        // 8. Select rotation state
        selectState(inHitbox, aimError);

        // 9. Calculate adaptive speed and acceleration & 10. Apply motor model
        applyHumanMotor(desiredYaw, desiredPitch, inHitbox);

        // 11. Apply hitbox safety correction (если сильно вылетели)
        if (!inHitbox && aimError > 15.0f) {
            currentState = RotationState.CORRECTING;
        }

        // 12. Apply existing maxChange and smoothing
        applyConstraints();

        // 13. Apply GCD
        applyGCD();

        // 14. Validate final yaw/pitch
        mc.player.setYRot(currentYaw);
        mc.player.setXRot(currentPitch);

        // 15. Allow or delay attack (Attack Timing)
        if (triggerbotEnabled.get() && inHitbox && currentState != RotationState.CORRECTING) {
            performAttack();
        }
    }

    // ==========================================================
    // 1. ADAPTIVE MULTIPOINT
    // ==========================================================
    private void updateMultipoint() {
        if (System.currentTimeMillis() - lastSwitchTime < currentHoldTime) return;

        // Генерируем точки, если пул исчерпан
        if (availablePoints.isEmpty() || pointHistory.size() >= 12) {
            generateMultipoints();
        }

        // Выбор точки с весом
        Multipoint bestPoint = null;
        double bestScore = -1;
        
        for (Multipoint p : availablePoints) {
            if (pointHistory.contains(p.offset)) continue; // Не повторяем недавние

            double score = p.weight * random.nextDouble();
            // Блокировка циклов A -> B -> A
            if (pointHistory.size() >= 2 && pointHistory.getLast().equals(p.offset)) {
                score *= 0.1;
            }

            if (score > bestScore) {
                bestScore = score;
                bestPoint = p;
            }
        }

        if (bestPoint != null) {
            currentMultipoint = bestPoint;
            pointHistory.add(bestPoint.offset);
            if (pointHistory.size() > 16) pointHistory.removeFirst();
            
            lastSwitchTime = System.currentTimeMillis();
            // 2. Attention & Hold Time (10-150ms)
            currentHoldTime = 10 + random.nextInt(140);
        }
    }

    private void generateMultipoints() {
        availablePoints.clear();
        AABB box = target.getBoundingBox();
        double h = box.getYsize();
        double w = box.getXsize();

        // Голова
        availablePoints.add(new Multipoint(new Vec3(0, h * 0.9, 0), 1.0));
        availablePoints.add(new Multipoint(new Vec3(w * 0.3, h * 0.9, 0), 0.7));
        availablePoints.add(new Multipoint(new Vec3(-w * 0.3, h * 0.9, 0), 0.7));
        // Корпус
        availablePoints.add(new Multipoint(new Vec3(0, h * 0.6, 0), 1.2));
        availablePoints.add(new Multipoint(new Vec3(w * 0.4, h * 0.6, 0), 0.8));
        // Ноги
        availablePoints.add(new Multipoint(new Vec3(0, h * 0.2, 0), 0.5));
    }

    // ==========================================================
    // 3. HUMAN MOTOR MODEL
    // ==========================================================
    private void applyHumanMotor(float desYaw, float desPitch, boolean inHitbox) {
        float yawDiff = Mth.wrapDegrees(desYaw - currentYaw);
        float pitchDiff = Mth.wrapDegrees(desPitch - currentPitch);

        // Разделение Yaw и Pitch
        float targetYawSpeed = baseYawSpeed.get().floatValue();
        float targetPitchSpeed = basePitchSpeed.get().floatValue();

        // Адаптивная скорость (30-38 при атаке)
        float maxChange = (currentState == RotationState.ATTACKING) ? maxChangeAttack.get().floatValue() : maxChangeNormal.get().floatValue();
        
        // Ускорение/замедление (Инерция)
        currentYawSpeed += (targetYawSpeed - currentYawSpeed) * 0.2f;
        currentPitchSpeed += (targetPitchSpeed - currentPitchSpeed) * 0.2f;

        // Ограничение по maxChange
        float stepYaw = Math.signum(yawDiff) * Math.min(Math.abs(yawDiff), Math.min(currentYawSpeed, maxChange));
        float stepPitch = Math.signum(pitchDiff) * Math.min(Math.abs(pitchDiff), Math.min(currentPitchSpeed, maxChange));

        // Ease-out (замедление при приближении)
        if (Math.abs(yawDiff) < 5.0f) stepYaw *= 0.5f;
        if (Math.abs(pitchDiff) < 5.0f) stepPitch *= 0.5f;

        // Микрокоррекция (без рандома каждый тик)
        if (inHitbox && aimError < 2.0f) {
            stepYaw += (float)(Math.sin(System.currentTimeMillis() / 100.0) * 0.05);
            stepPitch += (float)(Math.cos(System.currentTimeMillis() / 100.0) * 0.05);
        }

        currentYaw += stepYaw;
        currentPitch += stepPitch;
    }

    // ==========================================================
    // 4. CONSTRAINTS & GCD (Case "RW" Compatibility)
    // ==========================================================
    private void applyConstraints() {
        // Плавный SmoothFactor (0.78 - 1.0) зависящий от стабильности
        float smooth = baseSmoothFactor.get().floatValue() + (attentionStability * (1.0f - baseSmoothFactor.get().floatValue()));
        
        currentYaw = mc.player.getYRot() + (Mth.wrapDegrees(currentYaw - mc.player.getYRot()) * smooth);
        currentPitch = mc.player.getXRot() + ((currentPitch - mc.player.getXRot()) * smooth);

        // Clamp по Pitch
        currentPitch = Mth.clamp(currentPitch, -90.0f, 90.0f);
    }

    private void applyGCD() {
        // GCD коррекция (имитация шага мыши)
        currentYaw = Math.round(currentYaw / gcd) * gcd;
        currentPitch = Math.round(currentPitch / gcd) * gcd;
    }

    // ==========================================================
    // 5. REACTION DELAY & 6. PREDICTIVE TRACKING
    // ==========================================================
    private Vec3 getPredictedTargetPos() {
        if (targetPosHistory.size() < 2) return target.position();
        
        Vec3 oldest = targetPosHistory.getFirst();
        Vec3 newest = targetPosHistory.getLast();
        
        // Ограниченный prediction
        Vec3 velocity = newest.subtract(oldest).scale(0.3); // Ослабляем
        Vec3 predicted = target.position().add(velocity);

        // Плавное смешивание
        return target.position().lerp(predicted, 0.4);
    }

    private void updateTargetHistory() {
        targetPosHistory.add(target.position());
        if (targetPosHistory.size() > 5) targetPosHistory.removeFirst();
    }

    // ==========================================================
    // ВСПОМОГАТЕЛЬНЫЕ МЕТОДЫ
    // ==========================================================
    private boolean isAimInHitbox() {
        Vec3 eye = mc.player.getEyePosition(1.0f);
        Vec3 look = mc.player.getViewVector(1.0f);
        Vec3 end = eye.add(look.scale(range.get()));
        return target.getBoundingBox().clip(eye, end).isPresent();
    }

    private void selectState(boolean inHitbox, float error) {
        if (inHitbox) {
            if (mc.player.getAttackStrengthScale(0.5f) > 0.9f) currentState = RotationState.ATTACKING;
            else currentState = RotationState.STABILIZING;
        } else {
            if (error > 20.0f) currentState = RotationState.CORRECTING;
            else currentState = RotationState.TRACKING;
        }
    }

    private float calculatePitchToPoint(Vec3 targetPos, Vec3 offset) {
        Vec3 eye = mc.player.getEyePosition(1.0f);
        Vec3 point = targetPos.add(offset);
        double dx = point.x - eye.x;
        double dy = point.y - eye.y;
        double dz = point.z - eye.z;
        double dist = Math.sqrt(dx * dx + dz * dz);
        return (float) -Math.toDegrees(Math.atan2(dy, dist));
    }

    private void performAttack() {
        mc.gameMode.attack(mc.player, target);
        mc.player.swing(InteractionHand.MAIN_HAND, mc.player.getItemInHand(InteractionHand.MAIN_HAND).getAttackAnimation(), false);
    }

    private void updateTarget() {
        if (target != null && target.isAlive() && mc.player.distanceTo(target) <= range.get()) return;
        target = null;
        double bestDist = range.get() * range.get();
        for (Player p : mc.level.players()) {
            if (p == mc.player || !p.isAlive()) continue;
            if (ignoreFriends.get() && !Friends.get().shouldAttack(p)) continue;
            double dist = mc.player.distanceToSqr(p);
            if (dist < bestDist && PlayerUtils.canSeeEntity(p)) {
                bestDist = dist;
                target = p;
            }
        }
    }
}
