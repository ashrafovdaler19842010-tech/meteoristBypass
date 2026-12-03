package zgoly.meteorist.modules.zaimbot;

import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.gui.GuiTheme;
import meteordevelopment.meteorclient.gui.widgets.WWidget;
import meteordevelopment.meteorclient.gui.widgets.containers.WContainer;
import meteordevelopment.meteorclient.gui.widgets.containers.WVerticalList;
import meteordevelopment.meteorclient.gui.widgets.pressable.WButton;
import meteordevelopment.meteorclient.gui.widgets.pressable.WMinus;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.friends.Friends;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.entity.EntityAgeTest;
import meteordevelopment.meteorclient.utils.entity.SortPriority;
import meteordevelopment.meteorclient.utils.entity.Target;
import meteordevelopment.meteorclient.utils.entity.TargetUtils;
import meteordevelopment.meteorclient.utils.misc.input.Input;
import meteordevelopment.meteorclient.utils.player.PlayerUtils;
import meteordevelopment.meteorclient.utils.player.Rotations;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.tags.ItemTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.animal.frog.Frog;
import net.minecraft.world.entity.animal.parrot.Parrot;
import net.minecraft.world.entity.animal.wolf.Wolf;
import net.minecraft.world.entity.monster.Enderman;
import net.minecraft.world.entity.monster.Zoglin;
import net.minecraft.world.entity.monster.hoglin.Hoglin;
import net.minecraft.world.entity.monster.piglin.Piglin;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.monster.zombie.ZombifiedPiglin;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import zgoly.meteorist.Meteorist;
import zgoly.meteorist.utils.config.MeteoristConfigManager;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileWriter;
import java.text.SimpleDateFormat;
import java.util.*;

import static meteordevelopment.meteorclient.gui.renderer.GuiRenderer.COPY;
import static zgoly.meteorist.utils.MeteoristUtils.calculateFov;

public class ZAimbot extends Module {
    private final SettingGroup sgFilter = settings.createGroup("Filter");
    private final SettingGroup sgAim = settings.createGroup("Aim");
    private final SettingGroup sgTargeting = settings.createGroup("Targeting");
    private final SettingGroup sgBowLock = settings.createGroup("Bow Target Lock");
    private final SettingGroup sgRandomization = settings.createGroup("Randomization");
    private final SettingGroup sgAI = settings.createGroup("AI KillAura");

    // --- Filter ---
    private final Setting<Set<EntityType<?>>> entities = sgFilter.add(new EntityTypeListSetting.Builder()
            .name("entities").description("Entities to aim at.").onlyAttackable().defaultValue(EntityTypes.PLAYER).build());
    private final Setting<Double> range = sgFilter.add(new DoubleSetting.Builder()
            .name("range").description("Max range for aimbot targeting.").defaultValue(6.0).min(0).sliderMax(8).build());
    private final Setting<EntityAgeTest> passiveMobAgeFilter = sgFilter.add(new EnumSetting.Builder<EntityAgeTest>()
            .name("passive-mob-age-filter").description("Age of passive mobs to target.").defaultValue(EntityAgeTest.Adult).build());
    private final Setting<EntityAgeTest> hostileMobAgeFilter = sgFilter.add(new EnumSetting.Builder<EntityAgeTest>()
            .name("hostile-mob-age-filter").description("Age of hostile mobs to target.").defaultValue(EntityAgeTest.Both).build());
    private final Setting<Boolean> ignoreNamed = sgFilter.add(new BoolSetting.Builder()
            .name("ignore-named").description("Skip named mobs.").defaultValue(false).build());
    private final Setting<Boolean> ignorePassive = sgFilter.add(new BoolSetting.Builder()
            .name("ignore-passive").description("Skip passive mobs.").defaultValue(true).build());
    private final Setting<Boolean> ignoreTamed = sgFilter.add(new BoolSetting.Builder()
            .name("ignore-tamed").description("Skip your tamed mobs.").defaultValue(false).build());
    private final Setting<Boolean> ignoreCreative = sgFilter.add(new BoolSetting.Builder()
            .name("ignore-creative").description("Skip creative players.").defaultValue(true).build());
    private final Setting<Boolean> ignoreFriends = sgFilter.add(new BoolSetting.Builder()
            .name("ignore-friends").description("Skip friends.").defaultValue(true).build());
    private final Setting<Boolean> ignoreShield = sgFilter.add(new BoolSetting.Builder()
            .name("ignore-shield").description("Skip shield users.").defaultValue(false).build());
    private final Setting<Boolean> useFovRange = sgFilter.add(new BoolSetting.Builder()
            .name("use-fov-range").description("Restrict by FOV.").defaultValue(true).build());
    private final Setting<Double> fovRange = sgFilter.add(new DoubleSetting.Builder()
            .name("fov-range").description("Max FOV.").sliderRange(0, 180).defaultValue(90).visible(useFovRange::get).build());
    private final Setting<Boolean> ignoreWalls = sgFilter.add(new BoolSetting.Builder()
            .name("ignore-walls").description("Aim through walls.").defaultValue(false).build());
    private final Setting<SortPriority> priority = sgFilter.add(new EnumSetting.Builder<SortPriority>()
            .name("priority").description("Target sorting.").defaultValue(SortPriority.ClosestAngle).build());
    private final Setting<OperationMode> itemFilteringMode = sgFilter.add(new EnumSetting.Builder<OperationMode>()
            .name("item-filtering-mode").description("Blacklist / Whitelist.").defaultValue(OperationMode.Blacklist).build());
    private final Setting<List<Item>> itemBlacklist = sgFilter.add(new ItemListSetting.Builder()
            .name("item-blacklist").description("Don't aim with these.").defaultValue(Items.COBWEB).visible(() -> itemFilteringMode.get() == OperationMode.Blacklist).build());
    private final Setting<List<Item>> itemWhitelist = sgFilter.add(new ItemListSetting.Builder()
            .name("item-whitelist").description("Aim only with these.").defaultValue(Items.BOW, Items.CROSSBOW, Items.TRIDENT).visible(() -> itemFilteringMode.get() == OperationMode.Whitelist).build());

