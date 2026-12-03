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
import meteordevelopment.meteorclient.systems.modules.combat.BowAimbot;
import meteordevelopment.meteorclient.utils.entity.EntityAgeTest;
import meteordevelopment.meteorclient.utils.entity.SortPriority;
import meteordevelopment.meteorclient.utils.entity.Target;
import meteordevelopment.meteorclient.utils.entity.TargetUtils;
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
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import zgoly.meteorist.Meteorist;
import zgoly.meteorist.utils.config.MeteoristConfigManager;

import java.util.*;

import static meteordevelopment.meteorclient.gui.renderer.GuiRenderer.COPY;
import static zgoly.meteorist.utils.MeteoristUtils.calculateFov;

/**
 * ZAimbot — aimbot с реальной ротацией (setYRot / setXRot).
 * Никаких silent-пакетов, никакой фейковой ротации «спиной».
 * Вся логика совпадает с ванильным поведением мыши.
 *
 * Основные фичи:
 *  - Фильтрация сущностей (типы, дистанция, FOV, стены, друзья, творческие, щиты, возраст мобов).
 *  - Приоритеты таргетинга (ближайший угол, ближайший, самый здоровый и т.п.).
 *  - Реакционная задержка, если цель стала невидимой.
 *  - Плавная ротация с настройкой скорости по осям yaw/pitch.
 *  - Синхронизация скорости ротации с кулдауном атаки.
 *  - Рандомизация скорости и нелинейный аим (гауссов шум).
 *  - Траектории для разных предметов (лук, трезубец и т.п.) — расчёт баллистики.
 *  - **Bow Target Lock**: удержание одной цели при стрельбе из лука/арбалета.
 *  - Кастомный виджет с настройками и траекториями.
 */
public class ZAimbot extends Module {
    // ==========================================================
    // ГРУППЫ НАСТРОЕК
    // ==========================================================
    private final SettingGroup sgFilter = settings.createGroup("Filter");
    private final SettingGroup sgAim = settings.createGroup("Aim");
    private final SettingGroup sgTargeting = settings.createGroup("Targeting");
    private final SettingGroup sgRandomization = settings.createGroup("Randomization");
    private final SettingGroup sgBowLock = settings.createGroup("Bow Target Lock");

    // ==========================================================
    // FILTER
    // ==========================================================
    private final Setting<Set<EntityType<?>>> entities = sgFilter.add(new EntityTypeListSetting.Builder()
            .name("entities")
            .description("Entities to aim at.")
            .onlyAttackable()
            .defaultValue(EntityTypes.PLAYER)
            .build()
    );

    private final Setting<Double> range = sgFilter.add(new DoubleSetting.Builder()
            .name("range")
            .description("The maximum range the entity can be to aim at it.")
            .defaultValue(4.5)
            .min(0)
            .sliderMax(6)
            .build()
    );

    private final Setting<EntityAgeTest> passiveMobAgeFilter = sgFilter.add(new EnumSetting.Builder<EntityAgeTest>()
            .name("passive-mob-age-filter")
            .description("Determines the age of passive mobs to target (animals, villagers).")
            .defaultValue(EntityAgeTest.Adult)
            .build()
    );

    private final Setting<EntityAgeTest> hostileMobAgeFilter = sgFilter.add(new EnumSetting.Builder<EntityAgeTest>()
            .name("hostile-mob-age-filter")
            .description("Determines the age of hostile mobs to target (zombies, piglins, hoglins, zoglins).")
            .defaultValue(EntityAgeTest.Both)
            .build()
    );

    private final Setting<Boolean> ignoreNamed = sgFilter.add(new BoolSetting.Builder()
            .name("ignore-named")
            .description("Whether or not to aim at mobs with a name.")
            .defaultValue(false)
            .build()
    );

    private final Setting<Boolean> ignorePassive = sgFilter.add(new BoolSetting.Builder()
            .name("ignore-passive")
            .description("Will only aim at sometimes passive mobs if they are targeting you.")
            .defaultValue(true)
            .build()
    );

    private final Setting<Boolean> ignoreTamed = sgFilter.add(new BoolSetting.Builder()
            .name("ignore-tamed")
            .description("Will avoid aiming at mobs you tamed.")
            .defaultValue(false)
            .build()
    );

    private final Setting<Boolean> ignoreCreative = sgFilter.add(new BoolSetting.Builder()
            .name("ignore-creative")
            .description("Will avoid aiming at players in creative mode.")
            .defaultValue(true)
            .build()
    );

