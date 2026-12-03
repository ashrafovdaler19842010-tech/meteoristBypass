package zgoly.meteorist.modules.zaimbot;

import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.friends.Friends;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.misc.input.Input;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.meteorclient.utils.player.Rotations;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.tags.ItemTags;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import zgoly.meteorist.Meteorist;
import zgoly.meteorist.utils.MeteoristUtils;

import java.util.*;

public class ZAimbot extends Module {
    private final SettingGroup sgFilter = settings.createGroup("1. Target Filter");
    private final SettingGroup sgAI = settings.createGroup("2. AI Rotation");
    private final SettingGroup sgAttack = settings.createGroup("3. Triggerbot (Auto-Attack)");
    private final SettingGroup sgShield = settings.createGroup("4. Shield Breaker");
    private final SettingGroup sgMiss = settings.createGroup("5. Crit Miss");

    // ==========================================================
    // 1. TARGET FILTER
    // ==========================================================
    private final Setting<Set<EntityType<?>>> entities = sgFilter.add(new EntityTypeListSetting.Builder()
            .name("entities").description("Entities to attack.").onlyAttackable().defaultValue(EntityTypes.PLAYER).build());
    private final Setting<Double> range = sgFilter.add(new DoubleSetting.Builder()
            .name("range").description("Targeting range.").defaultValue(4.5).min(0).sliderMax(6).build());
    private final Setting<Boolean> ignoreFriends = sgFilter.add(new BoolSetting.Builder()
            .name("ignore-friends").description("Don't attack friends.").defaultValue(true).build());
    private final Setting<Boolean> ignoreWalls = sgFilter.add(new BoolSetting.Builder()
            .name("ignore-walls").description("Attack through walls.").defaultValue(false).build());

    // ==========================================================
    // 2. AI ROTATION
    // ==========================================================
    public final Setting<Boolean> aiRotationEnabled = sgAI.add(new BoolSetting.Builder()
            .name("enabled-rotation").description("Enable AI rotation (always on if module is on).").defaultValue(true).build());
    private final Setting<Double> aiJitter = sgAI.add(new DoubleSetting.Builder()
            .name("jitter").description("Randomization to make AI human-like.").defaultValue(0.15).min(0.0).sliderMax(1.0).build());
    private final Setting<Double> aiSnapDistance = sgAI.add(new DoubleSetting.Builder()
            .name("micro-snap-distance").description("If crosshair is within X degrees, snap to guarantee hit when attacking.").defaultValue(10.0).min(1.0).sliderMax(30.0).build());

    // ==========================================================
    // 3. TRIGGERBOT (AUTO-ATTACK)
    // ==========================================================
    public enum OnFallMode { None, Value, RandomValue }
    public enum HitSpeedMode { None, Value, RandomValue }
    public enum DelayMode { Value, RandomValue }
    public enum ShieldMode { Ignore, Break, None }

    private final Setting<Boolean> triggerbot = sgAttack.add(new BoolSetting.Builder()
            .name("triggerbot").description("Auto-click when AI aims at target. (You don't need to press LMB).").defaultValue(true).build());
    private final Setting<OnFallMode> onFallMode = sgAttack.add(new EnumSetting.Builder<OnFallMode>()
            .name("on-fall-mode").description("Attack strategy when falling for crits.").defaultValue(OnFallMode.Value).build());
    private final Setting<Double> onFallValue = sgAttack.add(new DoubleSetting.Builder()
            .name("on-fall-value").description("Fall distance to attack.").defaultValue(0.25).sliderMax(1).visible(() -> onFallMode.get() == OnFallMode.Value).build());
    private final Setting<Double> onFallMinRandomValue = sgAttack.add(new DoubleSetting.Builder()
            .name("on-fall-min-random").min(0).defaultValue(0.2).sliderMax(1).visible(() -> onFallMode.get() == OnFallMode.RandomValue).build());
    private final Setting<Double> onFallMaxRandomValue = sgAttack.add(new DoubleSetting.Builder()
            .name("on-fall-max-random").min(0).defaultValue(0.4).sliderMax(1).visible(() -> onFallMode.get() == OnFallMode.RandomValue).build());