    // --- Aim ---
    public final Setting<Double> targetMovementPrediction = sgAim.add(new DoubleSetting.Builder()
            .name("target-movement-prediction").description("Predict target movement.").min(0).sliderMax(20).defaultValue(0).build());
    private final Setting<AimAxes> aimAxes = sgAim.add(new EnumSetting.Builder<AimAxes>()
            .name("aim-axes").description("Yaw / pitch / both.").defaultValue(AimAxes.Both).build());
    private final Setting<Target> bodyTarget = sgAim.add(new EnumSetting.Builder<Target>()
            .name("aim-target").description("Body part.").defaultValue(Target.Head).build());
    private final Setting<Boolean> instantYaw = sgAim.add(new BoolSetting.Builder()
            .name("instant-yaw").description("Snap yaw.").defaultValue(false).build());
    private final Setting<Boolean> instantPitch = sgAim.add(new BoolSetting.Builder()
            .name("instant-pitch").description("Snap pitch.").defaultValue(false).build());
    private final Setting<Boolean> syncYawWithCooldown = sgAim.add(new BoolSetting.Builder()
            .name("sync-yaw-with-cooldown").description("Sync yaw with attack cooldown.").defaultValue(false).visible(() -> !instantYaw.get()).build());
    private final Setting<Boolean> syncPitchWithCooldown = sgAim.add(new BoolSetting.Builder()
            .name("sync-pitch-with-cooldown").description("Sync pitch with attack cooldown.").defaultValue(false).visible(() -> !instantPitch.get()).build());
    private final Setting<Double> speedYaw = sgAim.add(new DoubleSetting.Builder()
            .name("speed-yaw").description("Yaw speed.").min(0).defaultValue(1).sliderRange(0.1, 10).visible(() -> !instantYaw.get()).build());
    private final Setting<Double> speedPitch = sgAim.add(new DoubleSetting.Builder()
            .name("speed-pitch").description("Pitch speed.").min(0).defaultValue(1).sliderRange(0.1, 10).visible(() -> !instantPitch.get()).build());

    // --- Targeting ---
    private final Setting<Boolean> targetLock = sgTargeting.add(new BoolSetting.Builder()
            .name("target-lock").description("Lock one target.").defaultValue(true).build());
    private final Setting<Double> reactionDelay = sgTargeting.add(new DoubleSetting.Builder()
            .name("reaction-delay").description("Reaction delay ms.").defaultValue(0).min(0).sliderMax(1000).build());
    private final Setting<Boolean> stopWhenInsideHitbox = sgTargeting.add(new BoolSetting.Builder()
            .name("stop-when-inside-hitbox").description("Stop when crosshair inside hitbox.").defaultValue(false).build());

    // --- Bow Target Lock ---
    private final Setting<Boolean> bowTargetLock = sgBowLock.add(new BoolSetting.Builder()
            .name("enabled").description("Lock bow target.").defaultValue(false).build());
    private final Setting<Double> bowLockRange = sgBowLock.add(new DoubleSetting.Builder()
            .name("lock-range").description("Max bow lock distance.").defaultValue(6.0).min(1.0).sliderMax(16.0).visible(bowTargetLock::get).build());
    private final Setting<Boolean> bowLockOnlyPlayers = sgBowLock.add(new BoolSetting.Builder()
            .name("only-players").description("Players only.").defaultValue(true).visible(bowTargetLock::get).build());
    private final Setting<Boolean> bowLockIgnoreFov = sgBowLock.add(new BoolSetting.Builder()
            .name("ignore-fov").description("Ignore FOV.").defaultValue(true).visible(bowTargetLock::get).build());
    private final Setting<Boolean> bowLockIgnoreWalls = sgBowLock.add(new BoolSetting.Builder()
            .name("ignore-walls").description("Ignore walls.").defaultValue(true).visible(bowTargetLock::get).build());
    private final Setting<Boolean> bowLockResetOnWeaponChange = sgBowLock.add(new BoolSetting.Builder()
            .name("reset-on-weapon-change").description("Drop lock when switching weapons.").defaultValue(false).visible(bowTargetLock::get).build());

    // --- Randomization ---
    private final Setting<Boolean> randomizeSpeed = sgRandomization.add(new BoolSetting.Builder()
            .name("randomize-speed").description("Randomize aim speed.").defaultValue(false).build());
    private final Setting<Double> randomizeSpeedRange = sgRandomization.add(new DoubleSetting.Builder()
            .name("randomize-speed-range").description("Speed randomization range.").defaultValue(0.3).min(0.05).sliderMax(1).visible(randomizeSpeed::get).build());
    private final Setting<Double> randomizeInterval = sgRandomization.add(new DoubleSetting.Builder()
            .name("randomize-interval").description("Interval ms.").defaultValue(500).min(50).sliderMax(2000).visible(randomizeSpeed::get).build());
    private final Setting<Boolean> nonLinearAim = sgRandomization.add(new BoolSetting.Builder()
            .name("non-linear-aim").description("Gaussian noise.").defaultValue(false).build());
    private final Setting<Double> nonLinearStrength = sgRandomization.add(new DoubleSetting.Builder()
            .name("non-linear-strength").description("Noise strength.").defaultValue(0.15).min(0.01).sliderMax(1).visible(nonLinearAim::get).build());

