package zgoly.meteorist.modules.zaimbot;

import com.mojang.authlib.GameProfile;
import meteordevelopment.meteorclient.events.render.Render2DEvent;
import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.gui.GuiTheme;
import meteordevelopment.meteorclient.gui.widgets.WWidget;
import meteordevelopment.meteorclient.gui.widgets.containers.WContainer;
import meteordevelopment.meteorclient.gui.widgets.containers.WVerticalList;
import meteordevelopment.meteorclient.gui.widgets.pressable.WButton;
import meteordevelopment.meteorclient.gui.widgets.pressable.WMinus;
import meteordevelopment.meteorclient.renderer.Renderer2D;
import meteordevelopment.meteorclient.renderer.ShapeMode;
import meteordevelopment.meteorclient.renderer.text.TextRenderer;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.friends.Friend;
import meteordevelopment.meteorclient.systems.friends.Friends;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.systems.modules.combat.BowAimbot;
import meteordevelopment.meteorclient.utils.entity.EntityAgeTest;
import meteordevelopment.meteorclient.utils.entity.SortPriority;
import meteordevelopment.meteorclient.utils.entity.Target;
import meteordevelopment.meteorclient.utils.entity.TargetUtils;
import meteordevelopment.meteorclient.utils.player.PlayerUtils;
import meteordevelopment.meteorclient.utils.player.Rotations;
import meteordevelopment.meteorclient.utils.render.color.Color;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;
import meteordevelopment.orbit.EventHandler;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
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
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import zgoly.meteorist.Meteorist;
import zgoly.meteorist.utils.config.MeteoristConfigManager;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

import static meteordevelopment.meteorclient.gui.renderer.GuiRenderer.COPY;
import static zgoly.meteorist.utils.MeteoristUtils.calculateFov;

public class ZAimbot extends Module {
    private final SettingGroup sgFilter = settings.createGroup("Filter");
    private final SettingGroup sgAim = settings.createGroup("Aim");
    private final SettingGroup sgTeam = settings.createGroup("Team & ESP");
    private final SettingGroup sgTargeting = settings.createGroup("Targeting");
    private final SettingGroup sgRandomization = settings.createGroup("Randomization");

    public enum EspMode { Cube, Diamond, Beacon }