    private final Setting<Boolean> ignoreFriends = sgFilter.add(new BoolSetting.Builder()
            .name("ignore-friends")
            .description("Will avoid aiming at players on your friends list.")
            .defaultValue(true)
            .build()
    );

    private final Setting<Boolean> ignoreShield = sgFilter.add(new BoolSetting.Builder()
            .name("ignore-shield")
            .description("Will avoid aiming at players who are using a shield.")
            .defaultValue(false)
            .build()
    );

    private final Setting<Boolean> useFovRange = sgFilter.add(new BoolSetting.Builder()
            .name("use-fov-range")
            .description("Restrict aiming to entities within the specified FOV.")
            .defaultValue(true)
            .build()
    );

    private final Setting<Double> fovRange = sgFilter.add(new DoubleSetting.Builder()
            .name("fov-range")
            .description("Maximum Field of View (FOV) range for targeting entities.")
            .sliderRange(0, 180)
            .defaultValue(90)
            .visible(useFovRange::get)
            .build()
    );

    private final Setting<Boolean> ignoreWalls = sgFilter.add(new BoolSetting.Builder()
            .name("ignore-walls")
            .description("Allow aiming through walls.")
            .defaultValue(false)
            .build()
    );

    private final Setting<SortPriority> priority = sgFilter.add(new EnumSetting.Builder<SortPriority>()
            .name("priority")
            .description("Sorting method to prioritize targets within range.")
            .defaultValue(SortPriority.ClosestAngle)
            .build()
    );

    private final Setting<OperationMode> itemFilteringMode = sgFilter.add(new EnumSetting.Builder<OperationMode>()
            .name("item-filtering-mode")
            .description("Defines how held items control aimbot activation.")
            .defaultValue(OperationMode.Blacklist)
            .build()
    );

    private final Setting<List<Item>> itemBlacklist = sgFilter.add(new ItemListSetting.Builder()
            .name("item-blacklist")
            .description("Aimbot will NOT activate when holding these items.")
            .defaultValue(Items.COBWEB)
            .visible(() -> itemFilteringMode.get() == OperationMode.Blacklist)
            .build()
    );

    private final Setting<List<Item>> itemWhitelist = sgFilter.add(new ItemListSetting.Builder()
            .name("item-whitelist")
            .description("Aimbot only activates when holding one of these items.")
            .defaultValue(Items.BOW, Items.CROSSBOW, Items.TRIDENT)
            .visible(() -> itemFilteringMode.get() == OperationMode.Whitelist)
            .build()
    );

    // ==========================================================
    // AIM
    // ==========================================================
    public final Setting<Double> targetMovementPrediction = sgAim.add(new DoubleSetting.Builder()
            .name("target-movement-prediction")
            .description("Amount to predict the target's movement when aiming.")
            .min(0)
            .sliderMax(20)
            .defaultValue(0)
            .build()
    );

    private final Setting<AimAxes> aimAxes = sgAim.add(new EnumSetting.Builder<AimAxes>()
            .name("aim-axes")
            .description("Which rotational axes to adjust when aiming.")
            .defaultValue(AimAxes.Both)
            .build()
    );

    private final Setting<Target> bodyTarget = sgAim.add(new EnumSetting.Builder<Target>()
            .name("aim-target")
            .description("Part of the target entity's body to aim at.")
            .defaultValue(Target.Head)
            .build()
    );

    private final Setting<Boolean> instantYaw = sgAim.add(new BoolSetting.Builder()
            .name("instant-yaw")
            .description("Aim horizontally (yaw) at the target entity instantly.")
            .defaultValue(false)
            .build()
    );

    private final Setting<Boolean> instantPitch = sgAim.add(new BoolSetting.Builder()
            .name("instant-pitch")
            .description("Aim vertically (pitch) at the target entity instantly.")
            .defaultValue(false)
            .build()
    );

    private final Setting<Boolean> syncYawWithCooldown = sgAim.add(new BoolSetting.Builder()
            .name("sync-yaw-with-cooldown")
            .description("Synchronize yaw aim speed with attack cooldown progress.")
            .defaultValue(false)
            .visible(() -> !instantYaw.get())
            .build()
    );