    private final Setting<HitSpeedMode> hitSpeedMode = sgAttack.add(new EnumSetting.Builder<HitSpeedMode>()
            .name("hit-speed-mode").defaultValue(HitSpeedMode.Value).build());
    private final Setting<Double> hitSpeedValue = sgAttack.add(new DoubleSetting.Builder()
            .name("hit-speed-value").defaultValue(0.0).sliderRange(-10, 10).visible(() -> hitSpeedMode.get() == HitSpeedMode.Value).build());
    private final Setting<Double> hitSpeedMinRandomValue = sgAttack.add(new DoubleSetting.Builder()
            .name("hit-speed-min-random").defaultValue(0.0).sliderRange(-10, 10).visible(() -> hitSpeedMode.get() == HitSpeedMode.RandomValue).build());
    private final Setting<Double> hitSpeedMaxRandomValue = sgAttack.add(new DoubleSetting.Builder()
            .name("hit-speed-max-random").defaultValue(0.0).sliderRange(-10, 10).visible(() -> hitSpeedMode.get() == HitSpeedMode.RandomValue).build());

    // ==========================================================
    // 4. SHIELD BREAKER
    // ==========================================================
    private final Setting<ShieldMode> shieldMode = sgShield.add(new EnumSetting.Builder<ShieldMode>()
            .name("shield-mode").description("Use axe to break shields.").defaultValue(ShieldMode.Break).build());
    private final Setting<DelayMode> swapDelayMode = sgShield.add(new EnumSetting.Builder<DelayMode>()
            .name("swap-delay-mode").defaultValue(DelayMode.Value).visible(() -> shieldMode.get() == ShieldMode.Break).build());
    private final Setting<Integer> swapDelayValue = sgShield.add(new IntSetting.Builder()
            .name("swap-delay").defaultValue(1).sliderRange(0, 10).visible(() -> shieldMode.get() == ShieldMode.Break && swapDelayMode.get() == DelayMode.Value).build());

    // ==========================================================
    // 5. CRIT MISS (Anti-Cheat)
    // ==========================================================
    private final Setting<Boolean> missOnCrit = sgMiss.add(new BoolSetting.Builder()
            .name("miss-on-crit").description("Intentionally miss sometimes to look legit.").defaultValue(true).build());
    private final Setting<Integer> missMinHits = sgMiss.add(new IntSetting.Builder()
            .name("miss-min-hits").defaultValue(3).min(1).sliderMax(10).visible(missOnCrit::get).build());
    private final Setting<Integer> missMaxHits = sgMiss.add(new IntSetting.Builder()
            .name("miss-max-hits").defaultValue(4).min(1).sliderMax(10).visible(missOnCrit::get).build());
    private final Setting<Double> missAngle = sgMiss.add(new DoubleSetting.Builder()
            .name("miss-angle").defaultValue(45.0).min(10).sliderMax(90).visible(missOnCrit::get).build());

    // ==========================================================
    // STATE & MEMORY
    // ==========================================================
    private LivingEntity target = null;
    private final Random random = new Random();

    private static class RotationSample {
        float deltaYaw;
        float deltaPitch;
        double distance;
        boolean attacking;
    }
    private final int MEMORY_CAPACITY = 10000;
    private final RotationSample[] memory = new RotationSample[MEMORY_CAPACITY];
    private int memoryIndex = 0;
    private int memorySize = 0;
    private float lastYaw = 0;
    private float lastPitch = 0;

    private float randomOnFallFloat = 0;
    private float randomHitSpeedFloat = 0;
    private int currentCrits = 0;
    private int nextMissTarget = 3;

    private enum ShieldState { Idle, SwapAxe, Attack, SwapBack }
    private ShieldState shieldState = ShieldState.Idle;
    private int swapTimer = 0, hitTimer = 0, swapBackTimer = 0;
    private int originalSlot = -1;

    public ZAimbot() {
        super(Meteorist.CATEGORY, "z-aimbot", "AI Aim + Auto-Triggerbot (No LMB needed).");
        for (int i = 0; i < MEMORY_CAPACITY; i++) {
            memory[i] = new RotationSample();
        }
    }

    @Override
    public void onActivate() {
        target = null;
        memoryIndex = 0;
        memorySize = 0;
        shieldState = ShieldState.Idle;
        currentCrits = 0;
        nextMissTarget = random.nextInt(missMaxHits.get() - missMinHits.get() + 1) + missMinHits.get();
        if (mc.player != null) {
            lastYaw = mc.player.getYRot();
            lastPitch = mc.player.getXRot();
        }
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.level == null || mc.player.isDeadOrDying()) return;

        recordMovement();
        updateTarget();
        if (target == null) return;