    // ===== Filter =====
    private final Setting<Set<EntityType<?>>> entities = sgFilter.add(new EntityTypeListSetting.Builder()
            .name("entities").description("Entities to aim at.").onlyAttackable().defaultValue(EntityTypes.PLAYER).build()
    );
    private final Setting<Double> range = sgFilter.add(new DoubleSetting.Builder()
            .name("range").description("The maximum range the entity can be to aim at it.").defaultValue(4.5).min(0).sliderMax(6).build()
    );
    private final Setting<EntityAgeTest> passiveMobAgeFilter = sgFilter.add(new EnumSetting.Builder<EntityAgeTest>()
            .name("passive-mob-age-filter").description("Determines the age of passive mobs to target (animals, villagers).").defaultValue(EntityAgeTest.Adult).build()
    );
    private final Setting<EntityAgeTest> hostileMobAgeFilter = sgFilter.add(new EnumSetting.Builder<EntityAgeTest>()
            .name("hostile-mob-age-filter").description("Determines the age of hostile mobs to target (zombies, piglins, hoglins, zoglins).").defaultValue(EntityAgeTest.Both).build()
    );
    private final Setting<Boolean> ignoreNamed = sgFilter.add(new BoolSetting.Builder()
            .name("ignore-named").description("Whether or not to aim at mobs with a name.").defaultValue(false).build()
    );
    private final Setting<Boolean> ignorePassive = sgFilter.add(new BoolSetting.Builder()
            .name("ignore-passive").description("Will only aim at sometimes passive mobs if they are targeting you.").defaultValue(true).build()
    );
    private final Setting<Boolean> ignoreTamed = sgFilter.add(new BoolSetting.Builder()
            .name("ignore-tamed").description("Will avoid aiming at mobs you tamed.").defaultValue(false).build()
    );
    private final Setting<Boolean> ignoreCreative = sgFilter.add(new BoolSetting.Builder()
            .name("ignore-creative").description("Will avoid aiming at players in creative mode.").defaultValue(true).build()
    );
    private final Setting<Boolean> ignoreFriends = sgFilter.add(new BoolSetting.Builder()
            .name("ignore-friends").description("Will avoid aiming at players on your friends list.").defaultValue(true).build()
    );
    private final Setting<Boolean> ignoreShield = sgFilter.add(new BoolSetting.Builder()
            .name("ignore-shield").description("Will avoid aiming at players who are using a shield.").defaultValue(false).build()
    );
    private final Setting<Boolean> useFovRange = sgFilter.add(new BoolSetting.Builder()
            .name("use-fov-range").description("Restrict aiming to entities within the specified FOV.").defaultValue(true).build()
    );
    private final Setting<Double> fovRange = sgFilter.add(new DoubleSetting.Builder()
            .name("fov-range").description("Maximum Field of View (FOV) range for targeting entities.").sliderRange(0, 180).defaultValue(90).visible(useFovRange::get).build()
    );
    private final Setting<Boolean> ignoreWalls = sgFilter.add(new BoolSetting.Builder()
            .name("ignore-walls").description("Allow aiming through walls.").defaultValue(false).build()
    );
    private final Setting<SortPriority> priority = sgFilter.add(new EnumSetting.Builder<SortPriority>()
            .name("priority").description("Sorting method to prioritize targets within range.").defaultValue(SortPriority.ClosestAngle).build()
    );
    private final Setting<OperationMode> itemFilteringMode = sgFilter.add(new EnumSetting.Builder<OperationMode>()
            .name("item-filtering-mode").description("Defines how held items control aimbot activation.").defaultValue(OperationMode.Blacklist).build()
    );
    private final Setting<List<Item>> itemBlacklist = sgFilter.add(new ItemListSetting.Builder()
            .name("item-blacklist").description("Aimbot will NOT activate when holding these items.").defaultValue(Items.COBWEB).visible(() -> itemFilteringMode.get() == OperationMode.Blacklist).build()
    );
    private final Setting<List<Item>> itemWhitelist = sgFilter.add(new ItemListSetting.Builder()
            .name("item-whitelist").description("Aimbot only activates when holding one of these items.").defaultValue(Items.BOW, Items.CROSSBOW, Items.TRIDENT).visible(() -> itemFilteringMode.get() == OperationMode.Whitelist).build()
    );

    // ===== Aim =====
    public final Setting<Double> targetMovementPrediction = sgAim.add(new DoubleSetting.Builder()
            .name("target-movement-prediction").description("Amount to predict the target's movement when aiming.").min(0).sliderMax(20).defaultValue(0).build()
    );
    private final Setting<AimAxes> aimAxes = sgAim.add(new EnumSetting.Builder<AimAxes>()
            .name("aim-axes").description("Which rotational axes to adjust when aiming.").defaultValue(AimAxes.Both).build()
    );
    private final Setting<Target> bodyTarget = sgAim.add(new EnumSetting.Builder<Target>()
            .name("aim-target").description("Part of the target entity's body to aim at.").defaultValue(Target.Head).build()
    );
    private final Setting<Boolean> instantYaw = sgAim.add(new BoolSetting.Builder()
            .name("instant-yaw").description("Aim horizontally (yaw) at the target entity instantly.").defaultValue(false).build()
    );
    private final Setting<Boolean> instantPitch = sgAim.add(new BoolSetting.Builder()
            .name("instant-pitch").description("Aim vertically (pitch) at the target entity instantly.").defaultValue(false).build()
    );
    private final Setting<Boolean> syncYawWithCooldown = sgAim.add(new BoolSetting.Builder()
            .name("sync-yaw-with-cooldown").description("Synchronize yaw aim speed with attack cooldown progress.").defaultValue(false).visible(() -> !instantYaw.get()).build()
    );
    private final Setting<Boolean> syncPitchWithCooldown = sgAim.add(new BoolSetting.Builder()
            .name("sync-pitch-with-cooldown").description("Synchronize pitch aim speed with attack cooldown progress.").defaultValue(false).visible(() -> !instantPitch.get()).build()
    );
    private final Setting<Double> speedYaw = sgAim.add(new DoubleSetting.Builder()
            .name("speed-yaw").description("Speed at which to adjust horizontal (yaw) aim.").min(0).defaultValue(1).sliderRange(0.1, 10).visible(() -> !instantYaw.get()).build()
    );
    private final Setting<Double> speedPitch = sgAim.add(new DoubleSetting.Builder()
            .name("speed-pitch").description("Speed at which to adjust vertical (pitch) aim.").min(0).defaultValue(1).sliderRange(0.1, 10).visible(() -> !instantPitch.get()).build()
    );