    private final Setting<Boolean> syncPitchWithCooldown = sgAim.add(new BoolSetting.Builder()
            .name("sync-pitch-with-cooldown")
            .description("Synchronize pitch aim speed with attack cooldown progress.")
            .defaultValue(false)
            .visible(() -> !instantPitch.get())
            .build()
    );

    private final Setting<Double> speedYaw = sgAim.add(new DoubleSetting.Builder()
            .name("speed-yaw")
            .description("Speed at which to adjust horizontal (yaw) aim.")
            .min(0)
            .defaultValue(1)
            .sliderRange(0.1, 10)
            .visible(() -> !instantYaw.get())
            .build()
    );

    private final Setting<Double> speedPitch = sgAim.add(new DoubleSetting.Builder()
            .name("speed-pitch")
            .description("Speed at which to adjust vertical (pitch) aim.")
            .min(0)
            .defaultValue(1)
            .sliderRange(0.1, 10)
            .visible(() -> !instantPitch.get())
            .build()
    );

    // ==========================================================
    // TARGETING
    // ==========================================================
    private final Setting<Boolean> targetLock = sgTargeting.add(new BoolSetting.Builder()
            .name("target-lock")
            .description("Lock onto a single nearest player.")
            .defaultValue(true)
            .build()
    );

    private final Setting<Double> reactionDelay = sgTargeting.add(new DoubleSetting.Builder()
            .name("reaction-delay")
            .description("Delay (ms) before aiming at a target that just became invisible.")
            .defaultValue(0)
            .min(0)
            .sliderMax(1000)
            .build()
    );

    private final Setting<Boolean> stopWhenInsideHitbox = sgTargeting.add(new BoolSetting.Builder()
            .name("stop-when-inside-hitbox")
            .description("Stop aiming once the crosshair is inside the target's hitbox.")
            .defaultValue(false)
            .build()
    );

    // ==========================================================
    // BOW TARGET LOCK
    // ==========================================================
    private final Setting<Boolean> bowTargetLock = sgBowLock.add(new BoolSetting.Builder()
            .name("enabled")
            .description("When holding a bow/crossbow, lock onto one player and don't switch targets.")
            .defaultValue(false)
            .build()
    );

    private final Setting<Double> bowLockRange = sgBowLock.add(new DoubleSetting.Builder()
            .name("lock-range")
            .description("Max distance to keep the bow lock (blocks). Target beyond this range is dropped.")
            .defaultValue(6.0)
            .min(1.0)
            .sliderMax(16.0)
            .visible(bowTargetLock::get)
            .build()
    );

    private final Setting<Boolean> bowLockOnlyPlayers = sgBowLock.add(new BoolSetting.Builder()
            .name("only-players")
            .description("Only lock onto players, not mobs, when holding a bow.")
            .defaultValue(true)
            .visible(bowTargetLock::get)
            .build()
    );

    private final Setting<Boolean> bowLockIgnoreFov = sgBowLock.add(new BoolSetting.Builder()
            .name("ignore-fov")
            .description("Ignore FOV check when acquiring bow target (allows locking onto targets behind you).")
            .defaultValue(true)
            .visible(bowTargetLock::get)
            .build()
    );

    private final Setting<Boolean> bowLockIgnoreWalls = sgBowLock.add(new BoolSetting.Builder()
            .name("ignore-walls")
            .description("Allow bow lock acquisition through walls.")
            .defaultValue(true)
            .visible(bowTargetLock::get)
            .build()
    );

    private final Setting<Boolean> bowLockResetOnWeaponChange = sgBowLock.add(new BoolSetting.Builder()
            .name("reset-on-weapon-change")
            .description("Drop the lock when you stop holding a bow and switch to another item.")
            .defaultValue(false)
            .visible(bowTargetLock::get)
            .build()
    );

    // ==========================================================
    // RANDOMIZATION
    // ==========================================================
    private final Setting<Boolean> randomizeSpeed = sgRandomization.add(new BoolSetting.Builder()
            .name("randomize-speed")
            .description("Randomly vary aim speed to avoid perfect curves.")
            .defaultValue(false)
            .build()
    );

    private final Setting<Double> randomizeSpeedRange = sgRandomization.add(new DoubleSetting.Builder()
            .name("randomize-speed-range")
            .description("Randomization range (0.3 = +/-30%).")
            .defaultValue(0.3)
            .min(0.05)
            .sliderMax(1)
            .visible(randomizeSpeed::get)
            .build()
    );

