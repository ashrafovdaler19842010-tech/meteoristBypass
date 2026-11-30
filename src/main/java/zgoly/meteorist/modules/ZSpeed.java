package zgoly.meteorist.modules;

import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.network.protocol.game.ServerboundSwingPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import zgoly.meteorist.Meteorist;

public class ZSpeed extends Module {
    private final SettingGroup sgGeneral = settings.getDefaultGroup();

    public enum Mode {
        PlayerHeadJump,
        VanillaSpeed,
        Bhop
    }

    private final Setting<Mode> mode = sgGeneral.add(new EnumSetting.Builder<Mode>()
            .name("mode")
            .description("PlayerHeadJump - спам головами. VanillaSpeed - пакетный спид. Bhop - авто-прыжок.")
            .defaultValue(Mode.PlayerHeadJump)
            .build()
    );

    // --- PlayerHeadJump ---
    private final Setting<Integer> jumpBurst = sgGeneral.add(new IntSetting.Builder()
            .name("jump-burst")
            .description("Сколько раз ставить голову перед паузой.")
            .defaultValue(25)
            .min(10)
            .sliderMax(40)
            .visible(() -> mode.get() == Mode.PlayerHeadJump)
            .build()
    );

    private final Setting<Integer> pauseTicks = sgGeneral.add(new IntSetting.Builder()
            .name("pause-ticks")
            .description("Пауза между залпами (в тиках). 4 = ~200мс.")
            .defaultValue(4)
            .min(2)
            .sliderMax(10)
            .visible(() -> mode.get() == Mode.PlayerHeadJump)
            .build()
    );

    // --- VanillaSpeed ---
    private final Setting<Double> distancePerPacket = sgGeneral.add(new DoubleSetting.Builder()
            .name("distance-per-packet")
            .description("Дистанция за один пакет (для VanillaSpeed).")
            .defaultValue(10.0)
            .min(1.0)
            .sliderMax(20.0)
            .visible(() -> mode.get() == Mode.VanillaSpeed)
            .build()
    );

    private int burstCounter = 0;
    private int pauseCounter = 0;
    private int originalSlot = -1;

    public ZSpeed() {
        super(Meteorist.CATEGORY, "z-speed", "Speed bypass for Grim/SpaceTime (PlayerHeadJump / VanillaSpeed).");
    }

    @Override
    public void onActivate() {
        burstCounter = 0;
        pauseCounter = 0;
        originalSlot = -1;
    }

    @Override
    public void onDeactivate() {
        releaseSlot();
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.level == null) return;

        if (mode.get() == Mode.PlayerHeadJump) {
            handlePlayerHeadJump();
        } else if (mode.get() == Mode.VanillaSpeed) {
            handleVanillaSpeed();
        } else if (mode.get() == Mode.Bhop) {
            if (mc.player.onGround() && mc.player.input.hasForwardImpulse()) {
                mc.options.keyJump.setDown(true);
            }
        }
    }

    // ==========================================================
    // РЕЖИМ 1: PLAYER HEAD JUMP
    // ==========================================================
    private void handlePlayerHeadJump() {
        if (pauseCounter > 0) {
            pauseCounter--;
            return;
        }

        // Ищем голову в хотбаре (fallback — любой блок)
        int headSlot = InvUtils.findInHotbar(stack -> stack.getItem() instanceof BlockItem &&
                stack.getItem().toString().contains("head")).slot();

        if (headSlot == -1) {
            headSlot = InvUtils.findInHotbar(stack -> stack.getItem() instanceof BlockItem).slot();
            if (headSlot == -1) return;
        }

        if (originalSlot == -1) originalSlot = mc.player.getInventory().getSelectedSlot();

        if (headSlot != mc.player.getInventory().getSelectedSlot()) {
            mc.player.getInventory().setSelectedSlot(headSlot);
            mc.getConnection().send(new ServerboundSetCarriedItemPacket(headSlot));
        }

        BlockPos targetPos;
        Direction face = Direction.UP;
        Vec3 hitVec;

        if (!mc.player.onGround()) {
            // В воздухе — ставим под ноги (на уровень Y - 0.1)
            targetPos = BlockPos.containing(mc.player.getX(), mc.player.getY() - 0.1, mc.player.getZ());
        } else {
            // На земле — ставим вперёд
            targetPos = mc.player.blockPosition().relative(mc.player.getDirection());
        }

        BlockPos support = findSupportBlock(targetPos);
        if (support == null) {
            restoreSlot();
            return;
        }

        hitVec = new Vec3(support.getX() + 0.5, support.getY() + 1.0, support.getZ() + 0.5);
        BlockHitResult hitResult = new BlockHitResult(hitVec, face, support, false);
        mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, hitResult);
        // Явный swing-пакет (обход зависимости от SwingAnimation в 1.21.8)
        mc.getConnection().send(new ServerboundSwingPacket(InteractionHand.MAIN_HAND));

        if (mc.player.onGround()) {
            mc.options.keyJump.setDown(true);
        }

        if (burstCounter % 2 == 0) {
            restoreSlot();
        }

        burstCounter++;
        if (burstCounter >= jumpBurst.get()) {
            burstCounter = 0;
            pauseCounter = pauseTicks.get();
            restoreSlot();
        }
    }

    private BlockPos findSupportBlock(BlockPos target) {
        BlockPos[] offsets = {target.below(), target.north(), target.south(), target.east(), target.west()};
        for (BlockPos pos : offsets) {
            if (mc.level.getBlockState(pos).isSolid()) {
                return pos;
            }
        }
        return null;
    }

    private void restoreSlot() {
        if (originalSlot != -1 && mc.player != null
                && originalSlot != mc.player.getInventory().getSelectedSlot()) {
            mc.player.getInventory().setSelectedSlot(originalSlot);
            mc.getConnection().send(new ServerboundSetCarriedItemPacket(originalSlot));
        }
        originalSlot = -1;
    }

    private void releaseSlot() {
        if (originalSlot != -1 && mc.player != null) {
            restoreSlot();
        }
    }

    // ==========================================================
    // РЕЖИМ 2: VANILLA SPEED
    // ==========================================================
    private void handleVanillaSpeed() {
        if (mc.player.onGround() && mc.player.input.hasForwardImpulse()) {
            double dx = mc.player.getX() + mc.player.getDeltaMovement().x * distancePerPacket.get();
            double dy = mc.player.getY();
            double dz = mc.player.getZ() + mc.player.getDeltaMovement().z * distancePerPacket.get();

            // 5-аргументный конструктор (double, double, double, boolean, boolean)
            mc.getConnection().send(new ServerboundMovePlayerPacket.Pos(
                    dx, dy, dz,
                    mc.player.onGround(),
                    mc.player.horizontalCollision
            ));
        }
    }
}