    // ===== Team & ESP =====
    private final Setting<Boolean> espEnabled = sgTeam.add(new BoolSetting.Builder()
            .name("esp").description("Enable ESP markers.").defaultValue(true).build()
    );
    private final Setting<EspMode> espMode = sgTeam.add(new EnumSetting.Builder<EspMode>()
            .name("esp-mode").description("Shape of the ESP marker.").defaultValue(EspMode.Cube).build()
    );
    private final Setting<SettingColor> espColor = sgTeam.add(new ColorSetting.Builder()
            .name("esp-color").description("Color for locked targets.").defaultValue(new SettingColor(255, 0, 0, 255)).build()
    );
    private final Setting<SettingColor> friendEspColor = sgTeam.add(new ColorSetting.Builder()
            .name("friend-esp-color").description("Color for friends.").defaultValue(new SettingColor(0, 255, 0, 255)).build()
    );
    private final Setting<Double> espSize = sgTeam.add(new DoubleSetting.Builder()
            .name("esp-size").description("Size of the ESP marker.").defaultValue(0.2).min(0.05).sliderMax(0.5).build()
    );
    private final Setting<Boolean> hudEnabled = sgTeam.add(new BoolSetting.Builder()
            .name("team-hud").description("Show HUD with friend info and arrow.").defaultValue(true).build()
    );

    // ===== Targeting =====
    private final Setting<Boolean> targetLock = sgTargeting.add(new BoolSetting.Builder()
            .name("target-lock").description("Lock onto a single nearest player.").defaultValue(true).build()
    );
    private final Setting<Double> reactionDelay = sgTargeting.add(new DoubleSetting.Builder()
            .name("reaction-delay").description("Delay (ms) before aiming at a target that just became invisible.").defaultValue(0).min(0).sliderMax(1000).build()
    );
    private final Setting<Boolean> stopWhenInsideHitbox = sgTargeting.add(new BoolSetting.Builder()
            .name("stop-when-inside-hitbox").description("Stop aiming once the crosshair is inside the target's hitbox.").defaultValue(false).build()
    );

    // ===== Randomization =====
    private final Setting<Boolean> randomizeSpeed = sgRandomization.add(new BoolSetting.Builder()
            .name("randomize-speed").description("Randomly vary aim speed to avoid perfect curves.").defaultValue(false).build()
    );
    private final Setting<Double> randomizeSpeedRange = sgRandomization.add(new DoubleSetting.Builder()
            .name("randomize-speed-range").description("Randomization range (0.3 = +/-30%).").defaultValue(0.3).min(0.05).sliderMax(1).visible(randomizeSpeed::get).build()
    );
    private final Setting<Double> randomizeInterval = sgRandomization.add(new DoubleSetting.Builder()
            .name("randomize-interval").description("Interval (ms) to re-roll the speed multiplier.").defaultValue(500).min(50).sliderMax(2000).visible(randomizeSpeed::get).build()
    );
    private final Setting<Boolean> nonLinearAim = sgRandomization.add(new BoolSetting.Builder()
            .name("non-linear-aim").description("Add gaussian noise to aim, breaking perfect lines and parabolas.").defaultValue(false).build()
    );
    private final Setting<Double> nonLinearStrength = sgRandomization.add(new DoubleSetting.Builder()
            .name("non-linear-strength").description("Strength of the aim noise.").defaultValue(0.15).min(0.01).sliderMax(1).visible(nonLinearAim::get).build()
    );