    private final Setting<Double> randomizeInterval = sgRandomization.add(new DoubleSetting.Builder()
            .name("randomize-interval")
            .description("Interval (ms) to re-roll the speed multiplier.")
            .defaultValue(500)
            .min(50)
            .sliderMax(2000)
            .visible(randomizeSpeed::get)
            .build()
    );

    private final Setting<Boolean> nonLinearAim = sgRandomization.add(new BoolSetting.Builder()
            .name("non-linear-aim")
            .description("Add gaussian noise to aim, breaking perfect lines and parabolas.")
            .defaultValue(false)
            .build()
    );

    private final Setting<Double> nonLinearStrength = sgRandomization.add(new DoubleSetting.Builder()
            .name("non-linear-strength")
            .description("Strength of the aim noise.")
            .defaultValue(0.15)
            .min(0.01)
            .sliderMax(1)
            .visible(nonLinearAim::get)
            .build()
    );

    // ==========================================================
    // СОСТОЯНИЕ
    // ==========================================================
    private final List<AimTrajectory> trajectories = new ArrayList<>();
    private final Random random = new Random();

    /** Общий лок (не-лук), управляется настройкой targetLock. */
    private LivingEntity lockedTarget = null;

    /** Лок для лука/арбалета. Не сбрасывается, пока не выполнены условия. */
    private LivingEntity bowLockedTarget = null;

    private long invisibleSince = 0;
    private long lastRandomizeTime = 0;
    private double currentRandomMultiplier = 1.0;

    // ==========================================================
    // КОНСТРУКТОР
    // ==========================================================
    public ZAimbot() {
        super(Meteorist.CATEGORY, "z-aimbot", "Smart aimbot that takes many settings into account when targeting.");
    }

    // ==========================================================
    // ЖИЗНЕННЫЙ ЦИКЛ
    // ==========================================================
    @Override
    public void onActivate() {
        lockedTarget = null;
        bowLockedTarget = null;
        invisibleSince = 0;
        lastRandomizeTime = 0;
        currentRandomMultiplier = 1.0;
    }

    @Override
    public void onDeactivate() {
        lockedTarget = null;
        bowLockedTarget = null;
        invisibleSince = 0;
    }