        if (triggerbot.get()) {
            handleTriggerbot();
        }
    }

    private void recordMovement() {
        if (mc.player == null) return;

        float currentYaw = mc.player.getYRot();
        float currentPitch = mc.player.getXRot();
        float deltaYaw = Mth.wrapDegrees(currentYaw - lastYaw);
        float deltaPitch = currentPitch - lastPitch;

        lastYaw = currentYaw;
        lastPitch = currentPitch;

        RotationSample sample = memory[memoryIndex];
        sample.deltaYaw = deltaYaw;
        sample.deltaPitch = deltaPitch;
        sample.distance = target != null ? mc.player.distanceTo(target) : -1;
        sample.attacking = false; // Записываем, но не используем для триггера

        memoryIndex = (memoryIndex + 1) % MEMORY_CAPACITY;
        if (memorySize < MEMORY_CAPACITY) memorySize++;
    }

    @EventHandler
    private void onRender3D(Render3DEvent event) {
        if (mc.player == null || mc.level == null || target == null) return;
        if (!aiRotationEnabled.get()) return;

        Vec3 targetPos = target.getBoundingBox().getCenter();
        float targetYaw = (float) Rotations.getYaw(targetPos);
        float targetPitch = (float) Rotations.getPitch(target, Target.Head);

        float yawDiff = Mth.wrapDegrees(targetYaw - mc.player.getYRot());
        float pitchDiff = Mth.wrapDegrees(targetPitch - mc.player.getXRot());

        float speedYaw = 5.0f;
        float speedPitch = 5.0f;

        if (memorySize > 100) {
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
                speedYaw = totalYaw / count;
                speedPitch = totalPitch / count;
            }
        }

        double jitterMult = 1.0 + (random.nextGaussian() * aiJitter.get());
        speedYaw *= jitterMult;
        speedPitch *= jitterMult;

        speedYaw = Mth.clamp(speedYaw, 0.5f, 35.0f);
        speedPitch = Mth.clamp(speedPitch, 0.5f, 20.0f);

        // АВТО-СНАП: триггербот включён, кулдаун готов, мы близко к цели
        boolean isClose = Math.abs(yawDiff) < aiSnapDistance.get() && Math.abs(pitchDiff) < aiSnapDistance.get();
        boolean canAttack = mc.player.getAttackStrengthScale(0.5f) > 0.9f;
        if (triggerbot.get() && isClose && canAttack) {
            speedYaw = Math.abs(yawDiff);
            speedPitch = Math.abs(pitchDiff);
        }

        float stepYaw = Math.signum(yawDiff) * Math.min(Math.abs(yawDiff), speedYaw);
        float stepPitch = Math.signum(pitchDiff) * Math.min(Math.abs(pitchDiff), speedPitch);

        mc.player.setYRot(mc.player.getYRot() + stepYaw);
        mc.player.setXRot(mc.player.getXRot() + stepPitch);
    }

    private void handleTriggerbot() {
        HitResult hitResult = MeteoristUtils.getCrosshairTarget(mc.player, range.get(), ignoreWalls.get(), this::entityCheck);
        if (hitResult == null || hitResult.getType() != HitResult.Type.ENTITY) return;

        Entity hitEntity = ((EntityHitResult) hitResult).getEntity();
        if (hitEntity != target) return;

        LivingEntity livingEntity = (LivingEntity) hitEntity;

        // --- Логика разбития щита ---
        if (shieldMode.get() == ShieldMode.Break) {
            if (shieldState == ShieldState.Idle && livingEntity.isBlocking()) {
                int axeSlot = InvUtils.findInHotbar(stack -> stack.is(ItemTags.AXES)).slot();
                if (axeSlot != -1) {
                    shieldState = ShieldState.SwapAxe;
                    swapTimer = 1;
                }
            }

            if (shieldState == ShieldState.SwapAxe) {
                if (swapTimer-- > 0) return;
                int axeSlot = InvUtils.findInHotbar(stack -> stack.is(ItemTags.AXES)).slot();
                if (axeSlot != -1 && livingEntity.isBlocking()) {
                    originalSlot = mc.player.getInventory().getSelectedSlot();
                    InvUtils.swap(axeSlot, false);
                    shieldState = ShieldState.Attack;
                    hitTimer = 1;
                } else { resetShield(); }
            }

            if (shieldState == ShieldState.Attack) {
                if (hitTimer-- > 0) return;
                if (livingEntity.isBlocking()) {
                    mc.gameMode.attack(mc.player, livingEntity);
                    mc.player.swing(InteractionHand.MAIN_HAND, mc.player.getItemInHand(InteractionHand.MAIN_HAND).getAttackAnimation(), false);
                    shieldState = ShieldState.SwapBack;
                    swapBackTimer = 1;
                } else {
                    InvUtils.swap(originalSlot, false);
                    resetShield();
                }
            }

            if (shieldState == ShieldState.SwapBack) {
                if (swapBackTimer-- > 0) return;
                if (originalSlot != mc.player.getInventory().getSelectedSlot()) {
                    InvUtils.swap(originalSlot, false);
                }
                resetShield();
            }
            if (shieldState != ShieldState.Idle) return;
        }

        // --- Проверка падения (OnFall) ---
        OnFallMode currOnFallMode = onFallMode.get();
        if (currOnFallMode != OnFallMode.None) {
            float onFall = currOnFallMode == OnFallMode.Value ? onFallValue.get().floatValue() : randomOnFallFloat;
            if (!(mc.player.fallDistance > onFall)) return;
        }

        // --- Проверка скорости удара (HitSpeed) ---
        HitSpeedMode currHitSpeedMode = hitSpeedMode.get();
        float hitSpeed = currHitSpeedMode == HitSpeedMode.Value ? hitSpeedValue.get().floatValue() : randomHitSpeedFloat;
        if (currHitSpeedMode != HitSpeedMode.None && (mc.player.getAttackStrengthScale(hitSpeed) * 17.0F) < 16) return;

        // --- Рандомный мисс на критах ---
        boolean isCrit = mc.player.fallDistance > 0.0F && !mc.player.onGround() && !mc.player.onClimbable() && !mc.player.isInWater() && !mc.player.hasEffect(MobEffects.BLINDNESS) && !mc.player.isPassenger();
        if (isCrit && missOnCrit.get()) {
            currentCrits++;
            if (currentCrits >= nextMissTarget) {
                performMiss(livingEntity);
                currentCrits = 0;
                int min = missMinHits.get();
                int max = missMaxHits.get();
                if (max <= min) max = min + 1;
                nextMissTarget = random.nextInt((max - min) + 1) + min;
                return;
            }
        }

        // --- АТАКА ---
        mc.gameMode.attack(mc.player, livingEntity);
        mc.player.swing(InteractionHand.MAIN_HAND, mc.player.getItemInHand(InteractionHand.MAIN_HAND).getAttackAnimation(), false);

        if (currOnFallMode == OnFallMode.RandomValue) {
            float min = Math.min(onFallMinRandomValue.get().floatValue(), onFallMaxRandomValue.get().floatValue());
            float max = Math.max(onFallMinRandomValue.get().floatValue(), onFallMaxRandomValue.get().floatValue());
            randomOnFallFloat = min + mc.level.getRandom().nextFloat() * (max - min);
        }
        if (currHitSpeedMode == HitSpeedMode.RandomValue) {
            float min = Math.min(hitSpeedMinRandomValue.get().floatValue(), hitSpeedMaxRandomValue.get().floatValue());
            float max = Math.max(hitSpeedMinRandomValue.get().floatValue(), hitSpeedMaxRandomValue.get().floatValue());
            randomHitSpeedFloat = min + mc.level.getRandom().nextFloat() * (max - min);
        }
    }

    private void updateTarget() {
        if (target != null && target.isAlive() && mc.player.distanceTo(target) <= range.get()) {
            return;
        }
        target = null;
        double bestDist = range.get() * range.get();
        for (Player p : mc.level.players()) {
            if (p == mc.player || !p.isAlive()) continue;
            if (ignoreFriends.get() && !Friends.get().shouldAttack(p)) continue;
            double dist = mc.player.distanceToSqr(p);
            if (dist < bestDist && entityCheck(p)) {
                bestDist = dist;
                target = p;
            }
        }
    }

    private void performMiss(LivingEntity target) {
        float oldYaw = mc.player.getYRot();
        float oldPitch = mc.player.getXRot();
        float offsetYaw = (random.nextBoolean() ? missAngle.get().floatValue() : -missAngle.get().floatValue());
        mc.player.setYRot(oldYaw + offsetYaw);
        mc.player.setXRot(Mth.clamp(oldPitch + (random.nextBoolean() ? 20 : -20), -90f, 90f));
        mc.gameMode.attack(mc.player, target);
        mc.player.swing(InteractionHand.MAIN_HAND, mc.player.getItemInHand(InteractionHand.MAIN_HAND).getAttackAnimation(), false);
        mc.player.setYRot(oldYaw);
        mc.player.setXRot(oldPitch);
    }

    private void resetShield() {
        shieldState = ShieldState.Idle;
        swapTimer = hitTimer = swapBackTimer = 0;
        originalSlot = -1;
    }

    private boolean entityCheck(Entity entity) {
        if (entity.equals(mc.player) || entity.equals(mc.getCameraEntity())) return false;
        if (!entity.isAlive()) return false;
        if (!entities.get().contains(entity.getType())) return false;
        return true;
    }
}