    private final List<AimTrajectory> trajectories = new ArrayList<>();

    // ===== NEW state =====
    public static final Map<UUID, TeamPayload> TEAM_CACHE = new ConcurrentHashMap<>();
    private final List<UUID> espTargets = new ArrayList<>();
    private final Random random = new Random();
    private LivingEntity lockedTarget = null;
    private long invisibleSince = 0;
    private long lastRandomizeTime = 0;
    private double currentRandomMultiplier = 1.0;
    private boolean lastPickPressed = false;
    private boolean lastUsePressed = false;

    static {
        PayloadTypeRegistry.playC2S().register(TeamPayload.TYPE, TeamPayload.STREAM_CODEC);
        PayloadTypeRegistry.playS2C().register(TeamPayload.TYPE, TeamPayload.STREAM_CODEC);
        ClientPlayNetworking.registerGlobalReceiver(TeamPayload.TYPE, (payload, context) -> {
            context.client().execute(() -> TEAM_CACHE.put(payload.uuid(), payload));
        });
    }

    public ZAimbot() {
        super(Meteorist.CATEGORY, "z-aimbot", "Smart aimbot that takes many settings into account when targeting.");
    }

    @Override
    public void onActivate() {
        lockedTarget = null;
        invisibleSince = 0;
        lastRandomizeTime = 0;
        currentRandomMultiplier = 1.0;
        lastPickPressed = false;
        lastUsePressed = false;
    }

    @Override
    public void onDeactivate() {
        lockedTarget = null;
        invisibleSince = 0;
        espTargets.clear();
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.level == null) return;

        // --- Target lock ---
        if (!targetLock.get()) {
            lockedTarget = null;
        } else if (lockedTarget == null || lockedTarget.isRemoved() || !lockedTarget.isAlive()) {
            lockedTarget = findNearestPlayer();
        }

        // --- MMB add friend ---
        boolean pickPressed = mc.options.keyPickItem.isDown();
        if (pickPressed && !lastPickPressed) {
            if (mc.hitResult instanceof EntityHitResult ehr && ehr.getEntity() instanceof Player p) {
                PlayerInfo info = mc.getConnection() != null ? mc.getConnection().getPlayerInfo(p.getUUID()) : null;
                if (info != null && !Friends.get().isFriend(info)) {
                    Friends.get().add(new Friend(info.getProfile().getName()));
                }
            }
        }
        lastPickPressed = pickPressed;

        // --- RMB Sword toggle ESP ---
        boolean usePressed = mc.options.keyUse.isDown();
        if (usePressed && !lastUsePressed && mc.player.getMainHandItem().is(ItemTags.SWORDS)) {
            if (mc.hitResult instanceof EntityHitResult ehr && ehr.getEntity() instanceof Player p) {
                if (espTargets.contains(p.getUUID())) {
                    espTargets.remove(p.getUUID());
                    if (lockedTarget == p) lockedTarget = null;
                } else {
                    espTargets.add(p.getUUID());
                    lockedTarget = p;
                }
            }
        }
        lastUsePressed = usePressed;