    // ==========================================================
    // ТИК
    // ==========================================================
    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.level == null) return;

        // --- Лук-лок ---
        updateBowLock();

        // --- Обычный target lock ---
        if (!targetLock.get()) {
            lockedTarget = null;
        } else if (lockedTarget == null || lockedTarget.isRemoved() || !lockedTarget.isAlive()) {
            lockedTarget = findNearestPlayer();
        }
    }

    /**
     * Обновляет лук-лок.
     * Логика:
     *  1. Если настройка выключена или лук не в руке — сбрасываем лок (при включённой опции reset-on-weapon-change).
     *  2. Если лок пуст — ищем новую цель.
     *  3. Если цель мертва/удалена/дальше bow-lock-range — сбрасываем и ищем новую.
     *  4. Иначе держим текущую.
     */
    private void updateBowLock() {
        if (!bowTargetLock.get()) {
            bowLockedTarget = null;
            return;
        }

        boolean holdingBow = isHoldingBow();

        // Если не держим лук — сбрасываем лок только если включена опция
        if (!holdingBow) {
            if (bowLockResetOnWeaponChange.get()) {
                bowLockedTarget = null;
            }
            return;
        }

        // Держим лук — проверяем, валиден ли текущий лок
        if (bowLockedTarget != null) {
            boolean invalid = bowLockedTarget.isRemoved()
                    || !bowLockedTarget.isAlive()
                    || mc.player.distanceToSqr(bowLockedTarget) > bowLockRange.get() * bowLockRange.get()
                    || (bowLockOnlyPlayers.get() && !(bowLockedTarget instanceof Player));
            if (invalid) {
                bowLockedTarget = null;
            }
        }

        // Если лока нет — ищем новую цель
        if (bowLockedTarget == null) {
            bowLockedTarget = findBowLockTarget();
        }
    }

    // ==========================================================
    // ПОИСК ЦЕЛЕЙ
    // ==========================================================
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

    /**
     * Поиск цели для лука.
     * Учитывает отдельные флаги bow-lock-only-players, ignore-fov, ignore-walls.
     */
    private LivingEntity findBowLockTarget() {
        if (mc.level == null || mc.player == null) return null;

        LivingEntity best = null;
        double bestDist = bowLockRange.get() * bowLockRange.get();

        // Игроки
        for (Player p : mc.level.players()) {
            if (p == mc.player) continue;
            if (!bowEntityCheck(p)) continue;
            double d = mc.player.distanceToSqr(p);
            if (d < bestDist) { bestDist = d; best = p; }
        }

        // Если только игроки — на этом всё
        if (bowLockOnlyPlayers.get()) return best;

        // Мобы (если разрешены)
        for (Entity e : mc.level.entitiesForRendering()) {
            if (!(e instanceof LivingEntity living)) continue;
            if (living == mc.player) continue;
            if (living instanceof Player) continue; // уже обработали
            if (!bowEntityCheck(living)) continue;
            double d = mc.player.distanceToSqr(living);
            if (d < bestDist) { bestDist = d; best = living; }
        }

        return best;
    }

    /**
     * Проверка сущности для лука — упрощённая версия entityCheck,
     * но с возможностью игнорировать FOV и стены.
     */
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

        if (!bowLockIgnoreFov.get() && useFovRange.get() && calculateFov(mc.player, entity) > fovRange.get()) {
            return false;
        }
        if (!bowLockIgnoreWalls.get() && !ignoreWalls.get() && !PlayerUtils.canSeeEntity(entity)) {
            return false;
        }
        return true;
    }

    // ==========================================================
    // ГЛАВНЫЙ ЦИКЛ РЕНДЕРА (ротация)
    // ==========================================================
    @EventHandler
    private void onRender3D(Render3DEvent event) {
        if (mc.player == null || mc.level == null) return;

        Entity target = getCurrentTarget();
        if (target == null) return;

        // Фильтр по предмету
        Item heldItem = mc.player.getMainHandItem().getItem();
        if (itemFilteringMode.get() == OperationMode.Blacklist
                ? itemBlacklist.get().contains(heldItem)
                : !itemWhitelist.get().contains(heldItem)) return;

        // Реакционная задержка, если цель стала невидимой
        long now = System.currentTimeMillis();
        if (reactionDelay.get() > 0) {
            boolean visible = PlayerUtils.canSeeEntity(target);
            if (!visible) {
                if (invisibleSince == 0) invisibleSince = now;
                if (now - invisibleSince < reactionDelay.get().longValue()) return;
            } else {
                invisibleSince = 0;
            }
        }

        // Останавливаемся, если прицел уже в хитбоксе
        if (stopWhenInsideHitbox.get() && isCrosshairInsideHitbox(target)) return;

        // Обновляем множитель рандомизации
        updateRandomMultiplier();

        // Применяем ротацию
        aim(mc.player, target);
    }

    // ==========================================================
    // ВЫБОР ТЕКУЩЕЙ ЦЕЛИ
    // ==========================================================
    private Entity getCurrentTarget() {
        // Приоритет №1: лук-лок
        if (bowTargetLock.get() && isHoldingBow() && bowLockedTarget != null) {
            if (bowLockedTarget.isRemoved()
                    || !bowLockedTarget.isAlive()
                    || mc.player.distanceToSqr(bowLockedTarget) > bowLockRange.get() * bowLockRange.get()) {
                return null;
            }
            return bowLockedTarget;
        }

        // Приоритет №2: обычный лок
        if (targetLock.get()) {
            if (lockedTarget == null || lockedTarget.isRemoved() || !lockedTarget.isAlive()) {
                lockedTarget = findNearestPlayer();
            }
            return lockedTarget;
        }

        // Приоритет №3: динамический выбор
        return TargetUtils.get(this::entityCheck, priority.get());
    }

    // ==========================================================
    // ОБНОВЛЕНИЕ РАНДОМИЗАЦИИ
    // ==========================================================
    private void updateRandomMultiplier() {
        if (!randomizeSpeed.get()) {
            currentRandomMultiplier = 1.0;
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastRandomizeTime >= randomizeInterval.get().longValue()) {
            double r = randomizeSpeedRange.get();
            currentRandomMultiplier = 1.0 + (random.nextDouble() * 2 - 1) * r;
            lastRandomizeTime = now;
        }
    }

    // ==========================================================
    // ПРОВЕРКИ
    // ==========================================================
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

    /**
     * Проверяет, держит ли игрок лук или арбалет в основной руке.
     */
    private boolean isHoldingBow() {
        if (mc.player == null) return false;
        Item item = mc.player.getMainHandItem().getItem();
        return item == Items.BOW || item == Items.CROSSBOW;
    }

    // ==========================================================
    // ЛОГИКА АИМА (реальная ротация)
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

        // --- YAW ---
        if (instantYaw.get()) {
            if (aimAxes.get() == AimAxes.Both || aimAxes.get() == AimAxes.OnlyYaw) {
                player.setYRot(yaw);
            }
        } else if (aimAxes.get() == AimAxes.Both || aimAxes.get() == AimAxes.OnlyYaw) {
            float cooldownProgress = syncYawWithCooldown.get() ? mc.player.getAttackStrengthScale(0) : 1;
            float yawSpeedFactor = speedYaw.get().floatValue() / 10;
            if (randomizeSpeed.get()) yawSpeedFactor *= (float) currentRandomMultiplier;
            if (nonLinearAim.get()) yawSpeedFactor *= 1.0f + (float) (random.nextGaussian() * nonLinearStrength.get());
            player.setYRot(player.getYRot() + yawDifference * cooldownProgress * yawSpeedFactor);
        }

        // --- PITCH ---
        if (instantPitch.get()) {
            if (aimAxes.get() == AimAxes.Both || aimAxes.get() == AimAxes.OnlyPitch) {
                player.setXRot(pitch);
            }
        } else if (aimAxes.get() == AimAxes.Both || aimAxes.get() == AimAxes.OnlyPitch) {
            float cooldownProgress = syncPitchWithCooldown.get() ? mc.player.getAttackStrengthScale(0) : 1;
            float pitchSpeedFactor = speedPitch.get().floatValue() / 10;
            if (randomizeSpeed.get()) pitchSpeedFactor *= (float) currentRandomMultiplier;
            if (nonLinearAim.get()) pitchSpeedFactor *= 1.0f + (float) (random.nextGaussian() * nonLinearStrength.get());
            player.setXRot(player.getXRot() + pitchDifference * cooldownProgress * pitchSpeedFactor);
        }
    }

    /// @see BowAimbot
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

        for (AimTrajectory trajectory : trajectories) {
            list.add(theme.settings(trajectory.settings)).expandX();

            WContainer controls = list.add(theme.horizontalList()).widget();

            if (trajectories.size() > 1) {
                WContainer moveContainer = controls.add(theme.horizontalList()).expandX().widget();
                int index = trajectories.indexOf(trajectory);

                if (index > 0) {
                    WButton moveUp = moveContainer.add(theme.button(Meteorist.ARROW_UP)).expandX().widget();
                    moveUp.tooltip = "Move trajectory up.";
                    moveUp.action = () -> {
                        trajectories.remove(index);
                        trajectories.add(index - 1, trajectory);
                        fillWidget(theme, list);
                    };
                }
                if (index < trajectories.size() - 1) {
                    WButton moveDown = moveContainer.add(theme.button(Meteorist.ARROW_DOWN)).expandX().widget();
                    moveDown.tooltip = "Move trajectory down.";
                    moveDown.action = () -> {
                        trajectories.remove(index);
                        trajectories.add(index + 1, trajectory);
                        fillWidget(theme, list);
                    };
                }
            }

            WButton copy = controls.add(theme.button(COPY)).widget();
            copy.tooltip = "Duplicate trajectory.";
            copy.action = () -> {
                trajectories.add(trajectories.indexOf(trajectory), trajectory.copy());
                fillWidget(theme, list);
            };

            WMinus remove = controls.add(theme.minus()).widget();
            remove.tooltip = "Remove trajectory.";
            remove.action = () -> {
                trajectories.remove(trajectory);
                fillWidget(theme, list);
            };
        }

        if (!trajectories.isEmpty()) list.add(theme.horizontalSeparator()).expandX();

        WContainer controls = list.add(theme.horizontalList()).expandX().widget();

        WButton add = controls.add(theme.button("Add Trajectory")).expandX().widget();
        add.action = () -> {
            trajectories.add(new AimTrajectory());
            fillWidget(theme, list);
        };

        WButton removeAll = controls.add(theme.button("Remove All Trajectories")).expandX().widget();
        removeAll.action = () -> {
            trajectories.clear();
            fillWidget(theme, list);
        };

        MeteoristConfigManager.configManager(theme, list, this);
    }

    // ==========================================================
    // ENUM'Ы
    // ==========================================================
    public enum OperationMode { Blacklist, Whitelist }
    public enum AimAxes { Both, OnlyYaw, OnlyPitch }
}