    // --- AI KillAura ---
    public final Setting<Boolean> aiEnabled = sgAI.add(new BoolSetting.Builder()
            .name("enabled").description("Enable AI modulated rotation.").defaultValue(false).build());
    private final Setting<Boolean> pauseBaseAimbot = sgAI.add(new BoolSetting.Builder()
            .name("base-aimbot-off").description("Disables default aimbot rotation completely. Use while recording.").defaultValue(false).build());
    private final Setting<Boolean> aiAutoRecord = sgAI.add(new BoolSetting.Builder()
            .name("auto-record-fights").description("Automatically record when in FIGHT context.").defaultValue(false).build());
    private final Setting<Double> aiFightRange = sgAI.add(new DoubleSetting.Builder()
            .name("fight-range").description("Distance to detect FIGHT context.").defaultValue(4.5).min(1.0).sliderMax(8.0).build());
    private final Setting<Double> aiChaseRange = sgAI.add(new DoubleSetting.Builder()
            .name("chase-range").description("Distance to detect CHASE context.").defaultValue(6.0).min(1.0).sliderMax(10.0).build());
    private final Setting<Double> aiLookAngle = sgAI.add(new DoubleSetting.Builder()
            .name("look-angle").description("FOV for 'looking at target'.").defaultValue(45.0).min(5.0).sliderMax(120.0).build());
    private final Setting<Boolean> aiGCDQuantization = sgAI.add(new BoolSetting.Builder()
            .name("gcd-quantization").description("Quantize rotation deltas by recovered GCD.").defaultValue(true).build());
    private final Setting<Boolean> aiUseRecordedJitter = sgAI.add(new BoolSetting.Builder()
            .name("use-recorded-jitter").description("Use recorded std-dev for speed randomization.").defaultValue(true).build());
    private final Setting<Double> aiPauseChance = sgAI.add(new DoubleSetting.Builder()
            .name("pause-chance").description("Probability (%) of skipping a rotation tick.").defaultValue(5.0).min(0.0).sliderMax(30.0).build());
    private final Setting<Boolean> aiLogToFile = sgAI.add(new BoolSetting.Builder()
            .name("log-to-file").description("Write session samples to a CSV log file.").defaultValue(true).build());
    private final Setting<Boolean> aiRenderContext = sgAI.add(new BoolSetting.Builder()
            .name("render-context").description("Show current context in chat on change.").defaultValue(false).build());

    // ==========================================================
    // СОСТОЯНИЕ
    // ==========================================================
    private final List<AimTrajectory> trajectories = new ArrayList<>();
    private final Random random = new Random();
    private LivingEntity lockedTarget = null;
    private LivingEntity bowLockedTarget = null;
    private long invisibleSince = 0;
    private long lastRandomizeTime = 0;
    private double currentRandomMultiplier = 1.0;

    // AI State
    private boolean recording = false;
    private final List<RotationSample> samples = new ArrayList<>();
    private final Map<String, AIPattern> patterns = new HashMap<>();
    private boolean patternsAnalyzed = false;
    private float baseGCD = 0f;
    private float lastYaw = 0f;
    private float lastPitch = 0f;
    private String currentContext = "IDLE";
    private String lastLoggedContext = "";
    private long recordingStartMs = 0;

    // Live File Writer
    private BufferedWriter logWriter = null;
    private String currentLogFilename = "";

    public ZAimbot() {
        super(Meteorist.CATEGORY, "z-aimbot", "AI-driven aimbot for Grim/FunTime.");
    }

    @Override
    public void onActivate() {
        lockedTarget = null;
        bowLockedTarget = null;
        invisibleSince = 0;
        lastRandomizeTime = 0;
        currentRandomMultiplier = 1.0;
        
        // ВАЖНО: Мы НЕ очищаем samples и patterns здесь, чтобы они не стирались при
        // перезагрузке модуля (нажатии not aim и т.д.)
        
        lastYaw = mc.player != null ? mc.player.getYRot() : 0;
        lastPitch = mc.player != null ? mc.player.getXRot() : 0;
        currentContext = "IDLE";
        lastLoggedContext = "";
    }

    @Override
    public void onDeactivate() {
        stopRecording(); // Закрываем файл при выключении
        lockedTarget = null;
        bowLockedTarget = null;
        invisibleSince = 0;
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.level == null) return;

        updateContext();
        updateBowLock();
        handleRecording();