        // --- Send Team Payload ---
        if (mc.player.tickCount % 40 == 0 && ClientPlayNetworking.canSend(TeamPayload.TYPE)) {
            float armor = mc.player.getArmorValue();
            ClientPlayNetworking.send(new TeamPayload(mc.player.getUUID(), mc.player.getGameProfile().getName(), mc.player.getX(), mc.player.getY(), mc.player.getZ(), mc.player.getHealth(), armor));
        }
    }

    @Override
    public CompoundTag toTag() {
        CompoundTag tag = super.toTag();
        ListTag list = new ListTag();
        for (AimTrajectory trajectory : trajectories) {
            CompoundTag tTag = new CompoundTag();
            tTag.put("trajectory", trajectory.toTag());
            list.add(tTag);
        }
        tag.put("trajectories", list);
        return tag;
    }

    @Override
    public Module fromTag(CompoundTag tag) {
        super.fromTag(tag);
        trajectories.clear();
        ListTag list = tag.getListOrEmpty("trajectories");
        for (Tag tagII : list) {
            CompoundTag tagI = (CompoundTag) tagII;
            AimTrajectory trajectory = new AimTrajectory();
            CompoundTag trajectoryTag = (CompoundTag) tagI.get("trajectory");
            if (trajectoryTag != null) trajectory.fromTag(trajectoryTag);
            trajectories.add(trajectory);
        }
        return this;
    }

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
                    moveUp.action = () -> { trajectories.remove(index); trajectories.add(index - 1, trajectory); fillWidget(theme, list); };
                }
                if (index < trajectories.size() - 1) {
                    WButton moveDown = moveContainer.add(theme.button(Meteorist.ARROW_DOWN)).expandX().widget();
                    moveDown.tooltip = "Move trajectory down.";
                    moveDown.action = () -> { trajectories.remove(index); trajectories.add(index + 1, trajectory); fillWidget(theme, list); };
                }
            }
            WButton copy = controls.add(theme.button(COPY)).widget();
            copy.tooltip = "Duplicate trajectory.";
            copy.action = () -> { trajectories.add(trajectories.indexOf(trajectory), trajectory.copy()); fillWidget(theme, list); };
            WMinus remove = controls.add(theme.minus()).widget();
            remove.tooltip = "Remove trajectory.";
            remove.action = () -> { trajectories.remove(trajectory); fillWidget(theme, list); };
        }
        if (!trajectories.isEmpty()) list.add(theme.horizontalSeparator()).expandX();
        
        WContainer controls = list.add(theme.horizontalList()).expandX().widget();
        WButton add = controls.add(theme.button("Add Trajectory")).expandX().widget();
        add.action = () -> { trajectories.add(new AimTrajectory()); fillWidget(theme, list); };
        WButton removeAll = controls.add(theme.button("Remove All Trajectories")).expandX().widget();
        removeAll.action = () -> { trajectories.clear(); fillWidget(theme, list); };

        list.add(theme.horizontalSeparator()).expandX();
        WContainer clearControls = list.add(theme.horizontalList()).expandX().widget();
        WButton clearEsp = clearControls.add(theme.button("Clear ESP Targets")).expandX().widget();
        clearEsp.action = () -> {
            espTargets.clear();
            lockedTarget = null;
        };

        MeteoristConfigManager.configManager(theme, list, this);
    }

    @EventHandler
    private void onRender3D(Render3DEvent event) {
        if (mc.player == null || mc.level == null) return;

        if (espEnabled.get()) {
            for (UUID uuid : new ArrayList<>(espTargets)) {
                Player p = mc.level.getPlayerByUUID(uuid);
                if (p != null) {
                    renderESP(event, p.getX(), p.getY(), p.getZ(), p.getBoundingBox().getYsize(), espColor.get());
                } else {
                    TeamPayload payload = TEAM_CACHE.get(uuid);
                    if (payload != null) renderESP(event, payload.x(), payload.y(), payload.z(), 1.8, espColor.get());
                }
            }

            for (Player p : mc.level.players()) {
                if (Friends.get().isFriend(p)) {
                    renderESP(event, p.getX(), p.getY(), p.getZ(), p.getBoundingBox().getYsize(), friendEspColor.get());
                }
            }

            for (TeamPayload p : TEAM_CACHE.values()) {
                PlayerInfo info = mc.getConnection() != null ? mc.getConnection().getPlayerInfo(p.uuid()) : null;
                if (info != null && Friends.get().isFriend(info) && mc.level.getPlayerByUUID(p.uuid()) == null) {
                    renderESP(event, p.x(), p.y(), p.z(), 1.8, friendEspColor.get());
                }
            }
        }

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
            } else {
                invisibleSince = 0;
            }
        }

        if (stopWhenInsideHitbox.get() && isCrosshairInsideHitbox(target)) return;

        updateRandomMultiplier();
        aim(mc.player, target);
    }

    @EventHandler
    private void onRender2D(Render2DEvent event) {
        if (!hudEnabled.get() || mc.player == null) return;

        TextRenderer text = TextRenderer.get();
        int yOffset = 50;
        for (TeamPayload p : TEAM_CACHE.values()) {
            PlayerInfo info = mc.getConnection() != null ? mc.getConnection().getPlayerInfo(p.uuid()) : null;
            if (info == null || !Friends.get().isFriend(info)) continue;

            double dist = mc.player.distanceToSqr(p.x(), p.y(), p.z());
            if (dist < 400) continue;

            String txt = String.format("%s | HP: %.1f | Arm: %.0f | X: %.0f Y: %.0f Z: %.0f",
                    p.name(), p.hp(), p.armor(), p.x(), p.y(), p.z());
            
            // Исправлено: begin() теперь принимает GuiGraphicsExtractor, а render() — Color
            text.begin(event.drawContext(), 1, false, true);
            text.render(txt, 10, yOffset, new Color(0, 255, 0), false);
            text.end();

            double dx = p.x() - mc.player.getX();
            double dz = p.z() - mc.player.getZ();
            float angle = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90;
            float relativeAngle = Mth.wrapDegrees(angle - mc.player.getYRot());
            float rad = (float) Math.toRadians(relativeAngle);

            float cx = 320;
            float cy = yOffset + 4;
            float size = 5;

            float ex = cx + size * (float) Math.sin(rad);
            float ey = cy - size * (float) Math.cos(rad);
            float lx = cx + size * (float) Math.sin(rad - 2.5f);
            float ly = cy - size * (float) Math.cos(rad - 2.5f);
            float rx = cx + size * (float) Math.sin(rad + 2.5f);
            float ry = cy - size * (float) Math.cos(rad + 2.5f);

            Renderer2D.COLOR.begin();
            // Исправлено: triangle() теперь принимает Color
            Renderer2D.COLOR.triangle(ex, ey, lx, ly, rx, ry, new Color(0, 255, 0));
            Renderer2D.COLOR.render(); // render() без аргументов
            yOffset += 15;
        }
    }

    private void renderESP(Render3DEvent event, double x, double y, double z, double height, SettingColor c) {
        double s = espSize.get();
        double headY = y + height + 0.5;

        if (espMode.get() == EspMode.Cube) {
            event.renderer.box(new AABB(x - s, headY - s, z - s, x + s, headY + s, z + s), c, c, ShapeMode.Both, 0);
        } else if (espMode.get() == EspMode.Diamond) {
            double topY = headY + s;
            double botY = headY - s;
            double midY = headY;
            event.renderer.line(x - s, midY, z - s, x, topY, z, c);
            event.renderer.line(x + s, midY, z - s, x, topY, z, c);
            event.renderer.line(x - s, midY, z + s, x, topY, z, c);
            event.renderer.line(x + s, midY, z + s, x, topY, z, c);
            event.renderer.line(x - s, midY, z - s, x, botY, z, c);
            event.renderer.line(x + s, midY, z - s, x, botY, z, c);
            event.renderer.line(x - s, midY, z + s, x, botY, z, c);
            event.renderer.line(x + s, midY, z + s, x, botY, z, c);
            event.renderer.line(x - s, midY, z - s, x + s, midY, z - s, c);
            event.renderer.line(x + s, midY, z - s, x + s, midY, z + s, c);
            event.renderer.line(x + s, midY, z + s, x - s, midY, z + s, c);
            event.renderer.line(x - s, midY, z + s, x - s, midY, z - s, c);
        } else if (espMode.get() == EspMode.Beacon) {
            AABB beam = new AABB(x - s * 0.2, headY, z - s * 0.2, x + s * 0.2, headY + 64, z + s * 0.2);
            event.renderer.box(beam, c, c, ShapeMode.Sides, 0);
        }
    }

    private Entity getCurrentTarget() {
        if (targetLock.get()) {
            if (lockedTarget == null || lockedTarget.isRemoved() || !lockedTarget.isAlive()) {
                lockedTarget = findNearestPlayer();
            }
            return lockedTarget;
        }
        return TargetUtils.get(this::entityCheck, priority.get());
    }

    private LivingEntity findNearestPlayer() {
        if (mc.level == null || mc.player == null) return null;
        LivingEntity best = null;
        double bestDist = Double.MAX_VALUE;
        for (Player p : mc.level.players()) {
            if (p == mc.player) continue;
            if (!entityCheck(p)) continue;
            double d = mc.player.distanceToSqr(p);
            if (d < bestDist) {
                bestDist = d;
                best = p;
            }
        }
        return best;
    }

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

        if (instantYaw.get()) {
            if (aimAxes.get() == AimAxes.Both || aimAxes.get() == AimAxes.OnlyYaw) player.setYRot(yaw);
        } else if (aimAxes.get() == AimAxes.Both || aimAxes.get() == AimAxes.OnlyYaw) {
            float cooldownProgress = syncYawWithCooldown.get() ? mc.player.getAttackStrengthScale(0) : 1;
            float yawSpeedFactor = speedYaw.get().floatValue() / 10;
            if (randomizeSpeed.get()) yawSpeedFactor *= (float) currentRandomMultiplier;
            if (nonLinearAim.get()) yawSpeedFactor *= 1.0f + (float) (random.nextGaussian() * nonLinearStrength.get());
            player.setYRot(player.getYRot() + yawDifference * cooldownProgress * yawSpeedFactor);
        }

        if (instantPitch.get()) {
            if (aimAxes.get() == AimAxes.Both || aimAxes.get() == AimAxes.OnlyPitch) player.setXRot(pitch);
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

    public enum OperationMode { Blacklist, Whitelist }
    public enum AimAxes { Both, OnlyYaw, OnlyPitch }

    // ===== Custom Payload for Meteorist-to-Meteorist Comms =====
    public record TeamPayload(UUID uuid, String name, double x, double y, double z, float hp, float armor) implements CustomPacketPayload {
        public static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath("meteorist", "team_payload");
        public static final CustomPacketPayload.Type<TeamPayload> TYPE = new CustomPacketPayload.Type<>(ID);

        public static final StreamCodec<RegistryFriendlyByteBuf, TeamPayload> STREAM_CODEC = StreamCodec.composite(
                StreamCodec.of((buf, uuid) -> buf.writeUUID(uuid), RegistryFriendlyByteBuf::readUUID), TeamPayload::uuid,
                StreamCodec.of((buf, str) -> buf.writeUtf(str), RegistryFriendlyByteBuf::readUtf), TeamPayload::name,
                StreamCodec.of((buf, val) -> buf.writeDouble(val), RegistryFriendlyByteBuf::readDouble), TeamPayload::x,
                StreamCodec.of((buf, val) -> buf.writeDouble(val), RegistryFriendlyByteBuf::readDouble), TeamPayload::y,
                StreamCodec.of((buf, val) -> buf.writeDouble(val), RegistryFriendlyByteBuf::readDouble), TeamPayload::z,
                StreamCodec.of((buf, val) -> buf.writeFloat(val), RegistryFriendlyByteBuf::readFloat), TeamPayload::hp,
                StreamCodec.of((buf, val) -> buf.writeFloat(val), RegistryFriendlyByteBuf::readFloat), TeamPayload::armor,
                TeamPayload::new
        );

        @Override
        public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }
}