        if (!targetLock.get()) {
            lockedTarget = null;
        } else if (lockedTarget == null || lockedTarget.isRemoved() || !lockedTarget.isAlive()) {
            lockedTarget = findNearestPlayer();
        }
    }

    private void updateContext() {
        String ctx = computeContext();
        if (!ctx.equals(currentContext)) {
            currentContext = ctx;
            if (aiRenderContext.get() && aiEnabled.get() && !ctx.equals(lastLoggedContext)) {
                lastLoggedContext = ctx;
                info("AI context: " + ctx);
            }
        }
    }

    private String computeContext() {
        if (mc.player == null) return "IDLE";
        
        // Ослабляем проверку: меч в руке или пустая рука (для тестов)
        boolean hasWeapon = isHoldingSword() || mc.player.getMainHandItem().isEmpty();
        if (!hasWeapon) return "IDLE";

        LivingEntity target = findNearestEnemy(aiChaseRange.get());
        if (target == null) return "SEARCH";

        double dist = Math.sqrt(mc.player.distanceToSqr(target));
        boolean attacking = Input.isPressed(mc.options.keyAttack);
        boolean moving = mc.player.input.hasForwardImpulse();
        boolean looking = calculateFov(mc.player, target) < aiLookAngle.get();

        if (attacking && dist <= aiFightRange.get() && looking) return "FIGHT";
        if (!attacking && moving && dist <= aiChaseRange.get() && looking) return "CHASE";
        if (!attacking && looking && dist <= aiChaseRange.get()) return "TRACK";
        if (!looking && dist <= aiFightRange.get()) return "AWARE";
        return "SEARCH";
    }

    private LivingEntity findNearestEnemy(double maxRange) {
        if (mc.level == null || mc.player == null) return null;
        LivingEntity best = null;
        double bestDist = maxRange * maxRange;
        for (Player p : mc.level.players()) {
            if (p == mc.player) continue;
            if (!p.isAlive()) continue;
            if (ignoreCreative.get() && p.isCreative()) continue;
            if (ignoreFriends.get() && !Friends.get().shouldAttack(p)) continue;
            double d = mc.player.distanceToSqr(p);
            if (d < bestDist) { bestDist = d; best = p; }
        }
        return best;
    }

    private boolean isHoldingSword() {
        if (mc.player == null) return false;
        return mc.player.getMainHandItem().is(ItemTags.SWORDS);
    }

    // ==========================================================
    // ЗАПИСЬ (СТРИМИНГ В ФАЙЛ НА КАЖДОМ ТИКЕ)
    // ==========================================================
    private void handleRecording() {
        if (mc.player == null) return;

        boolean shouldRecord = recording || (aiAutoRecord.get() && "FIGHT".equals(currentContext));

        if (!shouldRecord) {
            lastYaw = mc.player.getYRot();
            lastPitch = mc.player.getXRot();
            return;
        }

        float currentYaw = mc.player.getYRot();
        float currentPitch = mc.player.getXRot();
        float deltaYaw = Mth.wrapDegrees(currentYaw - lastYaw);
        float deltaPitch = currentPitch - lastPitch;
        lastYaw = currentYaw;
        lastPitch = currentPitch;

        LivingEntity target = findNearestEnemy(aiChaseRange.get());
        double dist = target != null ? Math.sqrt(mc.player.distanceToSqr(target)) : -1;
        float targetYaw = 0, targetPitch = 0;
        if (target != null) {
            targetYaw = (float) Rotations.getYaw(target.position());
            targetPitch = (float) Rotations.getPitch(target, bodyTarget.get());
        }

        RotationSample s = new RotationSample();
        s.context = currentContext;
        s.deltaYaw = deltaYaw;
        s.deltaPitch = deltaPitch;
        s.distance = dist;
        s.attacking = Input.isPressed(mc.options.keyAttack);
        s.jumping = !mc.player.onGround();
        s.sprinting = mc.player.isSprinting();
        s.cooldown = mc.player.getAttackStrengthScale(0.5f);
        s.targetYaw = targetYaw;
        s.targetPitch = targetPitch;
        s.timeMs = System.currentTimeMillis();
        
        samples.add(s);
        writeSampleToFile(s, currentYaw, currentPitch);
    }

    private void writeSampleToFile(RotationSample s, float currentYaw, float currentPitch) {
        if (!aiLogToFile.get()) return;
        if (logWriter == null) return;
        try {
            logWriter.write(String.format(Locale.ROOT,
                    "%s,%.4f,%.4f,%.4f,%.4f,%.4f,%.4f,%.3f,%b,%.2f,%b,%b,%d\n",
                    s.context, currentYaw, currentPitch, s.deltaYaw, s.deltaPitch, s.targetYaw, s.targetPitch,
                    s.distance, s.attacking, s.cooldown, s.jumping, s.sprinting, s.timeMs
            ));
            logWriter.flush(); // Принудительно сохраняем на диск каждый тик!
        } catch (Exception ignored) {}
    }

    private void startRecording() {
        if (recording) return;
        
        // Не очищаем samples.clear(), чтобы не терять прошлые данные!
        // Но если хотим новую сессию в файле, создадим новый файл.
        
        recordingStartMs = System.currentTimeMillis();
        recording = true;
        
        if (aiLogToFile.get()) {
            try {
                SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd_HH-mm-ss");
                currentLogFilename = "meteorist_ai_session_" + sdf.format(new Date(recordingStartMs)) + ".csv";
                File file = new File(mc.gameDirectory, currentLogFilename);
                logWriter = new BufferedWriter(new FileWriter(file, true));
                
                // Если файл новый, пишем шапку
                if (file.length() == 0) {
                    logWriter.write("context,yaw,pitch,deltaYaw,deltaPitch,targetYaw,targetPitch,dist,attacking,cooldown,jumping,sprinting,timeMs\n");
                    logWriter.flush();
                }
                info("Recording to " + currentLogFilename);
            } catch (Exception e) {
                error("Failed to open log file: " + e.getMessage());
                logWriter = null;
            }
        }
        info("Recording started. Tracking your movement every tick.");
    }

    private void stopRecording() {
        if (!recording) return;
        recording = false;
        
        if (logWriter != null) {
            try {
                logWriter.close();
                info("Recording stopped. Saved to " + currentLogFilename);
            } catch (Exception e) {
                error("Failed to close log file.");
            }
            logWriter = null;
        }
    }

    // ==========================================================
    // АНАЛИЗ
    // ==========================================================
    private void analyzePatterns() {
        if (samples.isEmpty()) {
            warning("No samples. Record first.");
            return;
        }

        patterns.clear();
        baseGCD = computeGCD(samples);
        
        if (baseGCD < 0.005f) {
            baseGCD = 0.15f;
            warning("GCD could not be determined. Using default: 0.15");
        }

        Map<String, List<RotationSample>> grouped = new HashMap<>();
        for (RotationSample s : samples) {
            grouped.computeIfAbsent(s.context, k -> new ArrayList<>()).add(s);
        }

        for (Map.Entry<String, List<RotationSample>> entry : grouped.entrySet()) {
            List<RotationSample> list = entry.getValue();
            if (list.size() < 5) continue;

            AIPattern p = new AIPattern();
            p.sampleCount = list.size();

            double sumYaw = 0, sumPitch = 0;
            for (RotationSample s : list) {
                sumYaw += Math.abs(s.deltaYaw);
                sumPitch += Math.abs(s.deltaPitch);
            }
            p.avgYawAbs = sumYaw / list.size();
            p.avgPitchAbs = sumPitch / list.size();

            double varYaw = 0, varPitch = 0;
            for (RotationSample s : list) {
                varYaw += Math.pow(Math.abs(s.deltaYaw) - p.avgYawAbs, 2);
                varPitch += Math.pow(Math.abs(s.deltaPitch) - p.avgPitchAbs, 2);
            }
            p.yawStdDev = Math.sqrt(varYaw / list.size());
            p.pitchStdDev = Math.sqrt(varPitch / list.size());

            p.yawRelStdDev = p.avgYawAbs > 0 ? (float) (p.yawStdDev / p.avgYawAbs) : 0f;
            p.pitchRelStdDev = p.avgPitchAbs > 0 ? (float) (p.pitchStdDev / p.avgPitchAbs) : 0f;

            int pauses = 0;
            for (RotationSample s : list) {
                if (Math.abs(s.deltaYaw) < 0.001 && Math.abs(s.deltaPitch) < 0.001) pauses++;
            }
            p.pauseProbability = (float) pauses / list.size();

            patterns.put(entry.getKey(), p);
        }

        patternsAnalyzed = !patterns.isEmpty();
        info("Analyzed: " + patterns.keySet() + " | GCD: " + baseGCD);
    }

    private float computeGCD(List<RotationSample> samples) {
        List<Integer> vals = new ArrayList<>();
        for (RotationSample s : samples) {
            float dY = Math.abs(s.deltaYaw);
            float dP = Math.abs(s.deltaPitch);
            if (dY > 0.01f && dY < 5f) vals.add(Math.round(dY * 10000f));
            if (dP > 0.01f && dP < 5f) vals.add(Math.round(dP * 10000f));
        }
        if (vals.size() < 10) return 0f;

        int g = vals.get(0);
        for (int i = 1; i < vals.size() && g > 1; i++) {
            g = gcd(g, vals.get(i));
        }
        return g > 1 ? g / 10000f : 0f;
    }

    private static int gcd(int a, int b) {
        while (b != 0) {
            int t = b;
            b = a % b;
            a = t;
        }
        return Math.abs(a);
    }

    private AIPattern getPatternForContext(String context) {
        if (!patternsAnalyzed) return null;
        AIPattern p = patterns.get(context);
        if (p != null) return p;
        if ("FIGHT".equals(context)) return patterns.get("SEARCH");
        return null;
    }

    // ==========================================================
    // TARGET & RENDER
    // ==========================================================
    private void updateBowLock() {
        if (!bowTargetLock.get()) { bowLockedTarget = null; return; }
        boolean holdingBow = isHoldingBow();
        if (!holdingBow) {
            if (bowLockResetOnWeaponChange.get()) bowLockedTarget = null;
            return;
        }
        if (bowLockedTarget != null) {
            boolean invalid = bowLockedTarget.isRemoved()
                    || !bowLockedTarget.isAlive()
                    || mc.player.distanceToSqr(bowLockedTarget) > bowLockRange.get() * bowLockRange.get()
                    || (bowLockOnlyPlayers.get() && !(bowLockedTarget instanceof Player));
            if (invalid) bowLockedTarget = null;
        }
        if (bowLockedTarget == null) bowLockedTarget = findBowLockTarget();
    }

    private LivingEntity findNearestPlayer() {
        if (mc.level == null || mc.player == null) return null;
        LivingEntity best = null;
        double bestDist = Double.MAX_VALUE;
        for (Player p : mc.level.players()) {
            if (p == mc.player) continue;
            if (!entityCheck(p)) continue;
            double d = mc.player.distanceToSqr(p);
            if (d < bestDist) { bestDist = d; best = p; }
        }
        return best;
    }

    private LivingEntity findBowLockTarget() {
        if (mc.level == null || mc.player == null) return null;
        LivingEntity best = null;
        double bestDist = bowLockRange.get() * bowLockRange.get();
        for (Player p : mc.level.players()) {
            if (p == mc.player) continue;
            if (!bowEntityCheck(p)) continue;
            double d = mc.player.distanceToSqr(p);
            if (d < bestDist) { bestDist = d; best = p; }
        }
        return best;
    }

    private boolean bowEntityCheck(Entity entity) {
        if (entity == mc.player || entity == mc.getCameraEntity()) return false;
        if (!entity.isAlive()) return false;
        if (entity instanceof LivingEntity living && living.isDeadOrDying()) return false;
        if (mc.player.distanceToSqr(entity) > bowLockRange.get() * bowLockRange.get()) return false;
        if (!entities.get().contains(entity.getType())) return false;
        if (ignoreNamed.get() && entity.hasCustomName()) return false;
        if (ignoreTamed.get() && entity instanceof OwnableEntity ownable && Objects.equals(ownable.getOwner(), mc.player)) return false;
        if (ignorePassive.get() && isPassive(entity)) return false;
        if (entity instanceof Player player) {
            if (ignoreCreative.get() && player.isCreative()) return false;
            if (ignoreFriends.get() && !Friends.get().shouldAttack(player)) return false;
            if (ignoreShield.get() && player.isBlocking()) return false;
        }
        if (!bowLockIgnoreFov.get() && useFovRange.get() && calculateFov(mc.player, entity) > fovRange.get()) return false;
        if (!bowLockIgnoreWalls.get() && !ignoreWalls.get() && !PlayerUtils.canSeeEntity(entity)) return false;
        return true;
    }

    @EventHandler
    private void onRender3D(Render3DEvent event) {
        if (mc.player == null || mc.level == null) return;

        Entity target = getCurrentTarget();
        if (target == null) return;

        Item heldItem = mc.player.getMainHandItem().getItem();
        if (itemFilteringMode.get() == OperationMode.Blacklist
                ? itemBlacklist.get().contains(heldItem)
                : !itemWhitelist.get().contains(heldItem)) return;

        long now = System.currentTimeMillis();
        if (reactionDelay.get() > 0) {
            boolean visible = PlayerUtils.canSeeEntity(target);
            if (!visible) {
                if (invisibleSince == 0) invisibleSince = now;
                if (now - invisibleSince < reactionDelay.get().longValue()) return;
            } else invisibleSince = 0;
        }

        if (stopWhenInsideHitbox.get() && isCrosshairInsideHitbox(target)) return;
        updateRandomMultiplier();
        
        // Если base-aimbot выключен, мы не трогаем камеру (нужно для чистой записи)
        if (pauseBaseAimbot.get() && !aiEnabled.get()) {
            return;
        }

        aim(mc.player, target);
    }

    private Entity getCurrentTarget() {
        if (bowTargetLock.get() && isHoldingBow() && bowLockedTarget != null) {
            if (bowLockedTarget.isRemoved()
                    || !bowLockedTarget.isAlive()
                    || mc.player.distanceToSqr(bowLockedTarget) > bowLockRange.get() * bowLockRange.get()) return null;
            return bowLockedTarget;
        }
        if (targetLock.get()) {
            if (lockedTarget == null || lockedTarget.isRemoved() || !lockedTarget.isAlive()) {
                lockedTarget = findNearestPlayer();
            }
            return lockedTarget;
        }
        return TargetUtils.get(this::entityCheck, priority.get());
    }

    private void updateRandomMultiplier() {
        if (!randomizeSpeed.get()) { currentRandomMultiplier = 1.0; return; }
        long now = System.currentTimeMillis();
        if (now - lastRandomizeTime >= randomizeInterval.get().longValue()) {
            double r = randomizeSpeedRange.get();
            currentRandomMultiplier = 1.0 + (random.nextDouble() * 2 - 1) * r;
            lastRandomizeTime = now;
        }
    }

    private boolean isCrosshairInsideHitbox(Entity target) {
        Vec3 eye = mc.player.getEyePosition(1.0f);
        Vec3 look = mc.player.getViewVector(1.0f);
        Vec3 end = eye.add(look.scale(6.0));
        return target.getBoundingBox().clip(eye, end).isPresent();
    }

    private boolean entityCheck(Entity entity) {
        if (entity == mc.player || entity == mc.getCameraEntity()) return false;
        if (!entity.isAlive()) return false;
        if (entity instanceof LivingEntity livingEntity && livingEntity.isDeadOrDying()) return false;
        if (!PlayerUtils.isWithin(entity, range.get())) return false;
        if (!entities.get().contains(entity.getType())) return false;
        if (ignoreNamed.get() && entity.hasCustomName()) return false;
        if (ignoreTamed.get() && entity instanceof OwnableEntity ownable && Objects.equals(ownable.getOwner(), mc.player)) return false;
        if (ignorePassive.get() && isPassive(entity)) return false;
        if (entity instanceof Player player) {
            if (ignoreCreative.get() && player.isCreative()) return false;
            if (ignoreFriends.get() && !Friends.get().shouldAttack(player)) return false;
            if (ignoreShield.get() && player.isBlocking()) return false;
        }
        if (entity instanceof LivingEntity livingEntity) {
            if (entity instanceof Zombie || entity instanceof Piglin || entity instanceof Hoglin || entity instanceof Zoglin) {
                return hostileMobAgeFilter.get().test(livingEntity);
            }
            if (entity instanceof AgeableMob && (!(entity instanceof Frog || entity instanceof Parrot))) {
                return passiveMobAgeFilter.get().test(livingEntity);
            }
        }
        if (useFovRange.get() && calculateFov(mc.player, entity) > fovRange.get()) return false;
        return ignoreWalls.get() || PlayerUtils.canSeeEntity(entity);
    }

    private boolean isPassive(Entity entity) {
        return switch (entity) {
            case Enderman enderman -> !enderman.isCreepy();
            case ZombifiedPiglin piglin -> !piglin.isAggressive();
            case Wolf wolf -> !wolf.isAggressive();
            default -> false;
        };
    }

    private boolean isHoldingBow() {
        if (mc.player == null) return false;
        Item item = mc.player.getMainHandItem().getItem();
        return item == Items.BOW || item == Items.CROSSBOW;
    }

    // ==========================================================
    // AI AIM LOGIC (ИСПРАВЛЕНО)
    // ==========================================================
    private void aim(LivingEntity player, Entity target) {
        Vec3 predictedPos = target.position().add(target.getDeltaMovement().scale(targetMovementPrediction.get()));
        float yaw = (float) Rotations.getYaw(predictedPos);

        float pitch;
        Item usedItem = mc.player.getMainHandItem().getItem();
        AimTrajectory matchingTrajectory = trajectories.stream()
                .filter(t -> t.items.get().contains(usedItem))
                .findFirst()
                .orElse(null);

        if (matchingTrajectory != null) {
            pitch = calculatePitchWithTrajectory(player, target, matchingTrajectory);
        } else {
            pitch = (float) Rotations.getPitch(target, bodyTarget.get());
        }

        float yawDifference = Mth.wrapDegrees(yaw - player.getYRot());
        float pitchDifference = Mth.wrapDegrees(pitch - player.getXRot());

        float aiYawMult = 1.0f;
        float aiPitchMult = 1.0f;
        boolean aiPause = false;

        // ИИ применяет только положительный модификатор к скорости (не замедляет)
        if (aiEnabled.get() && patternsAnalyzed) {
            AIPattern p = getPatternForContext(currentContext);
            if (p != null) {
                if (aiUseRecordedJitter.get()) {
                    float jitterY = (float) random.nextGaussian() * Math.min(0.3f, p.yawRelStdDev);
                    float jitterP = (float) random.nextGaussian() * Math.min(0.3f, p.pitchRelStdDev);
                    aiYawMult = Math.max(0.8f, 1.0f + jitterY);
                    aiPitchMult = Math.max(0.8f, 1.0f + jitterP);
                }
                if (aiPauseChance.get() > 0
                        && random.nextFloat() < (aiPauseChance.get() / 100f + p.pauseProbability)) {
                    aiPause = true;
                }
            }
        }

        if (aiPause) return;

        // YAW
        if (instantYaw.get()) {
            if (aimAxes.get() == AimAxes.Both || aimAxes.get() == AimAxes.OnlyYaw) {
                player.setYRot(yaw);
            }
        } else if (aimAxes.get() == AimAxes.Both || aimAxes.get() == AimAxes.OnlyYaw) {
            float cooldownProgress = syncYawWithCooldown.get() ? mc.player.getAttackStrengthScale(0) : 1;
            float yawSpeedFactor = speedYaw.get().floatValue() / 10 * aiYawMult;
            if (randomizeSpeed.get()) yawSpeedFactor *= (float) currentRandomMultiplier;
            if (nonLinearAim.get()) yawSpeedFactor *= 1.0f + (float) (random.nextGaussian() * nonLinearStrength.get());

            float delta = yawDifference * cooldownProgress * yawSpeedFactor;

            // Квантование GCD (защита от нуля)
            if (aiEnabled.get() && aiGCDQuantization.get() && baseGCD > 0.001f) {
                float qDelta = Math.round(delta / baseGCD) * baseGCD;
                if (qDelta == 0 && Math.abs(delta) > 0.0001f) {
                    qDelta = Math.signum(delta) * baseGCD;
                }
                delta = qDelta;
            }
            player.setYRot(player.getYRot() + delta);
        }

        // PITCH
        if (instantPitch.get()) {
            if (aimAxes.get() == AimAxes.Both || aimAxes.get() == AimAxes.OnlyPitch) {
                player.setXRot(pitch);
            }
        } else if (aimAxes.get() == AimAxes.Both || aimAxes.get() == AimAxes.OnlyPitch) {
            float cooldownProgress = syncPitchWithCooldown.get() ? mc.player.getAttackStrengthScale(0) : 1;
            float pitchSpeedFactor = speedPitch.get().floatValue() / 10 * aiPitchMult;
            if (randomizeSpeed.get()) pitchSpeedFactor *= (float) currentRandomMultiplier;
            if (nonLinearAim.get()) pitchSpeedFactor *= 1.0f + (float) (random.nextGaussian() * nonLinearStrength.get());

            float delta = pitchDifference * cooldownProgress * pitchSpeedFactor;

            if (aiEnabled.get() && aiGCDQuantization.get() && baseGCD > 0.001f) {
                float qDelta = Math.round(delta / baseGCD) * baseGCD;
                if (qDelta == 0 && Math.abs(delta) > 0.0001f) {
                    qDelta = Math.signum(delta) * baseGCD;
                }
                delta = qDelta;
            }
            player.setXRot(player.getXRot() + delta);
        }
    }

    private float calculatePitchWithTrajectory(LivingEntity player, Entity target, AimTrajectory traj) {
        Vec3 playerEye = player.getEyePosition();
        Vec3 targetPos = target.position().add(0, target.getBoundingBox().getYsize() / 2, 0);
        double dx = targetPos.x - playerEye.x;
        double dy = targetPos.y - playerEye.y;
        double dz = targetPos.z - playerEye.z;
        double hDist = Math.sqrt(dx * dx + dz * dz);
        if (hDist == 0) return 0;
        double g = 0.006 * traj.gravity.get();
        double v = traj.velocityScale.get();
        double vSq = v * v;
        double sqrtPart = vSq * vSq - g * (g * hDist * hDist + 2 * dy * vSq);
        if (sqrtPart < 0) return (float) Rotations.getPitch(target, bodyTarget.get());
        double pitchRad = Math.atan((vSq - Math.sqrt(sqrtPart)) / (g * hDist));
        return (float) -Math.toDegrees(pitchRad);
    }

    // ==========================================================
    // GUI
    // ==========================================================
    @Override
    public WWidget getWidget(GuiTheme theme) {
        WVerticalList list = theme.verticalList();
        fillWidget(theme, list);
        return list;
    }

    private void fillWidget(GuiTheme theme, WVerticalList list) {
        list.clear();

        // --- ГЛАВНЫЙ ТУМБЛЕР ИИ ---
        WButton aiToggle = list.add(theme.button(aiEnabled.get() ? "AI Rotation: ON" : "AI Rotation: OFF")).expandX().widget();
        aiToggle.action = () -> {
            aiEnabled.set(!aiEnabled.get());
            fillWidget(theme, list);
        };

        // --- КНОПКИ УПРАВЛЕНИЯ ---
        WContainer aiControls = list.add(theme.horizontalList()).expandX().widget();

        WButton recBtn = aiControls.add(theme.button(recording ? "Stop Recording" : "Start Recording")).expandX().widget();
        recBtn.action = () -> {
            if (recording) stopRecording();
            else startRecording();
            fillWidget(theme, list);
        };

        WButton analyzeBtn = aiControls.add(theme.button("Analyze")).expandX().widget();
        analyzeBtn.action = () -> {
            analyzePatterns();
            fillWidget(theme, list);
        };

        WButton clearBtn = aiControls.add(theme.button("Clear")).expandX().widget();
        clearBtn.action = () -> {
            samples.clear();
            patterns.clear();
            patternsAnalyzed = false;
            baseGCD = 0f;
            fillWidget(theme, list);
        };

        // --- СТАТУС И СТАТИСТИКА ---
        String status = "Samples: " + samples.size()
                + " | Patterns: " + patterns.size()
                + " | GCD: " + (baseGCD > 0 ? String.format(Locale.ROOT, "%.5f", baseGCD) : "-")
                + " | Context: " + currentContext;
        list.add(theme.label(status)).expandX();

        if (patternsAnalyzed) {
            for (Map.Entry<String, AIPattern> e : patterns.entrySet()) {
                AIPattern p = e.getValue();
                String info = String.format(Locale.ROOT,
                        "%s: n=%d, yaw=%.2f, pitch=%.2f, pause=%.1f%%",
                        e.getKey(), p.sampleCount, p.avgYawAbs, p.avgPitchAbs, p.pauseProbability * 100);
                list.add(theme.label(info)).expandX();
            }
        }

        list.add(theme.horizontalSeparator()).expandX();

        // --- ТРАЕКТОРИИ ---
        for (AimTrajectory trajectory : trajectories) {
            list.add(theme.settings(trajectory.settings)).expandX();
            WContainer controls = list.add(theme.horizontalList()).widget();
            if (trajectories.size() > 1) {
                WContainer moveContainer = controls.add(theme.horizontalList()).expandX().widget();
                int index = trajectories.indexOf(trajectory);
                if (index > 0) {
                    WButton moveUp = moveContainer.add(theme.button(Meteorist.ARROW_UP)).expandX().widget();
                    moveUp.action = () -> { trajectories.remove(index); trajectories.add(index - 1, trajectory); fillWidget(theme, list); };
                }
                if (index < trajectories.size() - 1) {
                    WButton moveDown = moveContainer.add(theme.button(Meteorist.ARROW_DOWN)).expandX().widget();
                    moveDown.action = () -> { trajectories.remove(index); trajectories.add(index + 1, trajectory); fillWidget(theme, list); };
                }
            }
            WButton copy = controls.add(theme.button(COPY)).widget();
            copy.action = () -> { trajectories.add(trajectories.indexOf(trajectory), trajectory.copy()); fillWidget(theme, list); };
            WMinus remove = controls.add(theme.minus()).widget();
            remove.action = () -> { trajectories.remove(trajectory); fillWidget(theme, list); };
        }

        if (!trajectories.isEmpty()) list.add(theme.horizontalSeparator()).expandX();

        WContainer controls = list.add(theme.horizontalList()).expandX().widget();
        WButton add = controls.add(theme.button("Add Trajectory")).expandX().widget();
        add.action = () -> { trajectories.add(new AimTrajectory()); fillWidget(theme, list); };
        WButton removeAll = controls.add(theme.button("Remove All Trajectories")).expandX().widget();
        removeAll.action = () -> { trajectories.clear(); fillWidget(theme, list); };

        MeteoristConfigManager.configManager(theme, list, this);
    }

    // ==========================================================
    // ВНУТРЕННИЕ КЛАССЫ
    // ==========================================================
    private static class RotationSample {
        String context;
        float deltaYaw, deltaPitch;
        double distance;
        boolean attacking, jumping, sprinting;
        float cooldown;
        float targetYaw, targetPitch;
        long timeMs;
    }

    private static class AIPattern {
        int sampleCount;
        double avgYawAbs, avgPitchAbs;
        double yawStdDev, pitchStdDev;
        float yawRelStdDev, pitchRelStdDev;
        float pauseProbability;
    }

    public enum OperationMode { Blacklist, Whitelist }
    public enum AimAxes { Both, OnlyYaw, OnlyPitch }
}
